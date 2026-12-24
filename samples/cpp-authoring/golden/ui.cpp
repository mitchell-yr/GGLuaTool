#include "fixture.h"
namespace gg = ggtool::script;

gg::Result evaluate(gg::Context& ctx, review::Library& library) {
    if (!ctx.on("apply", "click")) return gg::ok("idle");
    if (!ctx.boolean("arm", false)) return gg::fail(gg::Code::Refused, "arm is OFF");
    GG_TRY(speed, ctx.requireInt("speed", 0, 100));
    GG_TRY(target, library.address<gg::u32>(4));
    GG_TRY(change, target.writeVerified(static_cast<gg::u32>(speed)));
    return gg::ok("applied " + std::to_string(change.after));
}

gg::Result run(gg::Context& ctx) {
    review::Library library;
    return evaluate(ctx, library);
}

GG_MODULE(run)
