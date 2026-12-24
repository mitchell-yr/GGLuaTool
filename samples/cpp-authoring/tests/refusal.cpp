#include "fixture.h"
#include <cassert>
#include <iostream>
#include <string>

namespace gg = ggtool::script;
using review::Fault;
gg::Result evaluate(gg::Context&, review::Library&);

int main(int argc, char** argv) {
    assert(argc == 2);
    const std::string name = argv[1];
    const bool ui = name == "ui";
    const auto key = ui ? 1u : name == "base_offset" ? 3u : 0u;
    const gg::u32 updated = ui ? 75u : key == 3 ? 900u : 1200u;
    const std::string click = R"({"ggui":2,"event":"click","id":"apply","values":{)";
    const auto input = ui ? click + R"("arm":"true","speed":"75"}})" : "overlay-on";
    int cases = 0;

    auto expect = [&](review::Library data, const std::string& raw, int rc, const char* expected,
                      unsigned reads = 0, unsigned writes = 0, unsigned checks = 0) {
        auto words = data.words;
        int calls = 0;
        std::string output;
        const auto result = gg::detail::dispatch([&](gg::Context& ctx) {
            ++calls;
            return evaluate(ctx, data);
        }, raw, output);
        if (result != rc || output != expected)
            std::cerr << name << " case " << cases << ": got " << result << " " << output << '\n';
        assert(result == rc && output == expected && calls == (rc == 10 ? 0 : 1));
        assert(data.reads == reads && data.writes == writes && data.verifications == checks);
        if (writes) words[key] = updated;
        assert(words == data.words);
        ++cases;
    };

    expect({}, "{", 10, "input: invalid UI");
    if (ui) {
        expect({}, "overlay-on", 0, "idle");
        expect({}, R"({"ggui":2,"values":{"arm":"true","speed":"75"}})", 0, "idle");
        expect({}, R"({"ggui":2,"id":"apply","event":"change","values":{"arm":"true"}})", 0, "idle");
        expect({}, R"({"ggui":2,"id":"other","event":"click","values":{"arm":"true"}})", 0, "idle");
        for (auto field : {"", R"("arm":"false")", R"("arm":"1")", R"("arm":"TRUE")"})
            expect({}, click + field + "}}", 50, "refused: arm is OFF");
        expect({}, click + R"("arm":"true","speed":"101"}})", 15, "parameter: speed out of range");
        expect({}, click + R"("arm":"true","speed":"7a"}})", 14, "parameter: speed trailing");
    } else if (name == "unique") {
        review::Library data;
        data.words[0] = 1;
        expect(data, input, 21, "locate: no candidate");
        data = {};
        data.words[2] = 78;
        expect(data, input, 21, "locate: no candidate");
        data = {};
        data.words[4] = 1121;
        data.candidateLimit = 2;
        expect(data, input, 23, "locate: incomplete");
        data.candidateLimit = 16;
        data.words[5] = 555;
        data.words[6] = 79;
        expect(data, input, 22, "locate: 2 candidates");
        data.fault = Fault::Neighbor;
        expect(data, input, 30, "read: neighbor");
    } else {
        assert(name == "base_offset");
        review::Library data;
        data.words[key] = 111;
        expect(data, input, 31, "read: unexpected value", 1);
    }

    review::Library data;
    data.fault = Fault::Read;
    expect(data, input, 30, "read: unavailable", 1);
    data.fault = Fault::Write;
    expect(data, input, 32, "write: rejected", 1);
    data.fault = Fault::Restore;
    expect(data, input, 32, "write: restore failed; value may have changed", 1, 1);
    data.fault = Fault::Verify;
    expect(data, input, 33, "verify: unreadable after update", 1, 1, 1);
    data.fault = Fault::Mismatch;
    expect(data, input, 34, "verify: mismatch after update", 1, 1, 1);
    expect({}, input, 0, ui ? "applied 75" : key == 3 ? "updated 888 -> 900" : "verified 1200", 1, 1, 1);
    std::cout << name << " scenario checks: PASS (" << cases << ")\n";
}
