#include <jni.h>

#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES2/gl2.h>
#include <GLES2/gl2ext.h>
#include <android/hardware_buffer.h>
#include <android/native_window_jni.h>

#include <array>
#include <chrono>
#include <cstdint>
#include <cstring>
#include <limits>
#include <mutex>
#include <string>

namespace {

constexpr jint kProtocol = 1;
constexpr size_t kValueCount = 8;
constexpr uint32_t kBgra8888 = 5;
constexpr uint32_t kMaxDimension = 8192;
constexpr uint64_t kMaxPixels = 16ULL * 1024ULL * 1024ULL;

enum Status : jint {
    kFramePresented = 0,
    kInvalidHandle = -1,
    kBufferUnavailable = -2,
    kEglUnavailable = -3,
    kEglImageUnavailable = -4,
    kGlSetupFailed = -5,
    kDrawFailed = -6,
    kPixelMismatch = -7,
    kSwapFailed = -8,
    kInternalError = -9,
};

struct Presenter {
    std::mutex mutex;
    ANativeWindow* window = nullptr;
    AHardwareBuffer* buffer = nullptr;
    AHardwareBuffer_Desc bufferDesc{};
    EGLDisplay display = EGL_NO_DISPLAY;
    EGLConfig config = nullptr;
    EGLContext context = EGL_NO_CONTEXT;
    EGLSurface surface = EGL_NO_SURFACE;
    EGLImageKHR image = EGL_NO_IMAGE_KHR;
    GLuint program = 0;
    GLuint texture = 0;
    GLint positionLocation = -1;
    GLint textureCoordinateLocation = -1;
    GLint samplerLocation = -1;
    uint32_t frameCount = 0;
};

bool containsExtension(const char* extensions, const char* required) {
    if (extensions == nullptr || required == nullptr || *required == '\0') return false;
    const size_t length = std::strlen(required);
    const char* cursor = extensions;
    while ((cursor = std::strstr(cursor, required)) != nullptr) {
        const bool startsAtBoundary = cursor == extensions || cursor[-1] == ' ';
        const char tail = cursor[length];
        if (startsAtBoundary && (tail == '\0' || tail == ' ')) return true;
        cursor += length;
    }
    return false;
}

GLuint compileShader(GLenum type, const char* source) {
    const GLuint shader = glCreateShader(type);
    if (shader == 0) return 0;
    glShaderSource(shader, 1, &source, nullptr);
    glCompileShader(shader);
    GLint compiled = GL_FALSE;
    glGetShaderiv(shader, GL_COMPILE_STATUS, &compiled);
    if (compiled != GL_TRUE) {
        glDeleteShader(shader);
        return 0;
    }
    return shader;
}

bool createProgram(Presenter* presenter) {
    static constexpr char kVertexShader[] =
        "attribute vec2 position;\n"
        "attribute vec2 textureCoordinate;\n"
        "varying vec2 uv;\n"
        "void main() { gl_Position = vec4(position, 0.0, 1.0); uv = textureCoordinate; }\n";
    static constexpr char kFragmentShader[] =
        "precision mediump float;\n"
        "varying vec2 uv;\n"
        "uniform sampler2D image;\n"
        "void main() { gl_FragColor = texture2D(image, uv); }\n";

    const GLuint vertex = compileShader(GL_VERTEX_SHADER, kVertexShader);
    const GLuint fragment = compileShader(GL_FRAGMENT_SHADER, kFragmentShader);
    if (vertex == 0 || fragment == 0) {
        if (vertex != 0) glDeleteShader(vertex);
        if (fragment != 0) glDeleteShader(fragment);
        return false;
    }
    const GLuint program = glCreateProgram();
    if (program == 0) {
        glDeleteShader(vertex);
        glDeleteShader(fragment);
        return false;
    }
    glAttachShader(program, vertex);
    glAttachShader(program, fragment);
    glLinkProgram(program);
    glDeleteShader(vertex);
    glDeleteShader(fragment);
    GLint linked = GL_FALSE;
    glGetProgramiv(program, GL_LINK_STATUS, &linked);
    if (linked != GL_TRUE) {
        glDeleteProgram(program);
        return false;
    }
    presenter->positionLocation = glGetAttribLocation(program, "position");
    presenter->textureCoordinateLocation = glGetAttribLocation(program, "textureCoordinate");
    presenter->samplerLocation = glGetUniformLocation(program, "image");
    if (presenter->positionLocation < 0 || presenter->textureCoordinateLocation < 0 ||
        presenter->samplerLocation < 0) {
        glDeleteProgram(program);
        return false;
    }
    presenter->program = program;
    return true;
}

Status makeCurrentAndInitialize(Presenter* presenter, std::string& detail) {
    if (presenter->display != EGL_NO_DISPLAY) {
        if (eglMakeCurrent(
                presenter->display,
                presenter->surface,
                presenter->surface,
                presenter->context) != EGL_TRUE) {
            detail = "egl-make-current-failed";
            return kEglUnavailable;
        }
        return kFramePresented;
    }
    if (presenter->window == nullptr || presenter->buffer == nullptr) {
        detail = "native-window-or-buffer-unavailable";
        return kBufferUnavailable;
    }

    presenter->display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    if (presenter->display == EGL_NO_DISPLAY ||
        eglInitialize(presenter->display, nullptr, nullptr) != EGL_TRUE) {
        detail = "egl-display-initialize-failed";
        return kEglUnavailable;
    }
    const char* extensions = eglQueryString(presenter->display, EGL_EXTENSIONS);
    if (!containsExtension(extensions, "EGL_ANDROID_image_native_buffer") ||
        !containsExtension(extensions, "EGL_KHR_image_base")) {
        detail = "required-egl-image-extension-missing";
        return kEglUnavailable;
    }

    const EGLint configAttributes[] = {
        EGL_SURFACE_TYPE, EGL_WINDOW_BIT,
        EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT,
        EGL_RED_SIZE, 8,
        EGL_GREEN_SIZE, 8,
        EGL_BLUE_SIZE, 8,
        EGL_ALPHA_SIZE, 8,
        EGL_NONE,
    };
    EGLint configCount = 0;
    if (eglChooseConfig(
            presenter->display,
            configAttributes,
            &presenter->config,
            1,
            &configCount) != EGL_TRUE || configCount != 1) {
        detail = "egl-config-unavailable";
        return kEglUnavailable;
    }
    const EGLint contextAttributes[] = {EGL_CONTEXT_CLIENT_VERSION, 2, EGL_NONE};
    presenter->context = eglCreateContext(
        presenter->display,
        presenter->config,
        EGL_NO_CONTEXT,
        contextAttributes);
    presenter->surface = eglCreateWindowSurface(
        presenter->display,
        presenter->config,
        presenter->window,
        nullptr);
    if (presenter->context == EGL_NO_CONTEXT || presenter->surface == EGL_NO_SURFACE ||
        eglMakeCurrent(
            presenter->display,
            presenter->surface,
            presenter->surface,
            presenter->context) != EGL_TRUE) {
        detail = "egl-window-context-create-failed";
        return kEglUnavailable;
    }
    eglSwapInterval(presenter->display, 0);

    const auto getNativeClientBuffer = reinterpret_cast<PFNEGLGETNATIVECLIENTBUFFERANDROIDPROC>(
        eglGetProcAddress("eglGetNativeClientBufferANDROID"));
    const auto createImage = reinterpret_cast<PFNEGLCREATEIMAGEKHRPROC>(
        eglGetProcAddress("eglCreateImageKHR"));
    const auto targetImage = reinterpret_cast<PFNGLEGLIMAGETARGETTEXTURE2DOESPROC>(
        eglGetProcAddress("glEGLImageTargetTexture2DOES"));
    if (getNativeClientBuffer == nullptr || createImage == nullptr || targetImage == nullptr) {
        detail = "egl-image-entrypoint-missing";
        return kEglImageUnavailable;
    }
    const EGLClientBuffer clientBuffer = getNativeClientBuffer(presenter->buffer);
    const EGLint imageAttributes[] = {EGL_IMAGE_PRESERVED_KHR, EGL_TRUE, EGL_NONE};
    presenter->image = clientBuffer == nullptr ? EGL_NO_IMAGE_KHR : createImage(
        presenter->display,
        EGL_NO_CONTEXT,
        EGL_NATIVE_BUFFER_ANDROID,
        clientBuffer,
        imageAttributes);
    if (presenter->image == EGL_NO_IMAGE_KHR) {
        detail = "ahardwarebuffer-eglimage-import-failed";
        return kEglImageUnavailable;
    }

    glGenTextures(1, &presenter->texture);
    glBindTexture(GL_TEXTURE_2D, presenter->texture);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    targetImage(GL_TEXTURE_2D, presenter->image);
    glBindTexture(GL_TEXTURE_2D, 0);
    if (presenter->texture == 0 || glGetError() != GL_NO_ERROR || !createProgram(presenter)) {
        detail = "gl-texture-or-program-create-failed";
        return kGlSetupFailed;
    }
    return kFramePresented;
}

void releaseCurrent(Presenter* presenter) {
    if (presenter->display != EGL_NO_DISPLAY) {
        eglMakeCurrent(
            presenter->display,
            EGL_NO_SURFACE,
            EGL_NO_SURFACE,
            EGL_NO_CONTEXT);
    }
    eglReleaseThread();
}

void destroyPresenter(Presenter* presenter) {
    if (presenter == nullptr) return;
    std::lock_guard<std::mutex> guard(presenter->mutex);
    if (presenter->display != EGL_NO_DISPLAY && presenter->context != EGL_NO_CONTEXT &&
        presenter->surface != EGL_NO_SURFACE &&
        eglMakeCurrent(
            presenter->display,
            presenter->surface,
            presenter->surface,
            presenter->context) == EGL_TRUE) {
        if (presenter->program != 0) glDeleteProgram(presenter->program);
        if (presenter->texture != 0) glDeleteTextures(1, &presenter->texture);
    }
    if (presenter->display != EGL_NO_DISPLAY && presenter->image != EGL_NO_IMAGE_KHR) {
        const auto destroyImage = reinterpret_cast<PFNEGLDESTROYIMAGEKHRPROC>(
            eglGetProcAddress("eglDestroyImageKHR"));
        if (destroyImage != nullptr) destroyImage(presenter->display, presenter->image);
    }
    releaseCurrent(presenter);
    if (presenter->display != EGL_NO_DISPLAY && presenter->surface != EGL_NO_SURFACE) {
        eglDestroySurface(presenter->display, presenter->surface);
    }
    if (presenter->display != EGL_NO_DISPLAY && presenter->context != EGL_NO_CONTEXT) {
        eglDestroyContext(presenter->display, presenter->context);
    }
    if (presenter->display != EGL_NO_DISPLAY) eglTerminate(presenter->display);
    if (presenter->buffer != nullptr) AHardwareBuffer_release(presenter->buffer);
    if (presenter->window != nullptr) ANativeWindow_release(presenter->window);
}

void initializeOutput(std::array<jint, kValueCount>& values, Status status) {
    values.fill(0);
    values[0] = kProtocol;
    values[1] = status;
}

}  // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_io_github_megajava505_androidport_runtimewine_WineAhbPresenter_nativeCreate(
    JNIEnv* env,
    jclass,
    jobject surface
) {
    if (surface == nullptr) return 0;
    ANativeWindow* window = ANativeWindow_fromSurface(env, surface);
    if (window == nullptr) return 0;
    auto* presenter = new (std::nothrow) Presenter();
    if (presenter == nullptr) {
        ANativeWindow_release(window);
        return 0;
    }
    presenter->window = window;
    return reinterpret_cast<jlong>(presenter);
}

