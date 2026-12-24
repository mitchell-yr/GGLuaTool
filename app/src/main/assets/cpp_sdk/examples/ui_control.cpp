// 例：在 C++ 中读取项目悬浮窗的控件快照和事件。
//
// 先给项目添加一个「模块列表」页，再在另一页放入开关、复选框、输入框、
// 滑杆、单选项和按钮，并把它们的接收模块指向本模块。事件名默认是
// change（值控件）和 click（按钮）。把下面一行 output 换成真实内存操作即可。
#include <string>

#include "ggtool.h"

namespace gg = ggtool::script;

int gg_user_entry(const std::string &input, std::string &output) {
    gg::Input ui(input);
    if (!ui.valid()) {
        output = "ggui: invalid input";
        return 1;
    }
    if (ui.legacy()) {
        output = "ggui: legacy overlay-on (no interactive controls)";
        return 0;
    }

    const bool arm = ui.boolean("arm", false);
    const bool verbose = ui.boolean("verbose", false);
    const long long speed = ui.integer("speed", 50);
    const std::string title = ui.text("title", "(empty)");
    const std::string mode = ui.text("mode", "fast");

    if (!ui.event().empty()) {
        // 按钮、开关/复选/单选、滑杆松手和输入完成后都会进入这里。
        output = "ui event=" + ui.event() + " id=" + ui.id() + " value=" + ui.value();
        if (ui.triggered("apply")) output += " APPLY";
        if (ui.changed("speed")) output += " SPEED";
    } else {
        output = "ui tick";
    }
    output += " seq=" + std::to_string(ui.sequence())
            + " arm=" + (arm ? "true" : "false")
            + " verbose=" + (verbose ? "true" : "false")
            + " speed=" + std::to_string(speed)
            + " mode=" + mode + " title=" + title;
    return 0;
}
