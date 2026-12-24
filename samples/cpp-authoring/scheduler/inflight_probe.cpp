#include "ggtool.h"

#include <chrono>
#include <string>
#include <thread>

namespace gg = ggtool::script;

// The counter moves only after the sleep. If the first call runs to completion
// while master OFF is already logged, the next enable observes n=2.
static int calls = 0;

gg::Result run(gg::Context&) {
    std::this_thread::sleep_for(std::chrono::milliseconds(1500));
    ++calls;
    return gg::ok("inflight-completed n=" + std::to_string(calls));
}

GG_MODULE(run)
