#include "ggui.h"

void inspectOverlay(const std::string& input) {
    ggtool::ui::Input ui(input);
    (void)ui.integer("missing_slider", 0);
    (void)ui.triggered("missing_event");
}
