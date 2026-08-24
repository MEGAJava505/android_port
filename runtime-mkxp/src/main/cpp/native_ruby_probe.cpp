#include <ruby.h>

namespace android_port::mkxp {
namespace {

void (*volatile kRubyInitSymbol)() = &ruby_init;
void* (*volatile kRubyOptionsSymbol)(int, char**) = &ruby_options;
int (*volatile kRubyCleanupSymbol)(int) = &ruby_cleanup;

}  // namespace

int RubyEmbeddingLinkAnchor() noexcept {
    // Keep the verified embedding entry points reachable without initializing
    // Ruby during a launcher capability probe. The real mkxp-z adapter will own
    // initialization, script loading, and cleanup once its RGSS loop is linked.
    return kRubyInitSymbol != nullptr &&
                   kRubyOptionsSymbol != nullptr &&
                   kRubyCleanupSymbol != nullptr
               ? 1
               : 0;
}

}  // namespace android_port::mkxp
