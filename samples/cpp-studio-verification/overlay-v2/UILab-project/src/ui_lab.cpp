// GGTool overlay v2 acceptance module.
// It receives every authored control through ggui.h and can write the numeric
// slider value into the bundled VMP fixture's ggs_vmp_target[1] only after both
// "arm" and "write_memory" are enabled. No external process is touched.
#include <cstdint>
#include <string>

#include "ggmemory.h"
#include "ggui.h"

int gg_user_entry(const std::string &input, std::string &output) {
    ggtool::ui::Input ui(input);
    if (!ui.valid()) {
        output = "uilab: invalid input";
        return 1;
    }
    if (ui.legacy()) {
        output = "uilab: no interactive controls in preset";
        return 0;
    }
    const bool arm = ui.boolean("arm", false);
    const bool write = ui.boolean("write_memory", false);
    const long long speedNumber = ui.integer("speed", 50);
    const std::uint32_t speed = static_cast<std::uint32_t>(speedNumber);
    const std::string note = ui.text("note", "");
    const std::string mode = ui.text("mode", "fast");

    std::string head;
    if (ui.triggered("click") && ui.id() == "button") {
        head = "action=button";
    } else if (!ui.event().empty()) {
        head = "event=" + ui.id() + ":" + ui.value();
    } else {
        head = "tick";
    }
    output = "ui " + head + " seq=" + std::to_string(ui.sequence())
            + " arm=" + (arm ? "1" : "0") + " write=" + (write ? "1" : "0")
            + " speed=" + std::to_string(speedNumber) + " mode=" + mode + " note=" + note;

    if (arm && write) {
        using namespace ggtool::memory;
        const std::uintptr_t table = resolveExport("libvmpfixture.so", "ggs_vmp_target");
        if (table == 0) {
            output += " locate=FAIL " + lastError();
            return 2;
        }
        const std::uintptr_t target = table + sizeof(std::uint32_t);
        if (!writeU32(target, speed)) {
            output += " write=FAIL " + lastError();
            return 3;
        }
        std::uint32_t verify = 0;
        if (!readU32(target, verify) || verify != speed) {
            output += " verify=FAIL";
            return 4;
        }
        output += " T1=" + std::to_string(verify) + "@" + hexString(target);
    }
    return 0;
}
