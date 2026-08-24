#include "sdl_runtime_entry.h"

#include "mkxp_engine_adapter.h"

#include <atomic>
#include <cerrno>
#include <cstdlib>
#include <vector>

namespace android_port::mkxp {
namespace {

std::atomic<std::int32_t> g_last_exit_code{kSdlEngineNotRun};

bool ParseGeneration(const char* value, std::int32_t* generation) noexcept {
    if (value == nullptr || generation == nullptr) {
        return false;
    }
    errno = 0;
    char* end = nullptr;
    const long parsed = std::strtol(value, &end, 10);
    if (errno != 0 || end == value || *end != '\0' || parsed < 1 || parsed > 3) {
        return false;
    }
    *generation = static_cast<std::int32_t>(parsed);
    return true;
}

}  // namespace

std::int32_t RunSdlEngineMain(int argc, char* argv[]) noexcept {
    EngineStatus status = EngineStatus::kInvalidArgumentCount;
    std::int32_t generation = 0;
    if (argc >= 4 && argv != nullptr && ParseGeneration(argv[2], &generation)) {
        std::vector<const char*> arguments;
        arguments.reserve(static_cast<std::size_t>(argc - 4));
        for (int index = 4; index < argc; ++index) {
            arguments.push_back(argv[index]);
        }
        const LaunchRequest request{
            argv[1],
            generation,
            argv[3],
            arguments.empty() ? nullptr : arguments.data(),
            static_cast<std::int32_t>(arguments.size()),
        };
        status = EngineAdapter::Run(request);
    }
    const auto result = static_cast<std::int32_t>(status);
    g_last_exit_code.store(result);
    return result;
}

std::int32_t ConsumeSdlEngineExitCode() noexcept {
    return g_last_exit_code.exchange(kSdlEngineNotRun);
}

}  // namespace android_port::mkxp

extern "C" __attribute__((visibility("default"))) int AndroidPortMkxpMain(
    int argc,
    char* argv[]) {
    return android_port::mkxp::RunSdlEngineMain(argc, argv);
}
