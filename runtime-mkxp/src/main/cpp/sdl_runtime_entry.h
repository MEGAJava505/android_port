#pragma once

#include <cstdint>

namespace android_port::mkxp {

constexpr std::int32_t kSdlEngineNotRun = -2147483647;

std::int32_t ConsumeSdlEngineExitCode() noexcept;

}  // namespace android_port::mkxp
