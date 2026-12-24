#include "ggtool.h"
#include "ggui_bindings.h"

namespace gg = ggtool::script;

gg::Result run(gg::Context& context) {
    if (!context.valid()) return gg::fail(gg::Code::InvalidInput, "invalid overlay input");
    if (context.id() == ggui_bindings::id_slider
            && context.event() == ggui_bindings::event_slider) {
        return gg::ok("bound slider event=" + context.event() + " value=" + context.value());
    }
    return gg::ok("bound module idle");
}

GG_MODULE(run)
