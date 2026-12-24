#include <cstdint>
#include <string>

#include "ggmemory.h"

// 示例 A：通过目标库导出的数据符号定位，直接把靶场 target[0]
// 改成 VMP 靶场约定值 0x00C0FFEE。悬浮窗里保持“单次”即可。
int gg_user_entry(const std::string &input, std::string &output) {
    (void)input;
    using namespace ggtool::memory;
    const std::uintptr_t target = resolveExport("libvmpfixture.so", "ggs_vmp_target");
    if (target == 0) {
        output = "A: locate failed: " + lastError();
        return 1;
    }
    constexpr std::uint32_t kAfter = 0x00C0FFEEu;
    if (!writeU32(target, kAfter)) {
        output = "A: write failed at " + hexString(target) + ": " + lastError();
        return 2;
    }
    std::uint32_t check = 0;
    if (!readU32(target, check) || check != kAfter) {
        output = "A: verify failed: expected 0x00C0FFEE in ggs_vmp_target[0]";
        return 3;
    }
    output = "A: real write ggs_vmp_target[0]=0x00C0FFEE @ " + hexString(target);
    return 0;
}
