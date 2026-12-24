#include <cstdint>
#include <string>

#include "ggtool.h"

namespace gg = ggtool::script;

namespace recipe {
// ===== 可修改参数：只读、单次执行 =====
constexpr const char* kLibraryName = "libvmpfixture.so";
constexpr const char* kSymbol = "ggs_vmp_target";
constexpr std::uintptr_t kIndex = 0x3ULL;
constexpr std::uintptr_t kFieldOffset = 0x0ULL;
} // namespace recipe

gg::Result run(gg::Context&) {
    GG_TRY(library, gg::Library::find(recipe::kLibraryName));
    auto symbol = library.symbol<gg::u32>(recipe::kSymbol);
    if (!symbol) return gg::fail(symbol.error().code, symbol.error().message
        + "; check exported data symbol: " + recipe::kSymbol);
    auto root = symbol.value();
    GG_TRY(element, root.offset(recipe::kIndex * sizeof(gg::u32)));
    GG_TRY(target, element.offset(recipe::kFieldOffset));
    GG_TRY(current, target.read());
    return gg::ok("value " + std::to_string(current));
}

GG_MODULE(run)
