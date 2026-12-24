#include <string>

// 把下面这段作为独立源码模块编译、注入并打开悬浮窗总开关即可运行。
// input 是运行器送入的原始字符串；output 会显示在模块行和 GGToolOverlay 日志里。
int gg_user_entry(const std::string &input, std::string &output) {
    output = "hello from cpp module; input=" + input;
    return 0;
}
