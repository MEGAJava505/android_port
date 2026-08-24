#pragma once

#include <cstdint>

namespace android_port::mkxp {

constexpr std::int32_t kEngineAdapterApiVersion = 1;
constexpr std::int32_t kMaxLaunchArguments = 128;

enum class EngineStatus : std::int32_t {
    kReady = 0,
    kEngineSourcesUnavailable = 10,
    kInvalidGameRoot = 11,
    kUnsupportedRgssGeneration = 12,
    kInvalidEncoding = 13,
    kInvalidArgumentCount = 14,
    kInvalidArgument = 15,
    kEngineFailed = 16,
};

struct LaunchRequest {
    const char* game_root;
    std::int32_t rgss_generation;
    const char* encoding;
    const char* const* arguments;
    std::int32_t argument_count;
};

// This boundary is implemented independently of any particular MKXP fork. The
// downstream engine integration must satisfy it and must not report ready until
// the complete source-built engine and its runtime dependencies are linked.
class EngineAdapter final {
public:
    static constexpr std::int32_t ApiVersion() noexcept {
        return kEngineAdapterApiVersion;
    }

    static bool IsEngineLinked() noexcept;
    static EngineStatus Validate(const LaunchRequest& request) noexcept;
    static EngineStatus Run(const LaunchRequest& request) noexcept;
};

}  // namespace android_port::mkxp
