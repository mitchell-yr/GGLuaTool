#include "ggtool.h"

#include <chrono>
#include <string>
#include <thread>

namespace gg = ggtool::script;

// Test-only scheduler probe. The 220 ms body makes queued execution visible;
// normal recipes should return immediately instead of sleeping.
gg::Result run(gg::Context&) {
    static int calls = 0;
    ++calls;
    std::this_thread::sleep_for(std::chrono::milliseconds(220));
    return gg::ok("sched-a n=" + std::to_string(calls) + " body=220ms");
}

GG_MODULE(run)
