#ifndef GGTOOL_AUTHORING_SIMULATION_ENGINE_H
#define GGTOOL_AUTHORING_SIMULATION_ENGINE_H

// M4A simulation core. It links the same golden example logic and the same
// review::Library test double used by the host refusal assertions in
// samples/cpp-authoring/tests/refusal.cpp. It intentionally has no file,
// process, plugin, project or network dependency.

#include "../tests/fixture.h"

#include <array>
#include <cstdint>
#include <string>

// The golden example files are compiled with these three entry points renamed
// by the build script so the three evaluate functions can live in one binary.
ggtool::script::Result ggtool_sim_base_evaluate(ggtool::script::Context&, review::Library&);
ggtool::script::Result ggtool_sim_unique_evaluate(ggtool::script::Context&, review::Library&);
ggtool::script::Result ggtool_sim_ui_evaluate(ggtool::script::Context&, review::Library&);

namespace ggtool_sim {
namespace gg = ggtool::script;

enum class Scenario { BaseOffset, Unique, Ui };

enum class Fault {
    None, OldValue, Read, Write, Restore, Verify, Mismatch,
    Neighbor, Scan, NoCandidate, Multiple, Truncated
};

struct Result {
    bool ok = false;              // false only for an invalid scenario/fault request.
    std::string error;            // request error when ok is false.
    int rc = 0;
    std::string output;
    const char* stage = "none";   // input/parameter/locate/read/write/verify/refused/internal/none
    unsigned calls = 0;           // number of business-function invocations (0 for bad input).
    unsigned reads = 0;
    unsigned writes = 0;
    unsigned verifications = 0;
    std::array<gg::u32, 8> before{};
    std::array<gg::u32, 8> after{};
};

inline bool parseScenario(const std::string& id, Scenario& out) {
    if (id == "base_offset") { out = Scenario::BaseOffset; return true; }
    if (id == "unique") { out = Scenario::Unique; return true; }
    if (id == "ui") { out = Scenario::Ui; return true; }
    return false;
}

inline const char* scenarioId(Scenario scenario) {
    switch (scenario) {
        case Scenario::BaseOffset: return "base_offset";
        case Scenario::Unique: return "unique";
        default: return "ui";
    }
}

inline const char* faultId(Fault fault) {
    switch (fault) {
        case Fault::None: return "none";
        case Fault::OldValue: return "old_value";
        case Fault::Read: return "read";
        case Fault::Write: return "write";
        case Fault::Restore: return "restore";
        case Fault::Verify: return "verify";
        case Fault::Mismatch: return "mismatch";
        case Fault::Neighbor: return "neighbor";
        case Fault::Scan: return "scan";
        case Fault::NoCandidate: return "no_candidate";
        case Fault::Multiple: return "multiple";
        case Fault::Truncated: return "truncated";
    }
    return "";
}

inline bool parseFault(const std::string& id, Fault& out) {
    const Fault all[] = {Fault::None, Fault::OldValue, Fault::Read, Fault::Write,
                         Fault::Restore, Fault::Verify, Fault::Mismatch,
                         Fault::Neighbor, Fault::Scan, Fault::NoCandidate, Fault::Multiple,
                         Fault::Truncated};
    for (Fault fault : all) {
        if (id == faultId(fault)) { out = fault; return true; }
    }
    return false;
}

inline bool faultAllowed(Scenario scenario, Fault fault) {
    if (fault == Fault::None) return true;
    switch (fault) {
        case Fault::Read: case Fault::Write: case Fault::Restore:
        case Fault::Verify: case Fault::Mismatch:
            return true;
        case Fault::OldValue:
            return scenario == Scenario::BaseOffset;
        case Fault::Neighbor: case Fault::Scan: case Fault::NoCandidate:
        case Fault::Multiple: case Fault::Truncated:
            return scenario == Scenario::Unique;
        case Fault::None:
            return true;
    }
    return false;
}

inline const char* stageFor(int rc) {
    if (rc == 0) return "none";
    switch (rc) {
        case 10: return "input";
        case 11: case 12: case 13: case 14: case 15: return "parameter";
        case 20: case 21: case 22: case 23: case 24: return "locate";
        case 30: case 31: return "read";
        case 32: return "write";
        case 33: case 34: return "verify";
        case 50: return "refused";
        default: return "internal";
    }
}

inline Result run(Scenario scenario, const std::string& message, Fault fault) {
    Result result;
    if (!faultAllowed(scenario, fault)) {
        result.error = "fault not covered for this scenario";
        return result;
    }
    review::Library data;
    switch (fault) {
        case Fault::None: break;
        // M1 refusal.cpp data variants: a different old value, missing/multiple/
        // truncated candidates. They change the isolated data, never real memory.
        case Fault::OldValue: data.words[3] = 111u; break;
        case Fault::NoCandidate: data.words[0] = 1u; break;
        case Fault::Multiple:
            data.words[4] = 1121u; data.words[5] = 555u; data.words[6] = 79u; break;
        case Fault::Truncated: data.words[4] = 1121u; data.candidateLimit = 2; break;
        case Fault::Read: data.fault = review::Fault::Read; break;
        case Fault::Write: data.fault = review::Fault::Write; break;
        case Fault::Restore: data.fault = review::Fault::Restore; break;
        case Fault::Verify: data.fault = review::Fault::Verify; break;
        case Fault::Mismatch: data.fault = review::Fault::Mismatch; break;
        case Fault::Neighbor: data.fault = review::Fault::Neighbor; break;
        case Fault::Scan: data.fault = review::Fault::Scan; break;
    }
    result.before = data.words;
    const int rc = gg::detail::dispatch([&](gg::Context& ctx) {
        ++result.calls;
        switch (scenario) {
            case Scenario::BaseOffset: return ggtool_sim_base_evaluate(ctx, data);
            case Scenario::Unique: return ggtool_sim_unique_evaluate(ctx, data);
            default: return ggtool_sim_ui_evaluate(ctx, data);
        }
    }, message, result.output);
    result.ok = true;
    result.rc = rc;
    result.stage = stageFor(rc);
    result.reads = data.reads;
    result.writes = data.writes;
    result.verifications = data.verifications;
    result.after = data.words;
    return result;
}

} // namespace ggtool_sim

#endif
