#include <cstdint>
#include <string>

#include "ggsearch.h"

namespace gg = ggtool::script;

// ===== 模板 1：按当前值查找唯一整数并修改 =====
// 只查 libvmpfixture.so 的可写映射，要求完整扫描且恰好一个 U32 命中。
// 默认参数只针对自有 VMP 靶场：ggs_vmp_target[0] 初值为 1121。
namespace gg_template_search {
constexpr const char *kModuleName = "libvmpfixture.so";
constexpr std::uint32_t kInitialValue = 1121u;
constexpr std::uint32_t kNewValue = 0x00C0FFEEu;
}  // namespace gg_template_search

gg::Result run(gg::Context&) {
    GG_TRY(library, gg::Library::find(gg_template_search::kModuleName));
    GG_TRY(change, gg::memory::replaceUnique<std::uint32_t>(
            library, gg_template_search::kInitialValue, gg_template_search::kNewValue));
    return gg::ok("template-search: updated " + std::to_string(change.before)
            + " -> " + std::to_string(change.after) + " (verified)");
}

GG_MODULE(run)
