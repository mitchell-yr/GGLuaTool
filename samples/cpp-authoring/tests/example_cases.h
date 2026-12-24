#pragma once
#include <stdexcept>
#include <string>

using ExampleEntry = int (*)(const std::string&, std::string&);

inline int checkExample(const std::string& name, ExampleEntry entry) {
    int cases = 0;
    auto expect = [&](const std::string& input, int rc, const std::string& message) {
        std::string output;
        const auto result = entry(input, output);
        ++cases;
        if (rc != result || message != output)
            throw std::runtime_error(name + " case " + std::to_string(cases) + " expected "
                + std::to_string(rc) + " " + message + ", got " + std::to_string(result) + " " + output);
    };
    if (name == "hello") {
        expect("overlay-on", 0, "hello from cpp module; input=overlay-on");
        return cases;
    }
    expect("{", 10, "input: invalid UI");
    if (name == "base_offset") expect("overlay-on", 0, "updated 888 -> 900");
    else if (name == "unique") expect("overlay-on", 0, "verified 1200");
    else {
        if (name != "ui" && name != "ui_preview") throw std::invalid_argument(name);
        const bool preview = name == "ui_preview";
        expect("overlay-on", 0, preview ? "ready" : "idle");
        expect(R"({"ggui":2,"event":"","id":"","values":{"arm":"true"}})", 0, "idle");
        expect(R"({"ggui":2,"event":"change","id":"apply","values":{"arm":"true"}})", 0, "idle");
        const std::string start = R"({"ggui":2,"event":"click","id":"apply","values":{)";
        for (auto value : {"", R"("arm":"false")", R"("arm":"garbage")"})
            expect(start + value + "}}", 50, "refused: arm is OFF");
        expect(start + R"("arm":"true"}})", 11, "parameter: speed missing");
        expect(start + R"("arm":"true","speed":"101"}})", 15, "parameter: speed out of range");
        expect(start + R"("arm":"true","speed":"75"}})", 0, preview ? "speed=75" : "applied 75");
    }
    return cases;
}
