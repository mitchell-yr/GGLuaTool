#include "../simulation/sim_engine.h"

#include <cassert>
#include <initializer_list>
#include <iostream>
#include <string>
#include <utility>

using ggtool_sim::Fault;
using ggtool_sim::Result;
using ggtool_sim::Scenario;
namespace gg = ggtool::script;
using gg::u32;

namespace {
int cases = 0;

void check(Scenario scenario, const std::string& message, Fault fault,
           int rc, const char* output, const char* stage,
           unsigned calls, unsigned reads, unsigned writes, unsigned checks,
           std::initializer_list<std::pair<std::size_t, u32>> changed = {}) {
    const Result result = ggtool_sim::run(scenario, message, fault);
    if (!result.ok || result.rc != rc || result.output != output
            || std::string(result.stage) != stage
            || result.calls != calls || result.reads != reads
            || result.writes != writes || result.verifications != checks) {
        std::cerr << "simulation case " << cases << " (" << ggtool_sim::scenarioId(scenario)
                  << "/" << ggtool_sim::faultId(fault) << "): got ok=" << result.ok
                  << " rc=" << result.rc << " output=[" << result.output << "] stage="
                  << result.stage << " calls=" << result.calls << " reads=" << result.reads
                  << " writes=" << result.writes << " checks=" << result.verifications
                  << " expected rc=" << rc << " [" << output << "] stage=" << stage
                  << " calls=" << calls << " reads=" << reads << " writes=" << writes
                  << " checks=" << checks << '\n';
    }
    assert(result.ok && result.rc == rc && result.output == output);
    assert(std::string(result.stage) == stage && result.calls == calls);
    assert(result.reads == reads && result.writes == writes
            && result.verifications == checks);
    for (std::size_t index = 0; index < result.after.size(); ++index) {
        u32 expected = result.before[index];
        for (const auto& item : changed)
            if (item.first == index) expected = item.second;
        assert(result.after[index] == expected);
    }
    ++cases;
}

void unsupported(Scenario scenario, Fault fault) {
    const Result result = ggtool_sim::run(scenario, "overlay-on", fault);
    assert(!result.ok && !result.error.empty());
    ++cases;
}
} // namespace

