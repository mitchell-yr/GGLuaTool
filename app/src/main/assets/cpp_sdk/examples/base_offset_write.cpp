#include <cstdint>
#include <string>

#include "ggtool.h"

namespace gg = ggtool::script;

// ===== 模板 2：按模块基址 + 固定偏移修改 =====
// 目标地址 = libvmpfixture.so 的加载基址 + 0x3B0C（ggs_vmp_target[3]）。
// 默认值只针对自有 VMP 靶场：该字段初值为 888。
namespace gg_template_base {
constexpr const char *kModuleName = "libvmpfixture.so";
constexpr std::uintptr_t kOffset = 0x3B0Cu;
constexpr gg::u32 kExpectedOldValue = 888u;
constexpr gg::u32 kNewValue = 0x12345678u;
}  // namespace gg_template_base

gg::Result run(gg::Context&) {
    GG_TRY(library, gg::Library::find(gg_template_base::kModuleName));
    GG_TRY(target, library.address<gg::u32>(gg_template_base::kOffset));
    GG_TRY(change, target.patch(gg_template_base::kExpectedOldValue,
                                gg_template_base::kNewValue));
    return gg::ok("template-base: updated " + std::to_string(change.before)
            + " -> " + std::to_string(change.after));
}

GG_MODULE(run)
