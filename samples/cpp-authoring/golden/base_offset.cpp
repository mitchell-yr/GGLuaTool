#include "fixture.h"
namespace gg = ggtool::script;

gg::Result evaluate(gg::Context&, review::Library& library) {
    GG_TRY(target, library.address<gg::u32>(12));
    GG_TRY(change, target.patch(888u, 900u));
    return gg::ok("updated " + std::to_string(change.before)
                  + " -> " + std::to_string(change.after));
}

gg::Result run(gg::Context& ctx) {
    review::Library library;
    return evaluate(ctx, library);
}

GG_MODULE(run)
