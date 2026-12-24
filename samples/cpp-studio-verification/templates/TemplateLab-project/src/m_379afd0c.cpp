#include <cstdint>
#include <string>

#include "ggmemory.h"

// ===== 模板 2：按模块基址 + 固定偏移修改 =====
// findModule() 返回 libxxx.so 的加载基址 module.base。目标地址 =
// module.base + 偏移；偏移通常取 ELF 导出数据的 st_value（或由静态分析得到）。
// 本方法不依赖运行中变化的值：只要模块已加载，地址就稳定可计算。
//
// 默认参数针对本机自有 VMP 靶场：
//   libvmpfixture.so 的 ggs_vmp_target 偏移 = 0x3B00（6 个 u32 连续排列）
//   ggs_vmp_target[3] = 0x3B00 + 3 * 4 = 0x3B0C，初始值 888
// 换目标时改“参数区”：库名、该字段相对模块基址的偏移、写入值。
namespace gg_template_base {
using namespace ggtool::memory;

constexpr const char *kModuleName = "libvmpfixture.so";
constexpr std::uintptr_t kOffset = 0x3B0Cu;   // ggs_vmp_target[3] 的 ELF st_value
constexpr std::uint32_t kNewValue = 0x12345678u;
}  // namespace gg_template_base

int gg_user_entry(const std::string &input, std::string &output) {
    (void)input;
    using namespace ggtool::memory;
    using namespace gg_template_base;

    Module module;
    if (!findModule(kModuleName, module) || !module.valid()) {
        output = "template-base: findModule failed: " + lastError();
        return 1;
    }
    const std::uintptr_t target = module.base + kOffset;
    std::uint32_t before = 0;
    if (!readU32(target, before)) {
        output = "template-base: invalid base/offset target " + hexString(target)
                + ": " + lastError();
        return 2;
    }
    if (!writeU32(target, kNewValue)) {
        output = "template-base: write failed at " + hexString(target) + ": " + lastError();
        return 3;
    }
    std::uint32_t after = 0;
    if (!readU32(target, after) || after != kNewValue) {
        output = "template-base: verify failed at " + hexString(target);
        return 4;
    }
    output = "template-base: base=" + hexString(module.base)
            + " + offset=" + hexString(kOffset) + " -> " + hexString(target)
            + " " + std::to_string(before) + " => " + std::to_string(after)
            + " (verified)";
    return 0;
}
