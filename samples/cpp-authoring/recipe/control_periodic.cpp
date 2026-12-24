#include "ggtool.h"

namespace gg = ggtool::script;

namespace recipe {
constexpr const char* kArm = "arm";
constexpr const char* kIdle = "等待周期调用";
constexpr const char* kRefused = "请先打开安全开关";
constexpr const char* kDone = "周期调用已接收";
} // namespace recipe

gg::Result run(gg::Context& ctx) {
    if (!ctx.isTick()) return gg::ok(recipe::kIdle);
    if (!ctx.boolean(recipe::kArm, false)) return gg::fail(gg::Code::Refused, recipe::kRefused);
    // 在这里处理已通过验证的控件事件或定时调用。
    return gg::ok(recipe::kDone);
}

GG_MODULE(run)
