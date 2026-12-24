#include <cstddef>
#include <cstdint>
#include <string>
#include <vector>

#include "ggmemory.h"

// ===== 模板 1：普通搜索 → 改善搜索 → 修改 =====
// 先把目标当前值作为普通 u32 精确搜索；再对每个候选地址做“改善搜索”：
// 要求它后面连续两个 u32 等于指定相邻值，从而排除同值/偶然命中。
// 只有改善后唯一命中才写入 kNewValue，并读回校验。
//
// 默认参数针对本机自有 VMP 靶场，载入即可编译验证：
//   ggs_vmp_target = {1121, 555, 79, 888, 2468, 1357}
// 靶场里 1121 在可写段只命中 T0，所以本机输出 plain=1 improved=1；改善阶段仍会
// 验证相邻值。真实目标有多个同值/偶然命中时，改善搜索才会把它们收缩到唯一，
// 结果不是 1 个时模板不会写入任何地址。
// 用到其他应用/库时，只改下面“参数区”，并确认最后写入的是正确地址。
namespace gg_template_search {
using namespace ggtool::memory;

constexpr const char *kModuleName = "libvmpfixture.so";
constexpr std::uint32_t kInitialValue = 1121u;  // 普通搜索：目标当前值
constexpr std::uint32_t kNeighbor1 = 555u;      // 改善搜索：目标后第 1 个 u32
constexpr std::uint32_t kNeighbor2 = 79u;       // 改善搜索：目标后第 2 个 u32
constexpr std::uint32_t kNewValue = 0x00C0FFEEu; // 最终写入值
constexpr std::size_t kCandidateLimit = 256;    // 普通搜索最多保留的候选数

bool improveSearch(const std::vector<std::uintptr_t> &plain,
                   std::vector<std::uintptr_t> &improved) {
    using namespace ggtool::memory;
    improved.clear();
    for (std::uintptr_t address : plain) {
        std::uint32_t next1 = 0;
        std::uint32_t next2 = 0;
        if (readU32(address + sizeof(std::uint32_t), next1)
                && readU32(address + sizeof(std::uint32_t) * 2, next2)
                && next1 == kNeighbor1 && next2 == kNeighbor2) {
            improved.push_back(address);
        }
    }
    return !improved.empty();
}
}  // namespace gg_template_search

int gg_user_entry(const std::string &input, std::string &output) {
    (void)input;
    using namespace ggtool::memory;
    using namespace gg_template_search;

    Module module;
    if (!findModule(kModuleName, module)) {
        output = "template-search: findModule failed: " + lastError();
        return 1;
    }

    // ① 普通搜索：按值找一个 u32，可能得到多个候选。
    std::vector<std::uintptr_t> plain;
    if (!scanValue32(module, kInitialValue, plain, kCandidateLimit)) {
        output = "template-search: plain search found no value: " + lastError();
        return 2;
    }

    // ② 改善搜索：在初筛结果上检查相邻布局，把偶然命中/同值干扰滤掉。
    std::vector<std::uintptr_t> improved;
    improveSearch(plain, improved);
    output = "template-search: plain=" + std::to_string(plain.size())
            + " improved=" + std::to_string(improved.size());
    if (improved.size() != 1) {
        output += improved.empty()
                ? " (no adjacent pattern; adjust kNeighbor1/kNeighbor2)"
                : " (not unique; add another filter before writing)";
        return 3;
    }

    // ③ 修改：只写改善后唯一的地址，并读回校验。
    const std::uintptr_t target = improved.front();
    std::uint32_t before = 0;
    if (!readU32(target, before) || before != kInitialValue) {
        output += " read-before failed: " + lastError();
        return 4;
    }
    if (!writeU32(target, kNewValue)) {
        output += " write failed: " + lastError();
        return 5;
    }
    std::uint32_t after = 0;
    if (!readU32(target, after) || after != kNewValue) {
        output += " verify failed after write";
        return 6;
    }
    output += " -> " + hexString(target) + " " + std::to_string(before)
            + " => " + std::to_string(after) + " (verified)";
    return 0;
}
