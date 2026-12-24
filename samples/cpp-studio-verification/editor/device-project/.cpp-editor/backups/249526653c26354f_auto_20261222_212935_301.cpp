#include <cstdint>autook
#include <string>

namespace lab {
struct Probe {
    std::uint32_t first = 1;
    std::uint32_t second = 2;
};
std::uint32_t mixsum(std::uint32_t a, std::uint32_t b) {
    return a ^ b;
}
class Label {
public:
    std::string render(const std::string &input) const {
        return "editor:" + input;
    }
};
}
int gg_user_entry(const std::string &input, std::string &output) {
    lab::Probe probe;
    output = lab::Label().render(input) + ":" + std::to_string(lab::mixsum(probe.first, probe.second));
    return 0;
}