extern "C" JNIEXPORT jlong JNICALL
Java_io_github_megajava505_androidport_runtimewine_WineAhbPresenter_nativeGetHardwareBuffer(
    JNIEnv*,
    jclass,
    jlong handle,
    jint width,
    jint height,
    jboolean useBgra8888
) {
    auto* presenter = reinterpret_cast<Presenter*>(handle);
    if (presenter == nullptr || width <= 0 || height <= 0 ||
        static_cast<uint32_t>(width) > kMaxDimension ||
        static_cast<uint32_t>(height) > kMaxDimension ||
        static_cast<uint64_t>(width) * static_cast<uint64_t>(height) > kMaxPixels) {
        return 0;
    }
    std::lock_guard<std::mutex> guard(presenter->mutex);
    const uint32_t format = useBgra8888 == JNI_TRUE
        ? kBgra8888
        : AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM;
    if (presenter->buffer != nullptr) {
        if (presenter->bufferDesc.width != static_cast<uint32_t>(width) ||
            presenter->bufferDesc.height != static_cast<uint32_t>(height) ||
            presenter->bufferDesc.format != format) {
            return 0;
        }
        return reinterpret_cast<jlong>(presenter->buffer);
    }
    AHardwareBuffer_Desc descriptor{};
    descriptor.width = static_cast<uint32_t>(width);
    descriptor.height = static_cast<uint32_t>(height);
    descriptor.layers = 1;
    descriptor.format = format;
    descriptor.usage = AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE |
        AHARDWAREBUFFER_USAGE_GPU_COLOR_OUTPUT;
    if (AHardwareBuffer_isSupported(&descriptor) != 1 ||
        AHardwareBuffer_allocate(&descriptor, &presenter->buffer) != 0 ||
        presenter->buffer == nullptr) {
        presenter->buffer = nullptr;
        return 0;
    }
    AHardwareBuffer_describe(presenter->buffer, &presenter->bufferDesc);
    return reinterpret_cast<jlong>(presenter->buffer);
}

