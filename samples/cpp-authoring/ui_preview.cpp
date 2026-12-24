#include "ggtool.h"
namespace gg = ggtool::script;

// Use the ID and event name configured in the overlay editor.
gg::Result run(gg::Context& ctx) {
    if (ctx.legacy()) return gg::ok("ready");
    if (!ctx.on("apply", "click")) return gg::ok("idle");
    if (!ctx.boolean("arm", false)) return gg::fail(gg::Code::Refused, "arm is OFF");
    GG_TRY(speed, ctx.requireInt("speed", 0, 100));
    return gg::ok("speed=" + std::to_string(speed));
}

GG_MODULE(run)
