#include "ggtool.h"
#include <cassert>
#include <iostream>

// Common user-defined names and two declarations on one line must stay valid.
namespace gg = ggtool::script;
gg::Result Entry(gg::Context& ctx) {
    const int ggtool_script_result_0 = 7;
    GG_TRY(left, ctx.requireInt("left", 0, 10)); GG_TRY(right, ctx.requireInt("right", 0, 10));
    return gg::ok(std::to_string(left + right + ggtool_script_result_0));
}
GG_MODULE(Entry)

int main() {
    std::string out;
    assert(gg_user_entry(R"({"ggui":2,"values":{"left":"3","right":"8"}})", out) == 0);
    assert(out == "18");
    assert(gg_user_entry(R"({"ggui":2,"values":{"left":"5"}})", out) == 11);
    assert(out == "parameter: right missing");
    std::cout << "macro names and same-line declarations: PASS\n";
}