int main() {
    Scenario parsed;
    assert(ggtool_sim::parseScenario("base_offset", parsed) && parsed == Scenario::BaseOffset);
    assert(ggtool_sim::parseScenario("unique", parsed) && parsed == Scenario::Unique);
    assert(ggtool_sim::parseScenario("ui", parsed) && parsed == Scenario::Ui);
    assert(!ggtool_sim::parseScenario("unknown", parsed));
    for (Fault fault : {Fault::None, Fault::OldValue, Fault::Read, Fault::Write,
                        Fault::Restore, Fault::Verify, Fault::Mismatch,
                        Fault::Neighbor, Fault::Scan, Fault::NoCandidate, Fault::Multiple,
                        Fault::Truncated}) {
        Fault roundTrip;
        assert(ggtool_sim::parseFault(ggtool_sim::faultId(fault), roundTrip));
        assert(roundTrip == fault);
    }
    Fault invalidFault;
    assert(!ggtool_sim::parseFault("invalid", invalidFault));

    // ---- base_offset: refusal.cpp's eight cases. ----
    check(Scenario::BaseOffset, "{", Fault::None, 10, "input: invalid UI", "input",
          0, 0, 0, 0);
    check(Scenario::BaseOffset, "overlay-on", Fault::OldValue, 31,
          "read: unexpected value", "read", 1, 1, 0, 0);
    check(Scenario::BaseOffset, "overlay-on", Fault::Read, 30,
          "read: unavailable", "read", 1, 1, 0, 0);
    check(Scenario::BaseOffset, "overlay-on", Fault::Write, 32,
          "write: rejected", "write", 1, 1, 0, 0);
    check(Scenario::BaseOffset, "overlay-on", Fault::Restore, 32,
          "write: restore failed; value may have changed", "write",
          1, 1, 1, 0, {{3, 900u}});
    check(Scenario::BaseOffset, "overlay-on", Fault::Verify, 33,
          "verify: unreadable after update", "verify", 1, 1, 1, 1, {{3, 900u}});
    check(Scenario::BaseOffset, "overlay-on", Fault::Mismatch, 34,
          "verify: mismatch after update", "verify", 1, 1, 1, 1, {{3, 900u}});
    check(Scenario::BaseOffset, "overlay-on", Fault::None, 0,
          "updated 888 -> 900", "none", 1, 1, 1, 1, {{3, 900u}});

    // ---- unique: refusal.cpp's twelve cases. ----
    check(Scenario::Unique, "{", Fault::None, 10, "input: invalid UI", "input",
          0, 0, 0, 0);
    check(Scenario::Unique, "overlay-on", Fault::NoCandidate, 21,
          "locate: no candidate", "locate", 1, 0, 0, 0, {{0, 1u}});
    check(Scenario::Unique, "overlay-on", Fault::Truncated, 23,
          "locate: incomplete", "locate", 1, 0, 0, 0, {{4, 1121u}});
    check(Scenario::Unique, "overlay-on", Fault::Multiple, 22,
          "locate: 2 candidates", "locate", 1, 0, 0, 0,
          {{4, 1121u}, {5, 555u}, {6, 79u}});
    check(Scenario::Unique, "overlay-on", Fault::Neighbor, 30,
          "read: neighbor", "read", 1, 0, 0, 0);
    check(Scenario::Unique, "overlay-on", Fault::Scan, 30,
          "read: scan failed", "read", 1, 0, 0, 0);
    check(Scenario::Unique, "overlay-on", Fault::Read, 30,
          "read: unavailable", "read", 1, 1, 0, 0);
    check(Scenario::Unique, "overlay-on", Fault::Write, 32,
          "write: rejected", "write", 1, 1, 0, 0);
    check(Scenario::Unique, "overlay-on", Fault::Restore, 32,
          "write: restore failed; value may have changed", "write",
          1, 1, 1, 0, {{0, 1200u}});
    check(Scenario::Unique, "overlay-on", Fault::Verify, 33,
          "verify: unreadable after update", "verify", 1, 1, 1, 1, {{0, 1200u}});
    check(Scenario::Unique, "overlay-on", Fault::Mismatch, 34,
          "verify: mismatch after update", "verify", 1, 1, 1, 1, {{0, 1200u}});
    check(Scenario::Unique, "overlay-on", Fault::None, 0,
          "verified 1200", "none", 1, 1, 1, 1, {{0, 1200u}});

    // ---- ui: refusal.cpp's seventeen cases plus the parameter contract. ----
    const std::string click = R"({"ggui":2,"event":"click","id":"apply","values":{)";
    const std::string good = click + R"("arm":"true","speed":"75"}})";
    check(Scenario::Ui, "{", Fault::None, 10, "input: invalid UI", "input",
          0, 0, 0, 0);
    check(Scenario::Ui, "overlay-on", Fault::None, 0, "idle", "none", 1, 0, 0, 0);
    check(Scenario::Ui, R"({"ggui":2,"values":{"arm":"true","speed":"75"}})", Fault::None,
          0, "idle", "none", 1, 0, 0, 0);
    check(Scenario::Ui, R"({"ggui":2,"id":"apply","event":"change","values":{"arm":"true"}})",
          Fault::None, 0, "idle", "none", 1, 0, 0, 0);
    check(Scenario::Ui, R"({"ggui":2,"id":"other","event":"click","values":{"arm":"true"}})",
          Fault::None, 0, "idle", "none", 1, 0, 0, 0);
    for (const char* field : {"", R"("arm":"false")", R"("arm":"1")", R"("arm":"TRUE")"}) {
        check(Scenario::Ui, click + field + "}}", Fault::None, 50,
              "refused: arm is OFF", "refused", 1, 0, 0, 0);
    }
    check(Scenario::Ui, click + R"("arm":"true","speed":"101"}})", Fault::None, 15,
          "parameter: speed out of range", "parameter", 1, 0, 0, 0);
    check(Scenario::Ui, click + R"("arm":"true","speed":"7a"}})", Fault::None, 14,
          "parameter: speed trailing", "parameter", 1, 0, 0, 0);
    check(Scenario::Ui, click + R"("arm":"true"}})", Fault::None, 11,
          "parameter: speed missing", "parameter", 1, 0, 0, 0);
    check(Scenario::Ui, click + R"("arm":"true","speed":""}})", Fault::None, 12,
          "parameter: speed empty", "parameter", 1, 0, 0, 0);
    check(Scenario::Ui, click + R"("arm":"true","speed":"no"}})", Fault::None, 13,
          "parameter: speed invalid", "parameter", 1, 0, 0, 0);
    check(Scenario::Ui, good, Fault::Read, 30, "read: unavailable", "read",
          1, 1, 0, 0);
    check(Scenario::Ui, good, Fault::Write, 32, "write: rejected", "write",
          1, 1, 0, 0);
    check(Scenario::Ui, good, Fault::Restore, 32,
          "write: restore failed; value may have changed", "write",
          1, 1, 1, 0, {{1, 75u}});
    check(Scenario::Ui, good, Fault::Verify, 33,
          "verify: unreadable after update", "verify", 1, 1, 1, 1, {{1, 75u}});
    check(Scenario::Ui, good, Fault::Mismatch, 34,
          "verify: mismatch after update", "verify", 1, 1, 1, 1, {{1, 75u}});
    check(Scenario::Ui, good, Fault::None, 0, "applied 75", "none", 1, 1, 1, 1,
          {{1, 75u}});

    unsupported(Scenario::Ui, Fault::OldValue);
    unsupported(Scenario::BaseOffset, Fault::Neighbor);
    unsupported(Scenario::BaseOffset, Fault::Scan);
    unsupported(Scenario::BaseOffset, Fault::NoCandidate);
    unsupported(Scenario::BaseOffset, Fault::Multiple);
    unsupported(Scenario::BaseOffset, Fault::Truncated);
    std::cout << "M4A simulation cases: PASS (" << cases << ")\n";
}
