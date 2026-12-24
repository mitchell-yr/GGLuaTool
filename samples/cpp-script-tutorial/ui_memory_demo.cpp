// 教程第 4 节的完整示例：悬浮窗控件 -> 一次受保护的内存写入。
// 只针对 GGTool 自有 VMP 靶场 libvmpfixture.so 的导出数组 ggs_vmp_target[1]。
#include <cstdint>
#include <string>

#include "ggmemory.h"
#include "ggui.h"

namespace tutorial_demo {
using namespace ggtool::memory;

constexpr const char *kModuleName = "libvmpfixture.so";
constexpr const char *kExportName = "ggs_vmp_target";
constexpr std::uintptr_t kFieldOffset = sizeof(std::uint32_t);  // [1]
constexpr long long kMinValue = 0;
constexpr long long kMaxValue = 100;

// 定位、保存旧值、写入并读回。成功才返回 true；失败原因写进 error。
bool applyValue(std::uint32_t value, std::uintptr_t &target,
                std::uint32_t &before, std::uint32_t &after,
                std::string &error) {
    const std::uintptr_t table = resolveExport(kModuleName, kExportName);
    if (table == 0) {
        error = "locate: " + lastError();
        return false;
    }
    target = table + kFieldOffset;
    if (!readU32(target, before)) {
        error = "read-before: " + lastError();
        return false;
    }
    if (!writeU32(target, value)) {
        error = "write: " + lastError();
        return false;
    }
    if (!readU32(target, after)) {
        error = "read-back: " + lastError();
        return false;
    }
    if (after != value) {
        error = "read-back mismatch";
        return false;
    }
    return true;
}
}  // namespace tutorial_demo

int gg_user_entry(const std::string &input, std::string &output) {
    ggtool::ui::Input ui(input);
    if (!ui.valid()) {
        output = "ui-demo: invalid ui input";
        return 1;
    }
    if (ui.legacy()) {
        output = "ui-demo: no interactive controls; add them and reinject";
        return 1;
    }

    // 每次都从完整快照读取。参数不从事件 value 或旧静态变量里拼凑。
    const bool arm = ui.boolean("arm", false);
    const long long speed = ui.integer("speed", -1);
    const std::string note = ui.text("note", "");
    if (speed < tutorial_demo::kMinValue || speed > tutorial_demo::kMaxValue) {
        output = "ui-demo: speed out of range (expected 0..100)";
        return 2;
    }

    // 只响应 apply 按钮的一次点击；滑杆或输入框的 change 只更新快照。
    if (ui.triggered("click") && ui.changed("apply")) {
        if (!arm) {
            output = "ui-demo: refused, arm is OFF";
            return 3;
        }
        std::uintptr_t target = 0;
        std::uint32_t before = 0;
        std::uint32_t after = 0;
        std::string error;
        if (!tutorial_demo::applyValue(static_cast<std::uint32_t>(speed),
                                       target, before, after, error)) {
            output = "ui-demo: FAIL " + error;
            return 4;
        }
        output = "ui-demo: applied T1 " + std::to_string(before) + " => "
                + std::to_string(after) + " @ " + ggtool::memory::hexString(target)
                + " note=" + note;
        return 0;
    }

    // 纯 tick、toggle/slider/input 的 change 事件都会走这里。
    output = "ui-demo: idle arm=" + std::string(arm ? "1" : "0")
            + " speed=" + std::to_string(speed) + " note=" + note;
    return 0;
}
