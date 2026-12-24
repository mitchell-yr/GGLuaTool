#include "ggtool.h"

#include <chrono>
#include <string>
#include <thread>

namespace gg = ggtool::script;

// Different body and result from sched_a so both loaded libraries remain
// independently identifiable in the scheduler log.
gg::Result run(gg::Context&) {
    static int calls = 0;
    ++calls;
    std::this_thread::sleep_for(std::chrono::milliseconds(260));
    return gg::ok("sched-c n=" + std::to_string(calls) + " body=260ms");
}

GG_MODULE(run)
