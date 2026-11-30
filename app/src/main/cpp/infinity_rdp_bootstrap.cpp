#include <cstdint>

namespace {
constexpr std::int32_t kEngineDisabled = 0;
}

// Diagnostic marker only. No JNI session methods or transport are exposed.
extern "C" __attribute__((visibility("default")))
std::int32_t infinity_rdp_engine_bootstrap_status() noexcept {
    return kEngineDisabled;
}
