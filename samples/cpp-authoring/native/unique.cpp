#include "ggtool.h"
namespace gg = ggtool::script;

// Search, refine by two adjacent values, then patch only a unique candidate.
gg::Result run(gg::Context& ctx) {
    (void)ctx;
    GG_TRY(library, gg::Library::find("libvmpfixture.so"));
    GG_TRY(target, gg::findUniqueU32(library, 1121u, {555u, 79u}, 256));
    GG_TRY(change, target.patch(1121u, 0x00C0FFEEu));
    return gg::ok("verified " + std::to_string(change.after));
}

GG_MODULE(run)
