#include <chrono>
#include <string>
#include <thread>

// Handwritten legacy signature, deliberately without ggtool.h or GG_MODULE.
// GGTool Clang wraps this entry into the same gg_module_run_v1 ABI.
static int calls = 0;

int gg_user_entry(const std::string &input, std::string &output) {
    (void)input;
    ++calls;
    std::this_thread::sleep_for(std::chrono::milliseconds(180));
    output = "legacy-handwritten n=" + std::to_string(calls) + " body=180ms";
    return 0;
}
