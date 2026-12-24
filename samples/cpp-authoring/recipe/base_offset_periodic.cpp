#include <cstdint>
#include <string>

#include "ggtool.h"

namespace gg = ggtool::script;

namespace recipe {
constexpr const char* kArm = "arm";
constexpr const char* kIdle = "等待触发";
constexpr const char* kRefused = "请先打开安全开关";
constexpr const char* kLibraryName = "libvmpfixture.so";
constexpr std::uintptr_t kModuleOffset = 0x3B0CULL;
constexpr std::uintptr_t kFieldOffset = 0x0ULL;
constexpr gg::u32 kNewValue = 0x12345678u;
constexpr gg::u32 kExpectedOldValue = 0x378u;
} // namespace recipe

gg::Result run(gg::Context& ctx) {
    if (!ctx.isTick()) return gg::ok(recipe::kIdle);
    if (!ctx.boolean(recipe::kArm, false)) return gg::fail(gg::Code::Refused, recipe::kRefused);
    GG_TRY(library, gg::Library::find(recipe::kLibraryName));
    GG_TRY(base, library.address<gg::u32>(recipe::kModuleOffset));
    GG_TRY(target, base.offset(recipe::kFieldOffset));
    GG_TRY(current, target.read());
    if (current == recipe::kNewValue) return gg::ok("already " + std::to_string(current));
    GG_TRY(change, target.patch(recipe::kExpectedOldValue, recipe::kNewValue));
    return gg::ok("updated " + std::to_string(change.before)
                  + " -> " + std::to_string(change.after));
}

GG_MODULE(run)
