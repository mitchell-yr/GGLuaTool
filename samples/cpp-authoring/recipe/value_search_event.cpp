#include "ggtool.h"

namespace gg = ggtool::script;

namespace recipe {
// 可修改参数 · Dword（4 字节无符号整数）
constexpr const char* kTrigger = "apply";
constexpr const char* kEvent = "searchNow";
constexpr const char* kArm = "arm";
constexpr const char* kIdle = "等待触发";
constexpr const char* kRefused = "请先打开安全开关";
constexpr const char* kNumber = "newValue";
constexpr int kMin = 0, kMax = 100;
constexpr const char* kError = "数值无效";
constexpr const char* kLibraryName = "libvmpfixture.so";
constexpr gg::u32 kSearchValue = 1121u;
constexpr std::size_t kLimit = 256;
const std::vector<gg::U32Neighbor> kNeighbors = {};
} // namespace recipe

gg::Result run(gg::Context& ctx) {
    if (!ctx.on(recipe::kTrigger, recipe::kEvent)) return gg::ok(recipe::kIdle);
    if (!ctx.boolean(recipe::kArm, false)) return gg::fail(gg::Code::Refused, recipe::kRefused);
    auto input = ctx.requireInt(recipe::kNumber, recipe::kMin, recipe::kMax);
    if (!input) return gg::fail(input.error().code, std::string(recipe::kError) + " · " + input.error().message);
    const auto selected = input.value();
    GG_TRY(library, gg::Library::find(recipe::kLibraryName));
    GG_TRY(searchResult, gg::findUniqueU32AtOffsets(library, recipe::kSearchValue,
            recipe::kNeighbors, recipe::kLimit, true));
    GG_TRY(change, searchResult.target.patch(recipe::kSearchValue, static_cast<gg::u32>(selected)));
    return gg::ok("candidates " + std::to_string(searchResult.initialCandidates)
                  + " -> " + std::to_string(searchResult.improvedCandidates)
                  + ", updated " + std::to_string(change.before)
                  + " -> " + std::to_string(change.after));
}

GG_MODULE(run)
