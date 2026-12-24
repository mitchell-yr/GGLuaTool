#include "ggtool.h"
#include "ggui.h"
#include <cassert>
#include <iostream>
#include <memory>
#include <type_traits>
#include <utility>

namespace gg = ggtool::script;
static_assert(!std::is_default_constructible_v<gg::Result>);
static_assert(!std::is_default_constructible_v<gg::ResultValue<int>>);
static_assert(!std::is_copy_constructible_v<gg::ResultValue<std::unique_ptr<int>>>);
static_assert(gg::kApiVersion == 2);

namespace example {
int calls = 0;
int expressions = 0;

gg::ResultValue<std::unique_ptr<int>> make(int n) {
    ++expressions;
    if (n < 0) return gg::fail(gg::Code::Refused, "negative");
    return std::make_unique<int>(n);
}

gg::Result run(gg::Context& ctx) {
    ++calls;
    if (ctx.legacy()) return gg::ok("legacy");
    if (ctx.isTick()) return gg::ok("tick");
    if (ctx.on("apply", "throw")) throw 42;
    if (!ctx.on("apply", "commit")) return gg::ok("idle");
    GG_TRY(n, ctx.requireInt("n", -1, 100));
    GG_TRY(ptr, make(n));
    GG_TRY(pair, gg::ResultValue<std::pair<int, int>>(std::pair<int, int>{*ptr, n}));
    return gg::ok(ctx.text("label", "ok") + std::to_string(pair.first));
}
} // namespace example
GG_MODULE(example::run)

void check(const std::string& input, int rc, const std::string& output, int delta = 1) {
    const int before = example::calls;
    std::string actual = "stale";
    const int result = gg_user_entry(input, actual);
    if (result != rc || actual != output)
        std::cerr << input << ": got " << result << " " << actual << '\n';
    assert(rc == result && output == actual);
    assert(example::calls == before + delta);
}

int main() {
    for (const char* bad : {"", "{", "{}", "{\"ggui\":1}", "{\"ggui\":2.5}",
                            R"({"ggui":2e0})", R"({"ggui":02})", R"({"ggui":2,"ggui":2})",
                            R"({"ggui":2,"seq":9223372036854775808})", R"({"ggui":2,"seq":1.1})",
                            R"({"ggui":2,"values":{"arm":"false","arm":"true"}})",
                            "{\"ggui\":2,\"id\":\"apply\"}", "{\"ggui\":2}x",
                            "{\"ggui\":2,\"values\":{\"n\":1}}"})
        check(bad, 10, "input: invalid UI", 0);
    check("overlay-on", 0, "legacy");
    check(R"({"ggui":2,"id":"","event":"","values":{}})", 0, "tick");
    check(R"({"ggui":2,"id":"apply","event":"change","values":{}})", 0, "idle");
    check(R"({"ggui":2,"id":"other","event":"commit","values":{}})", 0, "idle");
    check(R"({"ggui":2,"id":"apply","event":"throw","values":{}})", 40, "internal: exception");
    const std::string begin = R"({"ggui":2,"id":"apply","event":"commit","values":{)";
    check(begin + "}}", 11, "parameter: n missing");
    auto raw = [&](const std::string& n) { return begin + "\"n\":\"" + n + "\"}}"; };
    check(raw(""), 12, "parameter: n empty");
    for (const auto* n : {"no", " 1", "+5", "--1"}) check(raw(n), 13, "parameter: n invalid");
    for (const auto* n : {"1 ", "1.0", "1x", "1\\u0000"}) check(raw(n), 14, "parameter: n trailing");
    for (const auto* n : {"-2", "101", "2147483648", "-2147483649"})
        check(raw(n), 15, "parameter: n out of range");
    assert(example::expressions == 0);
    check(raw("-1"), 50, "refused: negative");
    check(raw("0"), 0, "ok0");
    check(raw("100"), 0, "ok100");
    assert(example::expressions == 3);
    gg::Context snapshot(R"({"ggui":2,"seq":43,"page":"home","event":"commit","id":"apply","value":"1","values":{"note":"","mode":"slow"}})");
    assert(snapshot.has("note") && snapshot.text("note", "absent").empty());
    assert(!snapshot.has("other") && snapshot.text("other", "absent") == "absent");
    assert(snapshot.id() == "apply" && snapshot.event() == "commit" && snapshot.value() == "1");
    assert(snapshot.sequence() == 43 && snapshot.page() == "home");
    assert(snapshot.on("apply", "commit") && !snapshot.on("apply", "click"));
    assert(snapshot.requireInt("note", 3, 2).error().code == gg::Code::Internal);
    assert(!gg::Context(R"({"ggui":2,"value":"unexpected"})").valid());
    check(begin + R"("n":"8","label":"中文\"a\"\\b\n\t"}})", 0, "中文\"a\"\\b  8");
    const auto longLabel = std::string(199, 'a') + "中";
    check(begin + "\"n\":\"9\",\"label\":\"" + longLabel + "\"}}", 0, std::string(199, 'a'));
    gg::Context limits(R"({"ggui":2,"values":{"low":"-2147483648","high":"2147483647"}})");
    assert(limits.requireInt("low", INT32_MIN, INT32_MAX).value() == INT32_MIN);
    assert(limits.requireInt("high", INT32_MIN, INT32_MAX).value() == INT32_MAX);
    auto missing = limits.requireInt("z", 0, 1);
    assert(!missing && missing.error().stage == gg::Stage::Parameter);
    assert(missing.error().code == gg::Code::Missing);
    std::string output;
    auto result = gg::detail::finish(gg::fail(gg::Code::Refused, std::string(300, 'x')), output);
    assert(result == 50 && output.size() == 200 && output.substr(0, 9) == "refused: ");
    assert(gg::detail::finish(gg::ok(""), output) == 0 && output == "ok");
    std::cout << "entry, input, result and macro contracts: PASS\n";
}
