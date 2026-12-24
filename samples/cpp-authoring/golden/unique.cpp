#include "fixture.h"
namespace gg = ggtool::script;

gg::Result evaluate(gg::Context&, review::Library& library) {
    GG_TRY(target, review::findUniqueU32(library, 1121u, {555u, 79u}, library.candidateLimit));
    GG_TRY(change, target.patch(1121u, 1200u));
    return gg::ok("verified " + std::to_string(change.after));
}

gg::Result run(gg::Context& ctx) {
    review::Library library;
    return evaluate(ctx, library);
}

GG_MODULE(run)
