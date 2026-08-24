#!/usr/bin/env python3
"""Build the pinned Winlator Vortek ARM64 Android host from source.

The imported renderer is compiled in full and exposed only through a same-UID,
single-client diagnostic server.  The normal Wine route remains closed until a
device frame test exists and the guest-controlled serializer is audited further.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import shutil
import subprocess
import tempfile
from pathlib import Path

try:
    from build_vortek_guest_android import (
        HARDENED_SOCKET_UTILS,
        SOCKET_UTILS_SHA256,
        digest,
        replace_exact,
        run,
        safe_export,
        tool,
        validate_ndk,
    )
    from vortek_profile_contract import (
        VULKAN_HEADERS_REVISION,
        VULKAN_HEADER_VERSION,
        WINLATOR_APP_REVISION,
        audit as audit_profile,
    )
except ModuleNotFoundError:
    from tools.build_vortek_guest_android import (
        HARDENED_SOCKET_UTILS,
        SOCKET_UTILS_SHA256,
        digest,
        replace_exact,
        run,
        safe_export,
        tool,
        validate_ndk,
    )
    from tools.vortek_profile_contract import (
        VULKAN_HEADERS_REVISION,
        VULKAN_HEADER_VERSION,
        WINLATOR_APP_REVISION,
        audit as audit_profile,
    )


EXPECTED_NDK = "28.2.13676358"
EXPECTED_API = 29
EXPECTED_ABI = "arm64-v8a"
WINLATOR_HEADER_SHA256 = "30d25dd7b7bbdbafed6c47ceea70abcb7772c28c66b2eb7353a511cbf076fc9c"
VORTEK_HEADER_SHA256 = "80d740d6a672d2487331a4fff5da0d30fdd8d074db03bc9876146ccd37f06cd2"
RING_BUFFER_SHA256 = "b957fd488034d364447f5cc274a778e54d808a2a25a3c3ca649c2e315538be18"
VK_CONTEXT_SHA256 = "38e0aea55463fcd5bc8598fc3c1db7decbc4c716da9f4c30b84fe35d273d9afb"
VK_CONTEXT_HEADER_SHA256 = "e9a83c4b8a4d9cdc0aeb6bc42234608fd787eb0ca8e56c6abd58ea843ba5aba8"
REQUEST_HANDLER_SHA256 = "00b010a213413a8c2a0f18cf8794c8d47ee06325197fe7632e3368e2bf04bc25"
XWINDOW_SWAPCHAIN_SHA256 = "ff7820c49d8647a886d845c1276040bd6c206e2265aab3d6f24199ef405ecd9f"
HARDENED_XWINDOW_SWAPCHAIN_SHA256 = "bd5554eb1eefb4f109dd3fd044e9f45701d1df88b9da1644a7f8883390098f0e"
APP_CACHE_DIR = "/data/user/0/io.github.megajava505.androidport/cache"

HARDENED_XWINDOW_SWAPCHAIN_PATH = (
    Path(__file__).resolve().parent / "fixtures/vortek_xwindow_swapchain.c"
)

HOST_BRIDGE = r'''#include <jni.h>
#include <dlfcn.h>
#include <pthread.h>
#include <stdbool.h>
#include <stdint.h>
#include <string.h>

#include "vulkan_wrapper.h"

VulkanWrapper vulkanWrapper = {0};
bool vortekSerializerCastVkObject = true;

static pthread_mutex_t loaderMutex = PTHREAD_MUTEX_INITIALIZER;
static void* loaderHandle = NULL;
static uint32_t loaderApiVersion = 0;

__attribute__((visibility("hidden")))
bool androidPortVortekLoaderReady(void) {
    pthread_mutex_lock(&loaderMutex);
    bool ready = loaderHandle != NULL && loaderApiVersion >= VK_API_VERSION_1_3;
    pthread_mutex_unlock(&loaderMutex);
    return ready;
}

JNIEXPORT jint JNICALL
Java_io_github_megajava505_androidport_runtimewine_WineVortekHostBridge_nativeInitializeSystemVulkan(
        JNIEnv* env, jclass cls) {
    (void)env;
    (void)cls;
    pthread_mutex_lock(&loaderMutex);
    if (loaderHandle != NULL && loaderApiVersion != 0) {
        jint result = (jint)loaderApiVersion;
        pthread_mutex_unlock(&loaderMutex);
        return result;
    }

    void* candidate = dlopen("libvulkan.so", RTLD_NOW | RTLD_LOCAL);
    if (candidate == NULL) {
        pthread_mutex_unlock(&loaderMutex);
        return -2;
    }

    initVulkanWrapper(&vulkanWrapper, candidate);
    if (vulkanWrapper.vkCreateInstance == NULL ||
        vulkanWrapper.vkEnumerateInstanceExtensionProperties == NULL ||
        vulkanWrapper.vkGetInstanceProcAddr == NULL ||
        vulkanWrapper.vkGetDeviceProcAddr == NULL) {
        memset(&vulkanWrapper, 0, sizeof(vulkanWrapper));
        dlclose(candidate);
        pthread_mutex_unlock(&loaderMutex);
        return -3;
    }

    uint32_t version = VK_API_VERSION_1_0;
    if (vulkanWrapper.vkEnumerateInstanceVersion != NULL &&
        vulkanWrapper.vkEnumerateInstanceVersion(&version) != VK_SUCCESS) {
        memset(&vulkanWrapper, 0, sizeof(vulkanWrapper));
        dlclose(candidate);
        pthread_mutex_unlock(&loaderMutex);
        return -4;
    }

    loaderHandle = candidate;
    loaderApiVersion = version;
    pthread_mutex_unlock(&loaderMutex);
    return (jint)version;
}
'''

HOST_SERVER = r'''#define _GNU_SOURCE
#include <jni.h>
#include <errno.h>
#include <poll.h>
#include <pthread.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <sys/eventfd.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/un.h>
#include <unistd.h>

#include "vk_context.h"

#define DIAGNOSTIC_STATE_LISTENING 1
#define DIAGNOSTIC_STATE_CLIENT_VERIFIED 2
#define DIAGNOSTIC_STATE_CONTEXT_ACTIVE 3
#define DIAGNOSTIC_STATE_COMPLETED 4
#define DIAGNOSTIC_STATE_STOPPED 5
#define DIAGNOSTIC_ERROR_BIND -10
#define DIAGNOSTIC_ERROR_ACCEPT -11
#define DIAGNOSTIC_ERROR_PEER -12
#define DIAGNOSTIC_ERROR_PROTOCOL -13
#define DIAGNOSTIC_ERROR_CONTEXT -14
#define MAX_EXTRA_DATA_SIZE (64 * 1024 * 1024)

extern bool androidPortVortekLoaderReady(void);

typedef struct DiagnosticServer {
    JavaVM* jvm;
    jobject callbacks;
    jobject options;
    pthread_t thread;
    pthread_mutex_t mutex;
    int listenFd;
    int stopFd;
    int clientFd;
    int state;
    char path[sizeof(((struct sockaddr_un*)0)->sun_path)];
} DiagnosticServer;

static pthread_mutex_t activeMutex = PTHREAD_MUTEX_INITIALIZER;
static DiagnosticServer* activeServer = NULL;
__attribute__((used)) static const char diagnosticSecurityContract[] =
    "android-port-vortek-diagnostic:SO_PEERCRED:same-UID:single-client";

static void setState(DiagnosticServer* server, int state) {
    pthread_mutex_lock(&server->mutex);
    server->state = state;
    pthread_mutex_unlock(&server->mutex);
}

static void closeFd(int* fd) {
    if (*fd >= 0) {
        close(*fd);
        *fd = -1;
    }
}

static bool clearException(JNIEnv* env) {
    if (!(*env)->ExceptionCheck(env)) return false;
    (*env)->ExceptionClear(env);
    return true;
}

static bool validateJavaContract(JNIEnv* env, jobject callbacks, jobject options) {
    if (callbacks == NULL || options == NULL) return false;
    jclass callbacksClass = (*env)->GetObjectClass(env, callbacks);
    jclass optionsClass = (*env)->GetObjectClass(env, options);
    if (callbacksClass == NULL || optionsClass == NULL || clearException(env)) return false;

    bool valid =
        (*env)->GetMethodID(env, callbacksClass, "getWindowWidth", "(I)I") != NULL &&
        (*env)->GetMethodID(env, callbacksClass, "getWindowHeight", "(I)I") != NULL &&
        (*env)->GetMethodID(env, callbacksClass, "getWindowHardwareBuffer", "(IZ)J") != NULL &&
        (*env)->GetMethodID(env, callbacksClass, "updateWindowContent", "(I)V") != NULL &&
        (*env)->GetFieldID(env, optionsClass, "vkMaxVersion", "I") != NULL &&
        (*env)->GetFieldID(env, optionsClass, "maxDeviceMemory", "S") != NULL &&
        (*env)->GetFieldID(env, optionsClass, "imageCacheSize", "S") != NULL &&
        (*env)->GetFieldID(env, optionsClass, "resourceMemoryType", "B") != NULL &&
        (*env)->GetFieldID(
            env, optionsClass, "exposedDeviceExtensions", "[Ljava/lang/String;") != NULL;
    if (clearException(env)) valid = false;
    (*env)->DeleteLocalRef(env, callbacksClass);
    (*env)->DeleteLocalRef(env, optionsClass);
    return valid;
}

static bool copyAndValidatePath(JNIEnv* env, jstring pathString, char* output) {
    if (pathString == NULL) return false;
    const char* path = (*env)->GetStringUTFChars(env, pathString, NULL);
    if (path == NULL || clearException(env)) return false;

    const char* userPrefix = "/data/user/0/io.github.megajava505.androidport/";
    const char* legacyPrefix = "/data/data/io.github.megajava505.androidport/";
    size_t length = strlen(path);
    bool valid = length > strlen(userPrefix) && length < sizeof(((struct sockaddr_un*)0)->sun_path);
    valid = valid &&
        (strncmp(path, userPrefix, strlen(userPrefix)) == 0 ||
         strncmp(path, legacyPrefix, strlen(legacyPrefix)) == 0);
    valid = valid && strstr(path, "//") == NULL && strstr(path, "/../") == NULL &&
        strstr(path, "/./") == NULL;
    valid = valid && !(length >= 3 && strcmp(path + length - 3, "/..") == 0) &&
        !(length >= 2 && strcmp(path + length - 2, "/.") == 0);

    char parent[sizeof(((struct sockaddr_un*)0)->sun_path)] = {0};
    if (valid) {
        memcpy(parent, path, length + 1);
        char* slash = strrchr(parent, '/');
        if (slash == NULL || slash == parent) valid = false;
        else *slash = '\0';
    }
    struct stat parentStat;
    if (valid &&
        (lstat(parent, &parentStat) != 0 || !S_ISDIR(parentStat.st_mode) ||
         parentStat.st_uid != getuid() || S_ISLNK(parentStat.st_mode))) {
        valid = false;
    }
    struct stat existing;
    if (valid) {
        errno = 0;
        if (lstat(path, &existing) == 0 || errno != ENOENT) valid = false;
    }
    if (valid) memcpy(output, path, length + 1);
    (*env)->ReleaseStringUTFChars(env, pathString, path);
    return valid;
}

static bool readExact(
        DiagnosticServer* server, int fd, void* output, size_t size, bool* stopped) {
    char* cursor = output;
    *stopped = false;
    while (size > 0) {
        struct pollfd pollFds[2] = {
            {.fd = server->stopFd, .events = POLLIN},
            {.fd = fd, .events = POLLIN},
        };
        int pollResult;
        do pollResult = poll(pollFds, 2, -1); while (pollResult < 0 && errno == EINTR);
        if (pollResult < 0) return false;
        if (pollFds[0].revents != 0) {
            *stopped = true;
            return false;
        }
        if ((pollFds[1].revents & (POLLERR | POLLNVAL)) != 0) return false;
        if ((pollFds[1].revents & (POLLIN | POLLHUP)) != 0) {
            ssize_t count;
            do count = read(fd, cursor, size); while (count < 0 && errno == EINTR);
            if (count <= 0) return false;
            cursor += count;
            size -= (size_t)count;
        }
    }
    return true;
}

static int acceptVerifiedClient(DiagnosticServer* server) {
    struct pollfd pollFds[2] = {
        {.fd = server->stopFd, .events = POLLIN},
        {.fd = server->listenFd, .events = POLLIN},
    };
    int pollResult;
    do pollResult = poll(pollFds, 2, -1); while (pollResult < 0 && errno == EINTR);
    if (pollResult < 0 || pollFds[0].revents != 0) return -1;
    if ((pollFds[1].revents & POLLIN) == 0) return -1;

    int clientFd;
    do clientFd = accept4(server->listenFd, NULL, NULL, SOCK_CLOEXEC); while (
        clientFd < 0 && errno == EINTR);
    if (clientFd < 0) return -1;

    struct ucred credentials = {0};
    socklen_t credentialsSize = sizeof(credentials);
    if (getsockopt(clientFd, SOL_SOCKET, SO_PEERCRED, &credentials, &credentialsSize) != 0 ||
        credentialsSize != sizeof(credentials) || credentials.uid != getuid()) {
        close(clientFd);
        return -2;
    }
    return clientFd;
}

static void* serverThread(void* parameter) {
    DiagnosticServer* server = parameter;
    JNIEnv* env = NULL;
    if ((*server->jvm)->AttachCurrentThread(server->jvm, &env, NULL) != JNI_OK) {
        setState(server, DIAGNOSTIC_ERROR_CONTEXT);
        return NULL;
    }

    int clientFd = acceptVerifiedClient(server);
    pthread_mutex_lock(&server->mutex);
    closeFd(&server->listenFd);
    if (clientFd >= 0) server->clientFd = clientFd;
    pthread_mutex_unlock(&server->mutex);
    if (clientFd < 0) {
        setState(server, clientFd == -2 ? DIAGNOSTIC_ERROR_PEER : DIAGNOSTIC_ERROR_ACCEPT);
        (*server->jvm)->DetachCurrentThread(server->jvm);
        return NULL;
    }
    setState(server, DIAGNOSTIC_STATE_CLIENT_VERIFIED);

    int32_t header[2] = {0};
    bool stopped = false;
    VkContext* context = NULL;
    if (!readExact(server, clientFd, header, sizeof(header), &stopped) ||
        header[0] != REQUEST_CODE_CREATE_CONTEXT || header[1] != 0) {
        setState(server, stopped ? DIAGNOSTIC_STATE_STOPPED : DIAGNOSTIC_ERROR_PROTOCOL);
        goto finished;
    }

    context = createVkContext(env, server->callbacks, clientFd, server->options);
    if (context == NULL) {
        setState(server, DIAGNOSTIC_ERROR_CONTEXT);
        goto finished;
    }
    setState(server, DIAGNOSTIC_STATE_CONTEXT_ACTIVE);

    while (readExact(server, clientFd, header, sizeof(header), &stopped)) {
        uint32_t requestCode = (uint32_t)header[0];
        uint16_t requestId = (uint16_t)(requestCode & 0xffffu);
        if ((requestCode >> 16) != REQUEST_CODE_SEND_EXTRA_DATA || requestId == 0 ||
            header[1] <= 0 || header[1] > MAX_EXTRA_DATA_SIZE) {
            setState(server, DIAGNOSTIC_ERROR_PROTOCOL);
            goto finished;
        }
        void* data = malloc((size_t)header[1]);
        if (data == NULL || !readExact(server, clientFd, data, (size_t)header[1], &stopped) ||
            !enqueueExtraDataRequest(context, requestId, data, header[1])) {
            free(data);
            setState(
                server,
                stopped ? DIAGNOSTIC_STATE_STOPPED : DIAGNOSTIC_ERROR_PROTOCOL);
            goto finished;
        }
    }
    setState(server, stopped ? DIAGNOSTIC_STATE_STOPPED : DIAGNOSTIC_STATE_COMPLETED);

finished:
    if (context != NULL) destroyVkContext(env, context);
    pthread_mutex_lock(&server->mutex);
    closeFd(&server->clientFd);
    pthread_mutex_unlock(&server->mutex);
    (*server->jvm)->DetachCurrentThread(server->jvm);
    return NULL;
}

static void releaseServer(JNIEnv* env, DiagnosticServer* server) {
    closeFd(&server->clientFd);
    closeFd(&server->listenFd);
    closeFd(&server->stopFd);
    if (server->path[0] != '\0') {
        struct stat pathStat;
        if (lstat(server->path, &pathStat) == 0 && S_ISSOCK(pathStat.st_mode) &&
            pathStat.st_uid == getuid()) {
            unlink(server->path);
        }
    }
    if (server->callbacks != NULL) (*env)->DeleteGlobalRef(env, server->callbacks);
    if (server->options != NULL) (*env)->DeleteGlobalRef(env, server->options);
    pthread_mutex_destroy(&server->mutex);
    free(server);
}

JNIEXPORT jboolean JNICALL
Java_io_github_megajava505_androidport_runtimewine_WineVortekDiagnosticServer_nativeStart(
        JNIEnv* env, jclass cls, jstring path, jobject callbacks, jobject options) {
    (void)cls;
    if (!androidPortVortekLoaderReady() || !validateJavaContract(env, callbacks, options)) {
        return JNI_FALSE;
    }

    pthread_mutex_lock(&activeMutex);
    if (activeServer != NULL) {
        pthread_mutex_unlock(&activeMutex);
        return JNI_FALSE;
    }

    DiagnosticServer* server = calloc(1, sizeof(DiagnosticServer));
    if (server == NULL) {
        pthread_mutex_unlock(&activeMutex);
        return JNI_FALSE;
    }
    server->listenFd = -1;
    server->stopFd = -1;
    server->clientFd = -1;
    pthread_mutex_init(&server->mutex, NULL);

    bool valid = copyAndValidatePath(env, path, server->path);
    if (valid) valid = (*env)->GetJavaVM(env, &server->jvm) == JNI_OK;
    if (valid) server->callbacks = (*env)->NewGlobalRef(env, callbacks);
    if (valid) server->options = (*env)->NewGlobalRef(env, options);
    if (clearException(env) || server->callbacks == NULL || server->options == NULL) valid = false;
    if (valid) server->listenFd = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (valid) valid = server->listenFd >= 0;
    if (valid) server->stopFd = eventfd(0, EFD_CLOEXEC | EFD_NONBLOCK);
    if (valid) valid = server->stopFd >= 0;

    struct sockaddr_un address = {.sun_family = AF_UNIX};
    if (valid) memcpy(address.sun_path, server->path, strlen(server->path) + 1);
    if (valid) valid = bind(server->listenFd, (struct sockaddr*)&address, sizeof(address)) == 0;
    if (valid) valid = chmod(server->path, S_IRUSR | S_IWUSR) == 0;
    if (valid) valid = listen(server->listenFd, 1) == 0;
    if (valid) {
        server->state = DIAGNOSTIC_STATE_LISTENING;
        activeServer = server;
        if (pthread_create(&server->thread, NULL, serverThread, server) != 0) {
            activeServer = NULL;
            valid = false;
        }
    }
    pthread_mutex_unlock(&activeMutex);

    if (!valid) {
        releaseServer(env, server);
        return JNI_FALSE;
    }
    return JNI_TRUE;
}

JNIEXPORT jint JNICALL
Java_io_github_megajava505_androidport_runtimewine_WineVortekDiagnosticServer_nativeState(
        JNIEnv* env, jclass cls) {
    (void)env;
    (void)cls;
    pthread_mutex_lock(&activeMutex);
    DiagnosticServer* server = activeServer;
    int state = 0;
    if (server != NULL) {
        pthread_mutex_lock(&server->mutex);
        state = server->state;
        pthread_mutex_unlock(&server->mutex);
    }
    pthread_mutex_unlock(&activeMutex);
    return state;
}

JNIEXPORT void JNICALL
Java_io_github_megajava505_androidport_runtimewine_WineVortekDiagnosticServer_nativeStop(
        JNIEnv* env, jclass cls) {
    (void)cls;
    pthread_mutex_lock(&activeMutex);
    DiagnosticServer* server = activeServer;
    activeServer = NULL;
    pthread_mutex_unlock(&activeMutex);
    if (server == NULL) return;

    uint64_t signal = 1;
    (void)write(server->stopFd, &signal, sizeof(signal));
    pthread_mutex_lock(&server->mutex);
    if (server->clientFd >= 0) shutdown(server->clientFd, SHUT_RDWR);
    if (server->listenFd >= 0) shutdown(server->listenFd, SHUT_RDWR);
    pthread_mutex_unlock(&server->mutex);
    pthread_join(server->thread, NULL);
    releaseServer(env, server);
}
'''

SHARED_MEMORY = r'''#include <android/sharedmem.h>
#include <fcntl.h>
#include <stdint.h>
#include <sys/mman.h>
#include <sys/syscall.h>
#include <unistd.h>

int ashmemCreateRegion(const char* name, int64_t size) {
    if (name == NULL || size <= 0) return -1;
    return ASharedMemory_create(name, (size_t)size);
}

int createMemoryFd(const char* name, int64_t size) {
    if (name == NULL || size <= 0) return -1;
#ifdef __NR_memfd_create
    int fd = (int)syscall(__NR_memfd_create, name, MFD_CLOEXEC | MFD_ALLOW_SEALING);
    if (fd < 0) return -1;
    if (ftruncate(fd, size) == 0) return fd;
    close(fd);
#endif
    return -1;
}
'''

AHB_FD_FAIL_CLOSED = r'''#include <android/hardware_buffer.h>

/* Android has no public NDK API for extracting an AHardwareBuffer's fd.
 * System-Vulkan mode uses explicit external-memory fds; the private Winlator
 * native-handle shortcut is deliberately disabled. */
int AHardwareBuffer_getFd(AHardwareBuffer* hardwareBuffer) {
    (void)hardwareBuffer;
    return -1;
}
'''

CMAKE = r'''cmake_minimum_required(VERSION 3.22.1)
project(android_port_vortek_host LANGUAGES C)

set(CMAKE_C_STANDARD 17)
set(CMAKE_C_STANDARD_REQUIRED ON)
set(CMAKE_C_EXTENSIONS ON)

add_library(wine_vortek_host SHARED
    host_bridge.c
    host_server.c
    shared_memory.c
    ahb_fd_fail_closed.c
    ../app/src/main/cpp/winlator/src/arrays.c
    ../app/src/main/cpp/winlator/src/ring_buffer.c
    ../app/src/main/cpp/vortekrenderer/src/vk_object.c
    ../app/src/main/cpp/vortekrenderer/src/request_handler.c
    ../app/src/main/cpp/vortekrenderer/src/vulkan_helper.c
    ../app/src/main/cpp/vortekrenderer/src/vk_context.c
    ../app/src/main/cpp/vortekrenderer/src/resource_memory.c
    ../app/src/main/cpp/vortekrenderer/src/xwindow_swapchain.c
    ../app/src/main/cpp/vortekrenderer/src/texture_decoder.c
    ../app/src/main/cpp/vortekrenderer/src/shader_inspector.c
    ../app/src/main/cpp/vortekrenderer/src/async_pipeline_creator.c
    ../app/src/main/cpp/vortekrenderer/src/timeline_semaphore.c)

target_include_directories(wine_vortek_host PRIVATE
    ../app/src/main/cpp/vortekrenderer/include
    ../app/src/main/cpp/winlator/include)
target_compile_definitions(wine_vortek_host PRIVATE
    VK_USE_PLATFORM_ANDROID_KHR
    _FORTIFY_SOURCE=2)
target_compile_options(wine_vortek_host PRIVATE
    -O2
    -fstack-protector-strong
    -fvisibility=hidden
    -Wall
    -Wextra
    -Wno-unused-function
    -Wno-unused-parameter
    -Wno-sign-compare
    -Wno-missing-field-initializers
    -Wno-incompatible-pointer-types-discards-qualifiers
    -Wno-implicit-fallthrough)
target_link_libraries(wine_vortek_host PRIVATE android dl log m)
target_link_options(wine_vortek_host PRIVATE
    "-Wl,--no-undefined"
    "-Wl,--no-gc-sections"
    "-Wl,-z,max-page-size=16384"
    "-Wl,-z,common-page-size=16384")
'''


def ensure_digest(path: Path, expected: str, label: str) -> None:
    actual = digest(path)
    if actual != expected:
        raise RuntimeError(f"{label} drifted: expected {expected}, got {actual}")


def patch_host_source(source: Path) -> dict[str, str]:
    cpp = source / "app/src/main/cpp"
    winlator_header = cpp / "winlator/include/winlator.h"
    socket_header = cpp / "winlator/include/socket_utils.h"
    vortek_header = cpp / "vortekrenderer/include/vortek.h"
    ring_buffer = cpp / "winlator/src/ring_buffer.c"
    vk_context = cpp / "vortekrenderer/src/vk_context.c"
    vk_context_header = cpp / "vortekrenderer/include/vk_context.h"
    request_handler = cpp / "vortekrenderer/src/request_handler.c"
    xwindow_swapchain = cpp / "vortekrenderer/src/xwindow_swapchain.c"

    ensure_digest(winlator_header, WINLATOR_HEADER_SHA256, "Winlator core header")
    ensure_digest(socket_header, SOCKET_UTILS_SHA256, "Winlator socket boundary")
    ensure_digest(vortek_header, VORTEK_HEADER_SHA256, "Vortek host protocol header")
    ensure_digest(ring_buffer, RING_BUFFER_SHA256, "Winlator ring buffer")
    ensure_digest(vk_context, VK_CONTEXT_SHA256, "Vortek context implementation")
    ensure_digest(
        vk_context_header,
        VK_CONTEXT_HEADER_SHA256,
        "Vortek context boundary",
    )
    ensure_digest(request_handler, REQUEST_HANDLER_SHA256, "Vortek request handler")
    ensure_digest(xwindow_swapchain, XWINDOW_SWAPCHAIN_SHA256, "Vortek X window swapchain")
    ensure_digest(
        HARDENED_XWINDOW_SWAPCHAIN_PATH,
        HARDENED_XWINDOW_SWAPCHAIN_SHA256,
        "Android Port hardened X window swapchain",
    )
    xwindow_swapchain.write_text(
        HARDENED_XWINDOW_SWAPCHAIN_PATH.read_text(encoding="utf-8"),
        encoding="utf-8",
        newline="\n",
    )

    replace_exact(
        winlator_header,
        '#define APP_CACHE_DIR "/data/data/com.winlator/cache"',
        f'#define APP_CACHE_DIR "{APP_CACHE_DIR}"',
    )
    socket_header.write_text(HARDENED_SOCKET_UTILS, encoding="utf-8", newline="\n")
    replace_exact(
        vortek_header,
        "    int requestCode = *(int*)(header + 0);\n"
        "    int size = *(int*)(header + 4);\n\n"
        "    if (size > 0) {",
        "    int requestCode = 0;\n"
        "    int size = 0;\n"
        "    memcpy(&requestCode, header, sizeof(requestCode));\n"
        "    memcpy(&size, header + sizeof(requestCode), sizeof(size));\n"
        "    if (size < 0 || (uint32_t)size > ring->bufferSize) return VK_ERROR_DEVICE_LOST;\n\n"
        "    if (size > 0) {",
    )
    replace_exact(
        ring_buffer,
        "    if (sharedData == MAP_FAILED) return NULL;\n    memset(sharedData, 0, shmSize);",
        "    if (sharedData == MAP_FAILED) {\n"
        "        free(ring);\n"
        "        return NULL;\n"
        "    }\n"
        "    memset(sharedData, 0, shmSize);\n"
        "    ring->sharedData = sharedData;",
    )
    replace_exact(
        vk_context,
        '''static bool setupRingBuffers(VkContext* context) {
    int shmFds[2];
    shmFds[0] = ashmemCreateRegion("vt-server-ring", RingBuffer_getSHMemSize(SERVER_RING_BUFFER_SIZE));
    shmFds[1] = ashmemCreateRegion("vt-client-ring", RingBuffer_getSHMemSize(CLIENT_RING_BUFFER_SIZE));

    context->serverRing = RingBuffer_create(shmFds[0], SERVER_RING_BUFFER_SIZE);
    if (!context->serverRing) return false;

    context->clientRing = RingBuffer_create(shmFds[1], CLIENT_RING_BUFFER_SIZE);
    if (!context->clientRing) return false;

    int result = send_fds(context->clientFd, shmFds, 2, NULL, 0);
    close(shmFds[0]);
    close(shmFds[1]);

    if (result < 0) return false;

    pthread_create(&context->requestHandlerThread, NULL, requestHandlerThread, context);
    return true;
}''',
        '''static bool setupRingBuffers(VkContext* context) {
    int shmFds[2] = {-1, -1};
    shmFds[0] = ashmemCreateRegion("vt-server-ring", RingBuffer_getSHMemSize(SERVER_RING_BUFFER_SIZE));
    shmFds[1] = ashmemCreateRegion("vt-client-ring", RingBuffer_getSHMemSize(CLIENT_RING_BUFFER_SIZE));
    if (shmFds[0] < 0 || shmFds[1] < 0) goto failed;

    context->serverRing = RingBuffer_create(shmFds[0], SERVER_RING_BUFFER_SIZE);
    if (!context->serverRing) goto failed;

    context->clientRing = RingBuffer_create(shmFds[1], CLIENT_RING_BUFFER_SIZE);
    if (!context->clientRing) goto failed;

    int result = send_fds(context->clientFd, shmFds, 2, NULL, 0);
    close(shmFds[0]);
    close(shmFds[1]);
    shmFds[0] = -1;
    shmFds[1] = -1;
    if (result < 0) goto failed;

    if (pthread_create(&context->requestHandlerThread, NULL, requestHandlerThread, context) != 0) {
        context->requestHandlerThread = 0;
        goto failed;
    }
    return true;

failed:
    if (shmFds[0] >= 0) close(shmFds[0]);
    if (shmFds[1] >= 0) close(shmFds[1]);
    if (context->serverRing) {
        RingBuffer_free(context->serverRing);
        context->serverRing = NULL;
    }
    if (context->clientRing) {
        RingBuffer_free(context->clientRing);
        context->clientRing = NULL;
    }
    return false;
}''',
    )
    replace_exact(
        vk_context,
        '''void destroyVkContext(JNIEnv* env, VkContext* context) {
    context->status = VK_ERROR_DEVICE_LOST;

    if (context->requestHandlerThread) {
        RingBuffer_setStatus(context->serverRing, RING_STATUS_EXIT);
        RingBuffer_setStatus(context->clientRing, RING_STATUS_EXIT);
        pthread_join(context->requestHandlerThread, NULL);

        ThreadPool_destroy(context->threadPool);
        context->threadPool = NULL;

        context->requestHandlerThread = 0;
        RingBuffer_free(context->serverRing);
        RingBuffer_free(context->clientRing);
    }

    if (context->jmethods.obj) {
        (*env)->DeleteGlobalRef(env, context->jmethods.obj);
        context->jmethods.obj = NULL;
    }

    context->graphicsQueueIndex = 0;

    if (context->textureDecoder) {
        TextureDecoder_destroy(context->textureDecoder);
        context->textureDecoder = NULL;
    }

    ArrayList_free(context->exposedDeviceExtensions, true);
    context->exposedDeviceExtensions = NULL;

    ArrayList_free(context->disabledDeviceExtensions, true);
    context->disabledDeviceExtensions = NULL;

    ArrayList_free(&context->extraDataRequests, true);
    pthread_mutex_destroy(&context->extraDataRequestsMutex);

    MEMFREE(context->memoryPool.data);
    MEMFREE(context->engineName);
    free(context);
}

bool handleExtraDataRequest(VkContext* context, uint16_t requestId, int requestLength) {
    void* data = NULL;
    if (requestLength > 0) {
        data = calloc(requestLength, 1);
        int bytesRead = sock_read(context->clientFd, data, requestLength);
        if (bytesRead != requestLength) return false;
    }

    ExtraDataRequest* extraDataRequest = calloc(1, sizeof(ExtraDataRequest));
    extraDataRequest->requestId = requestId;
    extraDataRequest->size = requestLength;
    extraDataRequest->data = data;

    pthread_mutex_lock(&context->extraDataRequestsMutex);
    ArrayList_add(&context->extraDataRequests, extraDataRequest);
    pthread_mutex_unlock(&context->extraDataRequestsMutex);
    return true;
}''',
        '''void destroyVkContext(JNIEnv* env, VkContext* context) {
    if (!context) return;
    context->status = VK_ERROR_DEVICE_LOST;

    if (context->serverRing) RingBuffer_setStatus(context->serverRing, RING_STATUS_EXIT);
    if (context->clientRing) RingBuffer_setStatus(context->clientRing, RING_STATUS_EXIT);
    if (context->requestHandlerThread) {
        pthread_join(context->requestHandlerThread, NULL);
        context->requestHandlerThread = 0;
    }

    ThreadPool_destroy(context->threadPool);
    context->threadPool = NULL;
    if (context->serverRing) {
        RingBuffer_free(context->serverRing);
        context->serverRing = NULL;
    }
    if (context->clientRing) {
        RingBuffer_free(context->clientRing);
        context->clientRing = NULL;
    }

    if (env && context->jmethods.obj) {
        (*env)->DeleteGlobalRef(env, context->jmethods.obj);
        context->jmethods.obj = NULL;
    }

    context->graphicsQueueIndex = 0;
    if (context->textureDecoder) {
        TextureDecoder_destroy(context->textureDecoder);
        context->textureDecoder = NULL;
    }
    MEMFREE(context->shaderInspector);

    ArrayList_free(context->exposedDeviceExtensions, true);
    context->exposedDeviceExtensions = NULL;
    ArrayList_free(context->disabledDeviceExtensions, true);
    context->disabledDeviceExtensions = NULL;

    pthread_mutex_lock(&context->extraDataRequestsMutex);
    for (int i = 0; i < context->extraDataRequests.size; i++) {
        ExtraDataRequest* request = context->extraDataRequests.elements[i];
        if (request) {
            MEMFREE(request->data);
            MEMFREE(request);
        }
    }
    ArrayList_free(&context->extraDataRequests, false);
    pthread_mutex_unlock(&context->extraDataRequestsMutex);
    pthread_mutex_destroy(&context->extraDataRequestsMutex);

    MEMFREE(context->memoryPool.data);
    MEMFREE(context->engineName);
    free(context);
}

bool enqueueExtraDataRequest(
        VkContext* context, uint16_t requestId, void* data, int requestLength) {
    if (!context || requestId == 0 || !data || requestLength <= 0 ||
        requestLength > 64 * 1024 * 1024) {
        return false;
    }

    ExtraDataRequest* request = calloc(1, sizeof(ExtraDataRequest));
    if (!request) return false;
    request->requestId = requestId;
    request->size = requestLength;
    request->data = data;

    bool accepted = true;
    pthread_mutex_lock(&context->extraDataRequestsMutex);
    if (context->extraDataRequests.size >= MAX_FDS) accepted = false;
    for (int i = 0; accepted && i < context->extraDataRequests.size; i++) {
        ExtraDataRequest* pending = context->extraDataRequests.elements[i];
        if (pending && pending->requestId == requestId) accepted = false;
    }
    if (accepted) ArrayList_add(&context->extraDataRequests, request);
    pthread_mutex_unlock(&context->extraDataRequestsMutex);

    if (!accepted) free(request);
    return accepted;
}''',
    )
    replace_exact(
        vk_context_header,
        "extern bool handleExtraDataRequest(VkContext* context, uint16_t requestId, int requestLength);",
        "extern bool enqueueExtraDataRequest(\n"
        "    VkContext* context, uint16_t requestId, void* data, int requestLength);",
    )
    replace_exact(
        request_handler,
        '''void vt_handle_vkEndCommandBuffer(VkContext* context) {
    int position = 0;
    char* inputBuffer = context->inputBuffer;
    uint64_t commandBufferId = *(uint64_t*)(inputBuffer);
    VkCommandBuffer commandBuffer = VkObject_fromId(commandBufferId);
    position += VK_HANDLE_BYTE_COUNT;

    while (position < context->inputBufferSize) {
        int requestCode = *(int*)(inputBuffer + position + 0);
        int size = *(int*)(inputBuffer + position + 4);

        context->inputBuffer = inputBuffer + position + HEADER_SIZE;
        HandleRequestFunc handleRequestFunc = getHandleRequestFunc(requestCode);

#if DEBUG_MODE
        println("handleRequest name=%s size=%d", requestCodeToString(requestCode), size);
#endif

        if (handleRequestFunc) handleRequestFunc(context);
        context->inputBuffer = inputBuffer;

        position += size + HEADER_SIZE;
    }

    vulkanWrapper.vkEndCommandBuffer(commandBuffer);
}''',
        '''void vt_handle_vkEndCommandBuffer(VkContext* context) {
    int position = 0;
    char* inputBuffer = context->inputBuffer;
    int inputBufferSize = context->inputBufferSize;
    if (!inputBuffer || inputBufferSize < VK_HANDLE_BYTE_COUNT) {
        context->status = VK_ERROR_DEVICE_LOST;
        return;
    }

    uint64_t commandBufferId = 0;
    memcpy(&commandBufferId, inputBuffer, sizeof(commandBufferId));
    VkCommandBuffer commandBuffer = VkObject_fromId(commandBufferId);
    position += VK_HANDLE_BYTE_COUNT;

    while (position < inputBufferSize) {
        if (inputBufferSize - position < HEADER_SIZE) {
            context->status = VK_ERROR_DEVICE_LOST;
            break;
        }
        int requestCode = 0;
        int size = 0;
        memcpy(&requestCode, inputBuffer + position, sizeof(requestCode));
        memcpy(&size, inputBuffer + position + sizeof(requestCode), sizeof(size));
        HandleRequestFunc handleRequestFunc = getHandleRequestFunc(requestCode);
        if (size < 0 || size > inputBufferSize - position - HEADER_SIZE ||
            handleRequestFunc == NULL || requestCode == REQUEST_CODE_VK_END_COMMAND_BUFFER) {
            context->status = VK_ERROR_DEVICE_LOST;
            break;
        }

        context->inputBuffer = inputBuffer + position + HEADER_SIZE;
        context->inputBufferSize = size;

#if DEBUG_MODE
        println("handleRequest name=%s size=%d", requestCodeToString(requestCode), size);
#endif

        handleRequestFunc(context);
        context->inputBuffer = inputBuffer;
        context->inputBufferSize = inputBufferSize;
        if (context->status < 0) break;
        position += size + HEADER_SIZE;
    }

    context->inputBuffer = inputBuffer;
    context->inputBufferSize = inputBufferSize;
    if (context->status >= 0) vulkanWrapper.vkEndCommandBuffer(commandBuffer);
}''',
    )
    replace_exact(
        request_handler,
        '''void vt_handle_vkGetSwapchainImagesKHR(VkContext* context) {
    uint64_t deviceId;
    uint64_t swapchainId;
    uint32_t swapchainImageCount = 0;

    vt_unserialize_vkGetSwapchainImagesKHR((VkDevice)&deviceId, (VkSwapchainKHR)&swapchainId, &swapchainImageCount, NULL, context->inputBuffer, &context->memoryPool);
    VkDevice device = VkObject_fromId(deviceId);
    XWindowSwapchain* swapchain = VkObject_fromId(swapchainId);

    VkImage* swapchainImages = swapchainImageCount > 0 ? calloc(swapchain->imageCount, sizeof(XWindowSwapchain)) : NULL;
    if (swapchainImages) {
        for (int i = 0; i < swapchain->imageCount; i++) {
            swapchainImages[i] = swapchain->images[i].image;
        }
    }
    else swapchainImageCount = swapchain->imageCount;

    VT_SERIALIZE_CMD(vkGetSwapchainImagesKHR, NULL, VK_NULL_HANDLE, &swapchainImageCount, swapchainImages);
    vt_send(context->clientRing, VK_SUCCESS, outputBuffer, bufferSize);

    MEMFREE(swapchainImages);
}''',
        '''void vt_handle_vkGetSwapchainImagesKHR(VkContext* context) {
    uint64_t deviceId;
    uint64_t swapchainId;
    uint32_t requestedCount = 0;

    vt_unserialize_vkGetSwapchainImagesKHR((VkDevice)&deviceId, (VkSwapchainKHR)&swapchainId, &requestedCount, NULL, context->inputBuffer, &context->memoryPool);
    XWindowSwapchain* swapchain = VkObject_fromId(swapchainId);
    if (!swapchain || swapchain->imageCount <= 0 || swapchain->imageCount > 2) {
        vt_send(context->clientRing, VK_ERROR_INITIALIZATION_FAILED, NULL, 0);
        return;
    }

    uint32_t availableCount = (uint32_t)swapchain->imageCount;
    uint32_t returnedCount = requestedCount == 0 ? availableCount :
        (requestedCount < availableCount ? requestedCount : availableCount);
    VkImage* swapchainImages = requestedCount > 0 ? calloc(returnedCount, sizeof(VkImage)) : NULL;
    if (requestedCount > 0 && !swapchainImages) {
        vt_send(context->clientRing, VK_ERROR_OUT_OF_HOST_MEMORY, NULL, 0);
        return;
    }
    for (uint32_t i = 0; i < returnedCount && swapchainImages; i++) {
        swapchainImages[i] = swapchain->images[i].image;
    }

    VT_SERIALIZE_CMD(vkGetSwapchainImagesKHR, NULL, VK_NULL_HANDLE, &returnedCount, swapchainImages);
    VkResult result = requestedCount > 0 && requestedCount < availableCount ?
        VK_INCOMPLETE : VK_SUCCESS;
    vt_send(context->clientRing, result, outputBuffer, bufferSize);
    MEMFREE(swapchainImages);
}''',
    )

    build = source / "android-port-vortek-host"
    build.mkdir()
    (build / "host_bridge.c").write_text(HOST_BRIDGE, encoding="utf-8", newline="\n")
    (build / "host_server.c").write_text(HOST_SERVER, encoding="utf-8", newline="\n")
    (build / "shared_memory.c").write_text(SHARED_MEMORY, encoding="utf-8", newline="\n")
    (build / "ahb_fd_fail_closed.c").write_text(
        AHB_FD_FAIL_CLOSED,
        encoding="utf-8",
        newline="\n",
    )
    (build / "CMakeLists.txt").write_text(CMAKE, encoding="utf-8", newline="\n")

    relative_paths = (
        "android-port-vortek-host/CMakeLists.txt",
        "android-port-vortek-host/ahb_fd_fail_closed.c",
        "android-port-vortek-host/host_bridge.c",
        "android-port-vortek-host/host_server.c",
        "android-port-vortek-host/shared_memory.c",
        "app/src/main/cpp/vortekrenderer/include/vk_context.h",
        "app/src/main/cpp/vortekrenderer/include/vortek.h",
        "app/src/main/cpp/vortekrenderer/src/request_handler.c",
        "app/src/main/cpp/vortekrenderer/src/vk_context.c",
        "app/src/main/cpp/vortekrenderer/src/xwindow_swapchain.c",
        "app/src/main/cpp/winlator/include/socket_utils.h",
        "app/src/main/cpp/winlator/include/winlator.h",
        "app/src/main/cpp/winlator/src/ring_buffer.c",
    )
    return {relative: digest(source / relative) for relative in relative_paths}


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--source-root", type=Path, default=Path("third_party/src"))
    parser.add_argument(
        "--stage",
        type=Path,
        default=Path("third_party/staged/wine-profile/vortek-host/arm64-v8a"),
    )
    parser.add_argument("--ndk", type=Path, required=True)
    parser.add_argument("--cmake", type=Path, required=True)
    parser.add_argument("--ninja", type=Path, required=True)
    parser.add_argument("--build-root", type=Path, default=Path("third_party/build"))
    args = parser.parse_args()

    validate_ndk(args.ndk)
    errors, _ = audit_profile(args.source_root)
    if errors:
        raise RuntimeError("Vortek source boundary audit failed: " + "; ".join(errors))
    if args.stage.exists():
        raise RuntimeError(f"stage already exists; refusing to overwrite: {args.stage}")

    args.build_root.mkdir(parents=True, exist_ok=True)
    args.stage.parent.mkdir(parents=True, exist_ok=True)
    work = Path(tempfile.mkdtemp(prefix="vortek-host-", dir=args.build_root))
    partial = Path(tempfile.mkdtemp(prefix=args.stage.name + ".partial-", dir=args.stage.parent))
    try:
        source = work / "source"
        source.mkdir()
        app = args.source_root / "winlator-app-reference"
        headers = args.source_root / "Vulkan-Headers-1.3.302"
        archive_sha256 = safe_export(app, WINLATOR_APP_REVISION, source)

        include = source / "app/src/main/cpp/vortekrenderer/include"
        shutil.rmtree(include / "vulkan")
        shutil.rmtree(include / "vk_video")
        shutil.copytree(headers / "include/vulkan", include / "vulkan")
        shutil.copytree(headers / "include/vk_video", include / "vk_video")
        patched_files = patch_host_source(source)

        build = work / "build"
        run(
            args.cmake,
            "-S", source / "android-port-vortek-host",
            "-B", build,
            "-G", "Ninja",
            f"-DCMAKE_MAKE_PROGRAM={args.ninja}",
            f"-DCMAKE_TOOLCHAIN_FILE={args.ndk / 'build/cmake/android.toolchain.cmake'}",
            f"-DANDROID_ABI={EXPECTED_ABI}",
            f"-DANDROID_PLATFORM=android-{EXPECTED_API}",
            "-DANDROID_STL=c++_static",
            "-DCMAKE_BUILD_TYPE=Release",
        )
        run(args.cmake, "--build", build, "--target", "wine_vortek_host", "--parallel", "8")
        built = build / "libwine_vortek_host.so"
        if not built.is_file():
            raise RuntimeError("Vortek host build did not produce libwine_vortek_host.so")

        lib_dir = partial / "lib"
        license_dir = partial / "licenses"
        lib_dir.mkdir(parents=True)
        license_dir.mkdir(parents=True)
        artifact = lib_dir / "libwine_vortek_host.so"
        shutil.copy2(built, artifact)
        run(tool(args.ndk, "llvm-strip"), "--strip-unneeded", artifact)
        shutil.copy2(app / "LICENSE", license_dir / "Winlator-LICENSE")
        shutil.copy2(headers / "LICENSE.md", license_dir / "Vulkan-Headers-LICENSE.md")

        modifications = (
            "Exact Winlator app source export with Android Port build-only adaptation:\n"
            "- compile the ARM64 Vortek renderer against exact Vulkan-Headers 1.3.302;\n"
            "- load the Android system Vulkan loader dynamically, without adrenotools;\n"
            "- export a same-UID, single-client diagnostic context server;\n"
            "- keep the context protocol out of the normal Wine launch route;\n"
            "- use Android Port app-private cache and bounded SCM_RIGHTS helpers;\n"
            "- harden ring, nested-command and extra-data ownership boundaries;\n"
            "- avoid the private AHardwareBuffer native-handle fd shortcut;\n"
            "- strip and link no-undefined with 16 KiB ELF alignment.\n"
        )
        (partial / "MODIFICATIONS.md").write_text(modifications, encoding="utf-8", newline="\n")
        manifest = {
            "abi": EXPECTED_ABI,
            "androidApi": EXPECTED_API,
            "artifact": "lib/libwine_vortek_host.so",
            "artifactSha256": digest(artifact),
            "component": "Vortek Android host",
            "contextEntryPointsExposed": True,
            "diagnosticServerOnly": True,
            "ndkRevision": EXPECTED_NDK,
            "patchedFiles": patched_files,
            "sourceArchiveSha256": archive_sha256,
            "sourceRevision": WINLATOR_APP_REVISION,
            "stripped": True,
            "systemVulkanOnly": True,
            "vulkanHeaderVersion": VULKAN_HEADER_VERSION,
            "vulkanHeadersRevision": VULKAN_HEADERS_REVISION,
        }
        (partial / "build-manifest.json").write_text(
            json.dumps(manifest, indent=2, sort_keys=True) + "\n",
            encoding="utf-8",
            newline="\n",
        )
        partial.replace(args.stage)
        print(f"Built Vortek Android host: {args.stage}")
        print(f"artifact_sha256={manifest['artifactSha256']}")
        return 0
    finally:
        if work.exists():
            shutil.rmtree(work)
        if partial.exists():
            shutil.rmtree(partial)


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except subprocess.CalledProcessError as error:
        if error.output:
            print(error.output)
        raise SystemExit(error.returncode)
