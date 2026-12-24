#include <cstdint>
#include <string>

#include "ggtool.h"

namespace gg = ggtool::script;

namespace recipe {
// ===== 可修改参数：固定值修改、单次执行 =====
constexpr const char* kLibraryName = "libauthoring_examples.so";
constexpr const char* kSymbol = "ggs_authoring_root";
constexpr std::uintptr_t kOffset1 = 0x0ULL;
constexpr std::uintptr_t kOffset2 = 0x0ULL;
constexpr gg::u32 kNewValue = 0x12345678u;
constexpr gg::u32 kExpectedOldValue = 0x309u;
} // namespace recipe

gg::Result run(gg::Context&) {
    GG_TRY(library, gg::Library::find(recipe::kLibraryName));
    auto symbol = library.symbol<std::uintptr_t>(recipe::kSymbol);
    if (!symbol) return gg::fail(symbol.error().code, symbol.error().message
        + "; check exported data symbol: " + recipe::kSymbol);
    auto root = symbol.value();
    GG_TRY(ptr1, root.readPointer(1));
    GG_TRY(slot1, ptr1.offset(recipe::kOffset1));
    GG_TRY(ptr2, slot1.readPointer(2));
    GG_TRY(slot2, ptr2.offset(recipe::kOffset2));
    auto target = slot2.as<gg::u32>();
    GG_TRY(change, target.patch(recipe::kExpectedOldValue, recipe::kNewValue));
    return gg::ok("updated " + std::to_string(change.before)
                  + " -> " + std::to_string(change.after));
}

GG_MODULE(run)
