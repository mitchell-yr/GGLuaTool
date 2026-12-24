#include "example_cases.h"
#include <iostream>

int gg_user_entry(const std::string&, std::string&);

int main(int argc, char** argv) {
    if (argc != 2) return 2;
    try {
        checkExample(argv[1], gg_user_entry);
        std::cout << argv[1] << " review example: PASS\n";
    } catch (const std::exception& error) {
        std::cerr << error.what() << '\n';
        return 1;
    }
}
