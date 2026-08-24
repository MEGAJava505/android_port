#include "mkxp_engine_adapter.h"

#include <cstdlib>
#include <cstring>
#include <string>
#include <vector>

#ifdef ANDROID_PORT_MKXP_ENGINE_LINKED
extern "C" int SDL_main(int argc, char* argv[]);
#endif

namespace android_port::mkxp {
#if defined(__ANDROID__)
int NativeDependencyLinkAnchor() noexcept;
#endif
namespace {
constexpr std::size_t kMaxEncodingLength = 64;
constexpr std::size_t kMaxArgumentLength = 4096;

bool IsBoundedNonEmpty(const char* value, std::size_t maximum) noexcept {
    if (value == nullptr || value[0] == '\0') {
        return false;
    }
    std::size_t length = 0;
    while (length <= maximum && value[length] != '\0') {
        ++length;
    }
    return length <= maximum;
}

bool IsSupportedEncoding(const char* encoding) noexcept {
    return std::strcmp(encoding, "UTF-8") == 0 ||
           std::strcmp(encoding, "WINDOWS-1252") == 0 ||
           std::strcmp(encoding, "SHIFT_JIS") == 0;
}
}  // namespace

bool EngineAdapter::IsEngineLinked() noexcept {
    // Keep the verified dependency slice reachable from the final shared object
    // without changing the engine capability contract.
#if defined(__ANDROID__)
    (void)NativeDependencyLinkAnchor();
#endif
#ifdef ANDROID_PORT_MKXP_ENGINE_LINKED
    return true;
#else
    return false;
#endif
}

EngineStatus EngineAdapter::Validate(const LaunchRequest& request) noexcept {
    if (!IsBoundedNonEmpty(request.game_root, 4096)) {
        return EngineStatus::kInvalidGameRoot;
    }
    if (request.rgss_generation < 1 || request.rgss_generation > 3) {
        return EngineStatus::kUnsupportedRgssGeneration;
    }
    if (!IsBoundedNonEmpty(request.encoding, kMaxEncodingLength) || !IsSupportedEncoding(request.encoding)) {
        return EngineStatus::kInvalidEncoding;
    }
    if (request.argument_count < 0 || request.argument_count > kMaxLaunchArguments) {
        return EngineStatus::kInvalidArgumentCount;
    }
    if (request.argument_count > 0 && request.arguments == nullptr) {
        return EngineStatus::kInvalidArgument;
    }
    for (std::int32_t index = 0; index < request.argument_count; ++index) {
        if (!IsBoundedNonEmpty(request.arguments[index], kMaxArgumentLength)) {
            return EngineStatus::kInvalidArgument;
        }
    }
    return EngineStatus::kReady;
}

EngineStatus EngineAdapter::Run(const LaunchRequest& request) noexcept {
    const EngineStatus validation = Validate(request);
    if (validation != EngineStatus::kReady) {
        return validation;
    }
    if (!IsEngineLinked()) {
        return EngineStatus::kEngineSourcesUnavailable;
    }

#ifdef ANDROID_PORT_MKXP_ENGINE_LINKED
    const auto clear_android_port_environment = []() noexcept {
        unsetenv("ANDROID_PORT_RGSS_ENCODING");
        unsetenv("ANDROID_PORT_MKXP_CONFIG");
        unsetenv("SRCDIR");
    };
    if (setenv("SRCDIR", request.game_root, 1) != 0) {
        return EngineStatus::kInvalidGameRoot;
    }
    const std::string config_path = std::string(request.game_root) + "/.android-port-mkxp.json";
    if (setenv("ANDROID_PORT_MKXP_CONFIG", config_path.c_str(), 1) != 0) {
        clear_android_port_environment();
        return EngineStatus::kInvalidGameRoot;
    }
    if (setenv("ANDROID_PORT_RGSS_ENCODING", request.encoding, 1) != 0) {
        clear_android_port_environment();
        return EngineStatus::kInvalidGameRoot;
    }
    try {
        char program_name[] = "mkxp-z";
        std::vector<char*> arguments;
        arguments.reserve(static_cast<std::size_t>(request.argument_count) + 2);
        arguments.push_back(program_name);
        for (std::int32_t index = 0; index < request.argument_count; ++index) {
            arguments.push_back(const_cast<char*>(request.arguments[index]));
        }
        arguments.push_back(nullptr);
        const int exit_code = SDL_main(static_cast<int>(arguments.size() - 1), arguments.data());
        clear_android_port_environment();
        return exit_code == 0 ? EngineStatus::kReady : EngineStatus::kEngineFailed;
    } catch (...) {
        clear_android_port_environment();
        return EngineStatus::kEngineFailed;
    }
#else
    return EngineStatus::kEngineSourcesUnavailable;
#endif
}

}  // namespace android_port::mkxp
