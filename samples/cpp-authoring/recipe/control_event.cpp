#include "ggtool.h"

namespace gg = ggtool::script;

namespace recipe {
constexpr const char* kTrigger = "apply";
constexpr const char* kEvent = "customRun";
constexpr const char* kArm = "arm";
constexpr const char* kIdle = "等待触发";
constexpr const char* kRefused = "请先打开安全开关";
constexpr const char* kNumber = "speed";
constexpr int kMin = 10, kMax = 90;
constexpr const char* kError = "数值无效";
constexpr const char* kDone = "已接收";
} // namespace recipe

gg::Result run(gg::Context& ctx) {
    if (!ctx.on(recipe::kTrigger, recipe::kEvent)) return gg::ok(recipe::kIdle);
    if (!ctx.boolean(recipe::kArm, false)) return gg::fail(gg::Code::Refused, recipe::kRefused);
    auto input = ctx.requireInt(recipe::kNumber, recipe::kMin, recipe::kMax);
    if (!input) return gg::fail(input.error().code, std::string(recipe::kError) + " · " + input.error().message);
    const auto selected = input.value();
    // 在这里处理已通过验证的控件事件或定时调用。
    return gg::ok(std::string(recipe::kDone) + " · " + std::to_string(selected));
}

GG_MODULE(run)
