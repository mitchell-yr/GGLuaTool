#include "ggtool.h"
namespace gg = ggtool::script;

// Configure apply/click, arm=false and speed=0..100 in the overlay editor.
gg::Result run(gg::Context& ctx) {
    if (ctx.legacy()) return gg::ok("ready");
    if (!ctx.on("apply", "click")) return gg::ok("idle");
    if (!ctx.boolean("arm", false)) return gg::fail(gg::Code::Refused, "arm is OFF");
    GG_TRY(speed, ctx.requireInt("speed", 0, 100));
    GG_TRY(library, gg::Library::find("libvmpfixture.so"));
    GG_TRY(table, library.symbol<gg::u32>("ggs_vmp_target"));
    GG_TRY(target, table.offset(sizeof(gg::u32)));
    GG_TRY(change, target.writeVerified(static_cast<gg::u32>(speed)));
    return gg::ok("applied " + std::to_string(change.after));
}

GG_MODULE(run)
