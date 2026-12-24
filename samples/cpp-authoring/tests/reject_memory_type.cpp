#include "ggtool.h"
// The production type must reject non-trivially-copyable values.
void invalid(ggtool::script::Library& library) {
    auto result = library.address<std::string>(0);
    (void)result;
}
