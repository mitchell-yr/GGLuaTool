#include <cstdint>
#include <string>
#include <vector>

#include "ggmemory.h"

// 示例 B：先在 libvmpfixture.so 的可写数据中扫描初始值 555，唯一命中后
// 把 target[1] 改为 777777。后续周期调用会持续重写，模拟“冻结”该值；
// 555 已不存在时改用导出符号 + 索引 1 的地址。
int gg_user_entry(const std::string &input, std::string &output) {
    (void)input;
    using namespace ggtool::memory;
    Module module;
    if (!findModule("libvmpfixture.so", module)) {
        output = "B: findModule failed: " + lastError();
        return 1;
    }

    constexpr std::uint32_t kInitial = 555u;
    constexpr std::uint32_t kFrozen = 777777u;
    std::uintptr_t target = 0;
    std::vector<std::uintptr_t> hits;
    bool viaScan = false;
    if (scanValue32(module, kInitial, hits, 8) && hits.size() == 1) {
        target = hits.front();
        viaScan = true;
    } else {
        const std::uintptr_t table = resolveExport("libvmpfixture.so", "ggs_vmp_target");
        if (table == 0) {
            output = "B: locate failed: " + lastError();
            return 2;
        }
        target = table + sizeof(std::uint32_t);
    }
    if (!writeU32(target, kFrozen)) {
        output = "B: write failed at " + hexString(target) + ": " + lastError();
        return 3;
    }
    std::uint32_t check = 0;
    if (!readU32(target, check) || check != kFrozen) {
        output = "B: verify failed: expected 777777 in ggs_vmp_target[1]";
        return 4;
    }
    output = std::string("B: real freeze ggs_vmp_target[1]=777777 @ ")
            + hexString(target) + (viaScan ? " (scan)" : " (symbol+4)");
    return 0;
}
