#include "ggsearch.h"
namespace gg = ggtool::script;

// Search, refine by two adjacent values, then patch only a unique candidate.
gg::Result run(gg::Context& ctx) {
    (void)ctx;
    GG_TRY(library, gg::Library::find("libvmpfixture.so"));
    GG_TRY(target, gg::memory::findUnique<std::uint32_t>(library, 1121u));
    GG_TRY(change, target.patch(target.value(), 0x00C0FFEEu));
    return gg::ok("verified " + std::to_string(change.after));
}

GG_MODULE(run)
