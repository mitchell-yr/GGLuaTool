#include "ggtool.h"
// One translation unit cannot define two global entries.
ggtool::script::Result run(ggtool::script::Context&) { return ggtool::script::ok(); }
GG_MODULE(run)
GG_MODULE(run)
