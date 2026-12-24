#include <cstdint>
#include <string>

#include "ggtool.h"

namespace gg = ggtool::script;

namespace recipe {
// ===== 可修改参数：固定值、单次执行 =====
constexpr const char* kLibraryName = "libvmpfixture.so";
constexpr std::uintptr_t kModuleOffset = 0x3B0CULL;
constexpr std::uintptr_t kFieldOffset = 0x0ULL;
constexpr gg::u32 kNewValue = 0x1234567Au;
constexpr gg::u32 kExpectedOldValue = 0x378u;
} // namespace recipe

gg::Result run(gg::Context& ctx) {
    (void)ctx; // 单次执行，不读取悬浮窗控件。
    GG_TRY(library, gg::Library::find(recipe::kLibraryName));
    GG_TRY(base, library.address<gg::u32>(recipe::kModuleOffset));
    GG_TRY(target, base.offset(recipe::kFieldOffset));
    GG_TRY(change, target.patch(recipe::kExpectedOldValue, recipe::kNewValue));
    return gg::ok("updated " + std::to_string(change.before)
                  + " -> " + std::to_string(change.after));
}

GG_MODULE(run)

// M4B_HAND_EDIT_KEEP_THIS
