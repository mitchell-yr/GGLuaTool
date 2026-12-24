#include "ggui.h"
#include "ggmemory.h"
#include "ggtool.h"

struct gg {};
struct Module {};
struct Result {};

namespace demo {
ggtool::script::Result run(ggtool::script::Context& ctx) {
    if (!ctx.on("apply", "commit")) return ggtool::script::ok("idle");
    const auto speed = ctx.requireInt("speed", 0, 100);
    if (!speed) return speed.error();
    return ggtool::script::ok(std::to_string(speed.value()));
}
}
GG_MODULE(demo::run)