extern "C" JNIEXPORT jstring JNICALL
Java_io_github_megajava505_androidport_runtimewine_WineAhbPresenter_nativePresent(
    JNIEnv* env,
    jclass,
    jlong handle,
    jint expectedRed,
    jint expectedGreen,
    jint expectedBlue,
    jint expectedAlpha,
    jintArray javaValues
) {
    std::array<jint, kValueCount> values{};
    initializeOutput(values, kInvalidHandle);
    auto* presenter = reinterpret_cast<Presenter*>(handle);
    std::string detail = "presenter-handle-invalid";
    if (presenter != nullptr && javaValues != nullptr &&
        env->GetArrayLength(javaValues) >= static_cast<jsize>(kValueCount)) {
        std::lock_guard<std::mutex> guard(presenter->mutex);
        const auto started = std::chrono::steady_clock::now();
        initializeOutput(values, kInternalError);
        values[2] = static_cast<jint>(presenter->bufferDesc.width);
        values[3] = static_cast<jint>(presenter->bufferDesc.height);
        values[4] = static_cast<jint>(presenter->bufferDesc.format);
        Status status = makeCurrentAndInitialize(presenter, detail);
        std::array<uint8_t, 4> pixel{};
        if (status == kFramePresented) {
            static constexpr GLfloat vertices[] = {
                -1.0F, -1.0F, 0.0F, 0.0F,
                 1.0F, -1.0F, 1.0F, 0.0F,
                -1.0F,  1.0F, 0.0F, 1.0F,
                 1.0F,  1.0F, 1.0F, 1.0F,
            };
            EGLint surfaceWidth = 0;
            EGLint surfaceHeight = 0;
            eglQuerySurface(presenter->display, presenter->surface, EGL_WIDTH, &surfaceWidth);
            eglQuerySurface(presenter->display, presenter->surface, EGL_HEIGHT, &surfaceHeight);
            glViewport(0, 0, surfaceWidth, surfaceHeight);
            glDisable(GL_BLEND);
            glUseProgram(presenter->program);
            glActiveTexture(GL_TEXTURE0);
            glBindTexture(GL_TEXTURE_2D, presenter->texture);
            glUniform1i(presenter->samplerLocation, 0);
            glEnableVertexAttribArray(static_cast<GLuint>(presenter->positionLocation));
            glEnableVertexAttribArray(
                static_cast<GLuint>(presenter->textureCoordinateLocation));
            glVertexAttribPointer(
                static_cast<GLuint>(presenter->positionLocation),
                2,
                GL_FLOAT,
                GL_FALSE,
                4 * sizeof(GLfloat),
                vertices);
            glVertexAttribPointer(
                static_cast<GLuint>(presenter->textureCoordinateLocation),
                2,
                GL_FLOAT,
                GL_FALSE,
                4 * sizeof(GLfloat),
                vertices + 2);
            glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
            glFinish();
            if (surfaceWidth <= 0 || surfaceHeight <= 0 || glGetError() != GL_NO_ERROR) {
                status = kDrawFailed;
                detail = "gl-draw-failed";
            } else {
                glReadPixels(
                    surfaceWidth / 2,
                    surfaceHeight / 2,
                    1,
                    1,
                    GL_RGBA,
                    GL_UNSIGNED_BYTE,
                    pixel.data());
                if (glGetError() != GL_NO_ERROR) {
                    status = kDrawFailed;
                    detail = "gl-read-pixel-failed";
                } else if (eglSwapBuffers(presenter->display, presenter->surface) != EGL_TRUE) {
                    status = kSwapFailed;
                    detail = "egl-swap-buffers-failed";
                } else {
                    constexpr int kTolerance = 8;
                    const std::array<int, 4> expected = {
                        expectedRed,
                        expectedGreen,
                        expectedBlue,
                        expectedAlpha,
                    };
                    bool matches = true;
                    for (size_t index = 0; index < pixel.size(); ++index) {
                        const int difference = static_cast<int>(pixel[index]) - expected[index];
                        if (difference < -kTolerance || difference > kTolerance) matches = false;
                    }
                    if (!matches) {
                        status = kPixelMismatch;
                        detail = "presented-pixel-mismatch";
                    } else {
                        ++presenter->frameCount;
                        detail = "ahardwarebuffer-frame-presented";
                    }
                }
            }
        }
        releaseCurrent(presenter);
        values[1] = status;
        values[5] = static_cast<jint>(presenter->frameCount);
        values[6] = static_cast<jint>(
            static_cast<uint32_t>(pixel[0]) |
            (static_cast<uint32_t>(pixel[1]) << 8U) |
            (static_cast<uint32_t>(pixel[2]) << 16U) |
            (static_cast<uint32_t>(pixel[3]) << 24U));
        const auto elapsed = std::chrono::duration_cast<std::chrono::microseconds>(
            std::chrono::steady_clock::now() - started).count();
        values[7] = static_cast<jint>(elapsed > std::numeric_limits<jint>::max()
            ? std::numeric_limits<jint>::max()
            : elapsed);
    }
    if (javaValues != nullptr &&
        env->GetArrayLength(javaValues) >= static_cast<jsize>(kValueCount)) {
        env->SetIntArrayRegion(
            javaValues,
            0,
            static_cast<jsize>(values.size()),
            values.data());
    }
    return env->NewStringUTF(detail.c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_megajava505_androidport_runtimewine_WineAhbPresenter_nativeClose(
    JNIEnv*,
    jclass,
    jlong handle
) {
    auto* presenter = reinterpret_cast<Presenter*>(handle);
    destroyPresenter(presenter);
    delete presenter;
}
