#include <cassert>
#include <iostream>
#include <string>

#include "ggtool.h"

// 用运行器实际会发送的 JSON 形状检查教程示例依赖的字段与分支条件。
int main() {
    using ggtool::script::Input;

    const std::string click = R"GG({"ggui":2,"seq":7,"page":"page_tune","event":"click","id":"apply","value":"1","values":{"arm":"true","speed":"75","note":"ok \"A\"\\B"}})GG";
    const Input event(click);
    assert(event.valid() && event.hasControls() && !event.legacy());
    assert(event.sequence() == 7);
    assert(event.page() == "page_tune");
    assert(event.triggered("click") && event.changed("apply"));
    assert(event.id() == "apply" && event.value() == "1");
    assert(event.boolean("arm", false));
    assert(event.integer("speed", -1) == 75);
    assert(event.text("note") == "ok \"A\"\\B");
    assert(!event.triggered("change") && !event.changed("speed"));

    const std::string tick = R"GG({"ggui":2,"seq":7,"page":"page_tune","event":"","id":"","value":"","values":{"arm":"false","speed":"75","note":"ok \"A\"\\B"}})GG";
    const Input idle(tick);
    assert(idle.valid() && idle.hasControls());
    assert(!idle.triggered("click") && !idle.changed("apply"));
    assert(!idle.boolean("arm", true) && idle.integer("speed", -1) == 75);
    assert(idle.sequence() == 7);

    const std::string other = R"GG({"ggui":2,"seq":8,"event":"click","id":"other","value":"1","values":{"arm":"true","speed":"75"}})GG";
    const Input otherButton(other);
    assert(otherButton.triggered("click") && !otherButton.changed("apply"));

    const Input legacy("overlay-on");
    assert(legacy.valid() && legacy.legacy() && !legacy.hasControls());
    assert(!legacy.triggered("click"));

    const Input bad("{\"ggui\":1}");
    assert(!bad.valid());

    std::cout << "ui-flow-test: PASS (click, tick, legacy, other button, malformed input)\n";
    return 0;
}
