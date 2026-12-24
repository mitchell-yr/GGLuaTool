#include <cassert>
#include <cmath>
#include <iostream>
#include <string>
#include "ggui.h"

int main() {
    using ggtool::ui::Input;
    Input legacy("overlay-on");
    assert(legacy.valid() && legacy.legacy() && !legacy.hasControls());
    assert(!legacy.triggered("click"));

    const std::string json = "{\"ggui\":2,\"seq\":17,\"page\":\"tune\",\"event\":\"apply\","
        "\"id\":\"run\",\"value\":\"1\",\"values\":{\"arm\":\"true\",\"speed\":\"-25\","
        "\"ratio\":\"1.25\",\"mode\":\"stable\",\"note\":\"中文 \\\"x\\\" \\\\ \\n\\u4e4b\\uD83D\\uDE80\"}}";
    Input in(json);
    assert(in.valid() && in.hasControls() && !in.legacy());
    assert(in.sequence() == 17 && in.page() == "tune");
    assert(in.triggered("apply") && in.changed("run") && !in.triggered("change"));
    assert(in.id() == "run" && in.value() == "1");
    assert(in.boolean("arm")); assert(in.boolean("missing", true));
    assert(!in.boolean("missing", false));
    assert(in.integer("speed") == -25); assert(in.integer("arm", 9) == 9);
    assert(std::fabs(in.number("ratio") - 1.25) < 1e-9); assert(in.number("arm", 7.5) == 7.5);
    assert(in.text("mode") == "stable"); assert(in.text("missing", "fast") == "fast");
    assert(in.text("note") == std::string("中文 \"x\" \\ \n之🚀"));
    assert(in.values().size() == 5);

    Input tick("{\"ggui\":2,\"seq\":17,\"page\":\"tune\",\"event\":\"\",\"id\":\"\",\"value\":\"\","
               "\"values\":{\"arm\":\"false\",\"title\":\"hello=tool\"}}");
    assert(tick.valid() && !tick.triggered("change") && !tick.changed("arm"));
    assert(!tick.boolean("arm", true) && tick.text("title") == "hello=tool");

    const char *bad[] = {"", "overlay-on x", "{", "{\"ggui\":1}",
        "{\"ggui\":2,\"values\":{\"x\":1}}", "{\"ggui\":2,\"x\":\"unterminated}",
        "{\"ggui\":2,\"page\":\"\\uD800\"}", "{\"ggui\":2}trailing"};
    for (const char *raw : bad) assert(!Input(raw).valid());

    Input extra("{\"meta\":{\"nested\":[1,2,{\"ok\":true}]},\"ggui\":2,\"seq\":2,"
                "\"values\":{\"x\":\"1\"},\"page\":\"p\",\"event\":\"change\",\"id\":\"x\",\"value\":\"1\"}");
    assert(extra.valid() && extra.changed("x") && extra.text("x") == "1");
    std::cout << "ggui.h host test: PASS (legacy, events, values, escapes, invalid inputs, skipped fields)\n";
    return 0;
}
