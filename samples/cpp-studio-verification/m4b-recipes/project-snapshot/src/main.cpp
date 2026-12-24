#include <string>

// 每次执行时 input 来自悬浮窗/运行器。
int gg_user_entry(const std::string &input, std::string &output) {
    output = "module-ready:" + input;
    return 0;
}
