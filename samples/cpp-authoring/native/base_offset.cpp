#include "ggtool.h"
namespace gg = ggtool::script;

// GGTool's own VMP fixture only: ggs_vmp_target[3], initially 888.
gg::Result run(gg::Context& ctx) {
    (void)ctx;
    GG_TRY(library, gg::Library::find("libvmpfixture.so"));
    GG_TRY(target, library.address<gg::u32>(0x3B0C));
    GG_TRY(change, target.patch(888u, 0x12345678u));
    return gg::ok("updated " + std::to_string(change.before)
                  + " -> " + std::to_string(change.after));
}

GG_MODULE(run)
