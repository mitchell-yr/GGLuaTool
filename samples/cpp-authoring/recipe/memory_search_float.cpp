#include "ggsearch.h"

#include <chrono>
#include <cstdint>
#include <limits>
#include <string>
#include <utility>
#include <variant>

namespace gg = ggtool::script;
namespace recipe {
// 可修改参数 · ggsearch.h 内存搜索（只读报告）
constexpr const char* kLibraryName = "libvmpfixture.so";
constexpr gg::search::ValueType kType = gg::search::ValueType::F64;
constexpr gg::search::Compare kCompare = gg::search::Compare::Ge;
constexpr double kSearchValue = -2.5;
constexpr std::size_t kMaxHits = 1;
constexpr std::uint64_t kMaxBytes = 0ULL;
constexpr std::uint64_t kDeadlineMs = 0ULL;
constexpr std::uint32_t kStride = 8u;
} // namespace recipe

gg::Result run(gg::Context&) {
    GG_TRY(library, gg::Library::find(recipe::kLibraryName));
    gg::search::SearchSpec spec;
    spec.type = recipe::kType;
    spec.condition.compare = recipe::kCompare;
    spec.condition.first = gg::search::Value{recipe::kSearchValue};
    spec.alignment = gg::Alignment::Stride;
    spec.stride = recipe::kStride;
    spec.limits.maxHits = recipe::kMaxHits;
    spec.limits.maxBytes = recipe::kMaxBytes;
    spec.limits.deadline = std::chrono::milliseconds(recipe::kDeadlineMs);
    auto space = gg::search::SearchSpace::module(library);
    GG_TRY(search, gg::search::Session::begin(std::move(space), spec));
    const auto summary = search.summary();
    const bool complete = summary.completeness == gg::search::Completeness::Complete
            && summary.moreMatches == gg::search::MoreMatches::No
            && summary.stopReason == gg::search::StopReason::Complete;
    if (!complete)
        return gg::ok("partial search: candidates " + std::to_string(summary.currentCount)
                + ", stopReason " + std::to_string(static_cast<unsigned>(summary.stopReason)));
    return gg::ok("search complete: candidates " + std::to_string(summary.currentCount));
}

GG_MODULE(run)
