// 教程第 4 节的完整示例：悬浮窗控件 -> 一次受保护的内存写入。
// 只针对 GGTool 自有 VMP 靶场 libvmpfixture.so 的导出数组 ggs_vmp_target[1]。
#include <cstdint>
#include <string>

#include "ggtool.h"

namespace gg = ggtool::script;

namespace tutorial_demo {
constexpr const char *kModuleName = "libvmpfixture.so";
constexpr const char *kExportName = "ggs_vmp_target";
constexpr std::uintptr_t kFieldOffset = sizeof(std::uint32_t);  // [1]
constexpr long long kMinValue = 0;
constexpr long long kMaxValue = 100;

// 定位、读取旧值、写入并读回。任何失败都保留 gg::Error 的阶段和消息。
gg::ResultValue<gg::Change<gg::u32>> applyValue(gg::u32 value) {
    GG_TRY(library, gg::Library::find(kModuleName));
    GG_TRY(table, library.symbol<gg::u32>(kExportName));
    GG_TRY(target, table.offset(kFieldOffset));
    return target.writeVerified(value);
}
}  // namespace tutorial_demo

int gg_user_entry(const std::string &input, std::string &output) {
    gg::Input ui(input);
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
        auto applied = tutorial_demo::applyValue(static_cast<gg::u32>(speed));
        if (!applied) {
            output = "ui-demo: FAIL " + applied.error().message;
            return 4;
        }
        const auto change = applied.value();
        output = "ui-demo: applied T1 " + std::to_string(change.before) + " => "
                + std::to_string(change.after) + " @ " + std::to_string(change.address)
                + " note=" + note;
        return 0;
    }

    // 纯 tick、toggle/slider/input 的 change 事件都会走这里。
    output = "ui-demo: idle arm=" + std::string(arm ? "1" : "0")
            + " speed=" + std::to_string(speed) + " note=" + note;
    return 0;
}
