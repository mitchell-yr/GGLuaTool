#include "ggtool.h"

namespace gg = ggtool::script;

namespace recipe {
// 可修改参数 · Dword（4 字节无符号整数）
constexpr const char* kLibraryName = "libvmpfixture.so";
constexpr gg::u32 kSearchValue = 1121u;
constexpr gg::u32 kNewValue = 0xC0FFEEu;
constexpr std::size_t kLimit = 256;
const std::vector<gg::U32Neighbor> kNeighbors = {};
} // namespace recipe

gg::Result run(gg::Context&) {
    GG_TRY(library, gg::Library::find(recipe::kLibraryName));
    GG_TRY(searchResult, gg::findUniqueU32AtOffsets(library, recipe::kSearchValue,
            recipe::kNeighbors, recipe::kLimit, true));
    GG_TRY(change, searchResult.target.patch(recipe::kSearchValue, recipe::kNewValue));
    return gg::ok("candidates " + std::to_string(searchResult.initialCandidates)
                  + " -> " + std::to_string(searchResult.improvedCandidates)
                  + ", updated " + std::to_string(change.before)
                  + " -> " + std::to_string(change.after));
}

GG_MODULE(run)
