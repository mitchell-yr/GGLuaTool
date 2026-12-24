// Android integration probe for the host search runtime.  Built as a normal
// module (.so) exporting gg_module_run_v1 / gg_module_free_v1; the stand-alone
// android_driver.cpp mimics the loader (dlopen runtime, scope_enter/leave) so
// the real AndroidBackend, worker threads and the module-side runtime resolver
// in gghost.h are exercised without building an injected APK.

#include "gghost.h"

#include <chrono>
#include <cstdint>
#include <cstdlib>
#include <cstring>
#include <string>
#include <thread>

namespace host = ggtool::host;
namespace gs = ggtool::search;

namespace {

volatile std::uint32_t g_probe_value = 0x5A6B7C8Du;
volatile unsigned char g_unknown[16] = {1, 2, 3, 4, 5, 6, 7, 8,
                                        9, 10, 11, 12, 13, 14, 15, 16};
std::uint64_t g_token = 0;
std::uint32_t g_generation = 0;

host::Summary waitSettled(const host::Handle &handle);
std::string stateName(host::State state);

// U8 unknown baseline over 16 explicit bytes, then Change -> exactly the
// modified byte must remain.
bool runUnknownBaseline(std::string &result) {
    const std::uintptr_t begin = reinterpret_cast<std::uintptr_t>(&g_unknown[0]);
    auto space = host::SpaceSpec::addresses(
        std::vector<gs::AddressRange>{{begin, begin + sizeof(g_unknown)}});
    gs::Limits limits;
    limits.maxHits = 64;
    auto started = host::beginUnknown(space, gs::ValueType::U8, gs::Alignment::Byte, limits);
    if (!started) return (result = "unknown_error: " + started.error().message), false;
    const host::Handle handle = started.value();
    auto baseline = waitSettled(handle);
    if (baseline.state != host::State::Ready || baseline.search.currentCount != 16 ||
        baseline.search.completeness != gs::Completeness::Complete) {
        result = "unknown_baseline_bad state=" + stateName(baseline.state) +
                 " count=" + std::to_string(baseline.search.currentCount) +
                 " code=" + std::to_string(static_cast<int>(baseline.errorCode)) + " " + baseline.error;
        return false;
    }
    auto basePage = handle.page(baseline.generation, 0, 16);
    if (!basePage || basePage.value().hits.size() != 16) {
        result = "unknown_base_page_bad";
        return false;
    }
    bool baseFound = false;
    for (const auto &hit : basePage.value().hits) {
        if (hit.address == begin + 5 && std::holds_alternative<std::uint8_t>(hit.value) &&
            std::get<std::uint8_t>(hit.value) == 6u)
            baseFound = true;
    }
    if (!baseFound) {
        result = "unknown_base_value_missing";
        return false;
    }
    g_unknown[5] = 0xFE;
    gs::ChangeCondition changed;
    changed.kind = gs::ChangeKind::Changed;
    auto queued = handle.refineChange(baseline.generation, changed);
    if (!queued) return (result = "unknown_refine_error: " + queued.error().message), false;
    auto refined = waitSettled(handle);
    if (refined.state != host::State::Ready || refined.search.currentCount != 1 ||
        refined.generation != baseline.generation + 1) {
        result = "unknown_refine_bad state=" + stateName(refined.state) +
                 " count=" + std::to_string(refined.search.currentCount) +
                 " code=" + std::to_string(static_cast<int>(refined.errorCode)) + " " + refined.error;
        return false;
    }
    auto refinedPage = handle.page(refined.generation, 0, 8);
    if (!refinedPage || refinedPage.value().hits.size() != 1) {
        result = "unknown_refine_page_bad";
        return false;
    }
    const auto &hit = refinedPage.value().hits[0];
    const bool ok = hit.address == begin + 5 &&
        std::holds_alternative<std::uint8_t>(hit.value) &&
        std::get<std::uint8_t>(hit.value) == 0xFE &&
        hit.previousValue.has_value() &&
        std::holds_alternative<std::uint8_t>(*hit.previousValue) &&
        std::get<std::uint8_t>(*hit.previousValue) == 6u;
    if (!handle.release()) {
        result = "unknown_release_error";
        return false;
    }
    result = std::string(ok ? "unknown_ok" : "unknown_bad") + " gen=" +
             std::to_string(refined.generation) + " count=1";
    return ok;
}

host::Summary waitSettled(const host::Handle &handle) {
    host::Summary last;
    for (int i = 0; i < 5000; ++i) {
        auto result = handle.summary();
        if (!result) {
            last.state = host::State::Failed;
            last.errorCode = result.error().code;
            last.error = result.error().message;
            return last;
        }
        last = result.value();
        if (last.state != host::State::Queued && last.state != host::State::Running)
            return last;
        std::this_thread::sleep_for(std::chrono::milliseconds(1));
    }
    last.state = host::State::Failed;
    last.errorCode = host::Code::Internal;
    last.error = "timed out polling summary";
    return last;
}

gs::Condition eqU32(std::uint32_t value) {
    gs::Condition condition;
    condition.compare = gs::Compare::Eq;
    condition.first = gs::Value(value);
    return condition;
}

std::string stateName(host::State state) {
    switch (state) {
        case host::State::Queued: return "queued";
        case host::State::Running: return "running";
        case host::State::Ready: return "ready";
        case host::State::Failed: return "failed";
        case host::State::Cancelled: return "cancelled";
        case host::State::Expired: return "expired";
        case host::State::Released: return "released";
    }
    return "unknown";
}

bool pageHasProbe(const host::Handle &handle, std::uint32_t generation,
                  std::uint32_t expectedValue, std::string &text) {
    auto page = handle.page(generation, 0, 64);
    if (!page) {
        text = "page error: " + page.error().message;
        return false;
    }
    bool found = false;
    std::uint32_t observed = 0;
    for (const auto &hit : page.value().hits) {
        if (hit.address == reinterpret_cast<std::uintptr_t>(&g_probe_value)) {
            found = true;
            if (std::holds_alternative<std::uint32_t>(hit.value))
                observed = std::get<std::uint32_t>(hit.value);
        }
    }
    text = " page_total=" + std::to_string(page.value().total) +
           " page_hits=" + std::to_string(page.value().hits.size()) +
           " found=" + (found ? "1" : "0") +
           " observed=" + std::to_string(observed) +
           " expected=" + std::to_string(expectedValue);
    return found && observed == expectedValue;
}

std::string runAction(const std::string &input) {
    if (input == "begin") {
        auto space = host::SpaceSpec::moduleNamed("libhost_probe.so");
        gs::SearchSpec spec;
        spec.type = gs::ValueType::U32;
        spec.condition = eqU32(0x5A6B7C8Du);
        spec.alignment = gs::Alignment::Byte;
        spec.limits.maxHits = 64;
        auto started = host::beginKnown(space, spec);
        if (!started) return "begin_error: " + started.error().message;
        g_token = started.value().token();
        auto summary = waitSettled(started.value());
        if (summary.state != host::State::Ready)
            return "begin_state=" + stateName(summary.state) + " code=" +
                   std::to_string(static_cast<int>(summary.errorCode)) + " " + summary.error;
        g_generation = summary.generation;
        std::string detail;
        const bool ok = pageHasProbe(started.value(), summary.generation, 0x5A6B7C8Du, detail);
        return std::string(ok ? "begin_ok" : "begin_bad") + " token=" + std::to_string(g_token) +
               " gen=" + std::to_string(g_generation) +
               " count=" + std::to_string(summary.search.currentCount) + detail;
    }
    if (input == "refine") {
        if (g_token == 0) return "refine_error: no token";
        host::Handle handle(g_token);
        g_probe_value = 0x13579BDFu;   // user changed the in-process value
        auto queued = handle.refineKnown(g_generation, eqU32(0x13579BDFu));
        if (!queued) return "refine_error: " + queued.error().message;
        auto summary = waitSettled(handle);
        if (summary.state != host::State::Ready)
            return "refine_state=" + stateName(summary.state) + " code=" +
                   std::to_string(static_cast<int>(summary.errorCode)) + " " + summary.error;
        g_generation = summary.generation;
        std::string detail;
        const bool ok = pageHasProbe(handle, summary.generation, 0x13579BDFu, detail);
        return std::string(ok ? "refine_ok" : "refine_bad") + " gen=" +
               std::to_string(g_generation) + " count=" +
               std::to_string(summary.search.currentCount) + detail;
    }
    if (input == "release") {
        if (g_token == 0) return "release_error: no token";
        host::Handle handle(g_token);
        auto released = handle.release();
        if (!released) return "release_error: " + released.error().message;
        g_token = 0;
        return "release_ok state=" + stateName(released.value().state);
    }
    if (input == "unknown") {
        std::string result;
        runUnknownBaseline(result);
        return result;
    }
    return "unknown_action";
}

} // namespace

int gg_user_entry(const std::string &input, std::string &output) {
    output = runAction(input);
    if (output.rfind("begin_ok", 0) == 0 || output.rfind("refine_ok", 0) == 0 ||
        output.rfind("release_ok", 0) == 0 || output.rfind("unknown_ok", 0) == 0) {
        output += " rc=0";
        return 0;
    }
    output += " rc=1";
    return 1;
}

extern "C" __attribute__((visibility("default"))) int
gg_module_run_v1(const char *input, char **output) {
    if (!input || !output) return 1;
    *output = nullptr;
    try {
        std::string result;
        int rc = gg_user_entry(std::string(input), result);
        result += " user_rc=" + std::to_string(rc);
        char *copy = static_cast<char *>(std::malloc(result.size() + 1));
        if (!copy) return 3;
        std::memcpy(copy, result.c_str(), result.size() + 1);
        *output = copy;
        return 0;
    } catch (...) {
        return 2;
    }
}

extern "C" __attribute__((visibility("default"))) void gg_module_free_v1(char *value) {
    std::free(value);
}
