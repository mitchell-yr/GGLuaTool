#include "ggtool.h"
namespace gg = ggtool::script;

gg::Result run(gg::Context& ctx) {
    (void)ctx;
    return gg::ok("ready");
}

GG_MODULE(run)
