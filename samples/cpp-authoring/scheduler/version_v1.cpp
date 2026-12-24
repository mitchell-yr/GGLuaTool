#include "ggtool.h"

namespace gg = ggtool::script;

gg::Result run(gg::Context&) { return gg::ok("library-version=v1"); }

GG_MODULE(run)
