#include "mkxp_engine_adapter.h"

#include <cassert>

using android_port::mkxp::EngineAdapter;
using android_port::mkxp::EngineStatus;
using android_port::mkxp::LaunchRequest;
using android_port::mkxp::kMaxLaunchArguments;

int main() {
    const char* arguments[] = {"--test", "value"};
    assert(EngineAdapter::ApiVersion() == 1);
    assert(!EngineAdapter::IsEngineLinked());

    assert(EngineAdapter::Validate({"/game", 1, "UTF-8", nullptr, 0}) == EngineStatus::kReady);
    assert(EngineAdapter::Validate({"/game", 2, "UTF-8", arguments, 2}) == EngineStatus::kReady);
    assert(EngineAdapter::Validate({"/game", 3, "UTF-8", nullptr, 0}) == EngineStatus::kReady);
    assert(EngineAdapter::Validate({"", 3, "UTF-8", nullptr, 0}) == EngineStatus::kInvalidGameRoot);
    assert(EngineAdapter::Validate({"/game", 4, "UTF-8", nullptr, 0}) == EngineStatus::kUnsupportedRgssGeneration);
    assert(EngineAdapter::Validate({"/game", 3, "", nullptr, 0}) == EngineStatus::kInvalidEncoding);
    assert(EngineAdapter::Validate({"/game", 3, "UTF-16", nullptr, 0}) == EngineStatus::kInvalidEncoding);
    assert(EngineAdapter::Validate({"/game", 3, "UTF-8", nullptr, -1}) == EngineStatus::kInvalidArgumentCount);
    assert(EngineAdapter::Validate({"/game", 3, "UTF-8", nullptr, kMaxLaunchArguments + 1}) ==
           EngineStatus::kInvalidArgumentCount);
    assert(EngineAdapter::Validate({"/game", 3, "UTF-8", nullptr, 1}) == EngineStatus::kInvalidArgument);
    const char* invalid_arguments[] = {""};
    assert(EngineAdapter::Validate({"/game", 3, "UTF-8", invalid_arguments, 1}) ==
           EngineStatus::kInvalidArgument);
    assert(EngineAdapter::Run({"/game", 3, "UTF-8", nullptr, 0}) == EngineStatus::kEngineSourcesUnavailable);
    return 0;
}
