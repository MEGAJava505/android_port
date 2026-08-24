#include <jni.h>

#include "mkxp_engine_adapter.h"
#include "sdl_runtime_entry.h"

#include <string>
#include <vector>

#ifndef MKXP_RUNTIME_VERSION
#define MKXP_RUNTIME_VERSION "unknown"
#endif

namespace {
constexpr jint kBootstrapProtocol = 1;
constexpr jint kEngineApiVersion = android_port::mkxp::EngineAdapter::ApiVersion();

jstring NewString(JNIEnv* env, const char* value) {
    return env->NewStringUTF(value);
}
}  // namespace

extern "C" JNIEXPORT jint JNICALL
Java_io_github_megajava505_androidport_runtimemkxp_MkxpNativeBridge_nativeBootstrapProtocol(
    JNIEnv*, jclass) {
    return kBootstrapProtocol;
}

extern "C" JNIEXPORT jstring JNICALL
Java_io_github_megajava505_androidport_runtimemkxp_MkxpNativeBridge_nativeRuntimeVersion(
    JNIEnv* env, jclass) {
    return NewString(env, MKXP_RUNTIME_VERSION);
}

extern "C" JNIEXPORT jstring JNICALL
Java_io_github_megajava505_androidport_runtimemkxp_MkxpNativeBridge_nativeAbi(
    JNIEnv* env, jclass) {
#if defined(__aarch64__)
    return NewString(env, "arm64-v8a");
#elif defined(__x86_64__)
    return NewString(env, "x86_64");
#else
    return NewString(env, "unsupported");
#endif
}

extern "C" JNIEXPORT jboolean JNICALL
Java_io_github_megajava505_androidport_runtimemkxp_MkxpNativeBridge_nativeEngineLinked(
    JNIEnv*, jclass) {
    return android_port::mkxp::EngineAdapter::IsEngineLinked() ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jint JNICALL
Java_io_github_megajava505_androidport_runtimemkxp_MkxpNativeBridge_nativeEngineApiVersion(
    JNIEnv*, jclass) {
    return kEngineApiVersion;
}

extern "C" JNIEXPORT jint JNICALL
Java_io_github_megajava505_androidport_runtimemkxp_MkxpNativeBridge_nativeRun(
    JNIEnv* env,
    jclass,
    jstring game_root,
    jint generation,
    jstring encoding,
    jobjectArray arguments) {
    if (game_root == nullptr || encoding == nullptr || arguments == nullptr) {
        return static_cast<jint>(android_port::mkxp::EngineStatus::kInvalidGameRoot);
    }
    const char* game_root_chars = env->GetStringUTFChars(game_root, nullptr);
    const char* encoding_chars = env->GetStringUTFChars(encoding, nullptr);
    if (game_root_chars == nullptr || encoding_chars == nullptr) {
        if (game_root_chars != nullptr) env->ReleaseStringUTFChars(game_root, game_root_chars);
        if (encoding_chars != nullptr) env->ReleaseStringUTFChars(encoding, encoding_chars);
        return static_cast<jint>(android_port::mkxp::EngineStatus::kInvalidGameRoot);
    }
    std::vector<std::string> argument_values;
    const jsize argument_count = env->GetArrayLength(arguments);
    argument_values.reserve(static_cast<std::size_t>(argument_count));
    for (jsize index = 0; index < argument_count; ++index) {
        auto argument = static_cast<jstring>(env->GetObjectArrayElement(arguments, index));
        if (argument == nullptr) {
            argument_values.emplace_back();
            continue;
        }
        const char* argument_chars = env->GetStringUTFChars(argument, nullptr);
        if (argument_chars == nullptr) {
            env->DeleteLocalRef(argument);
            argument_values.emplace_back();
            continue;
        }
        argument_values.emplace_back(argument_chars);
        env->ReleaseStringUTFChars(argument, argument_chars);
        env->DeleteLocalRef(argument);
    }
    std::vector<const char*> argument_pointers;
    argument_pointers.reserve(argument_values.size());
    for (const auto& argument : argument_values) {
        argument_pointers.push_back(argument.c_str());
    }
    const android_port::mkxp::LaunchRequest request{
        game_root_chars,
        generation,
        encoding_chars,
        argument_pointers.empty() ? nullptr : argument_pointers.data(),
        argument_count,
    };
    const auto result = android_port::mkxp::EngineAdapter::Run(request);
    env->ReleaseStringUTFChars(game_root, game_root_chars);
    env->ReleaseStringUTFChars(encoding, encoding_chars);
    return static_cast<jint>(result);
}

extern "C" JNIEXPORT jint JNICALL
Java_io_github_megajava505_androidport_runtimemkxp_MkxpNativeBridge_nativeConsumeSdlExitCode(
    JNIEnv*, jclass) {
    return android_port::mkxp::ConsumeSdlEngineExitCode();
}
