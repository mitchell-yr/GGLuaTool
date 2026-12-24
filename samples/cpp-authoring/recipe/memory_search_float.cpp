#include "ggsearch.h"

#include <chrono>
#include <cstdint>
#include <limits>
#include <string>
#include <utility>
#include <variant>

namespace gg = ggtool::script;
namespace gs = ggtool::search;

namespace recipe {
// 可修改参数 · ggsearch.h 内存搜索（只读报告）
constexpr const char* kLibraryName = "libvmpfixture.so";
constexpr gs::ValueType kType = gs::ValueType::F64;
constexpr gs::Compare kCompare = gs::Compare::Ge;
constexpr double kSearchValue = -2.5;
constexpr std::size_t kMaxHits = 1;
constexpr std::uint64_t kMaxBytes = 0ULL;
constexpr std::uint64_t kDeadlineMs = 0ULL;
constexpr std::uint32_t kStride = 8u;
} // namespace recipe

gg::Result run(gg::Context&) {
    GG_TRY(library, gg::Library::find(recipe::kLibraryName));
    gs::SearchSpec spec;
    spec.type = recipe::kType;
    spec.condition.compare = recipe::kCompare;
    spec.condition.first = gs::Value{recipe::kSearchValue};
    spec.alignment = gs::Alignment::Stride;
    spec.stride = recipe::kStride;
    spec.limits.maxHits = recipe::kMaxHits;
    spec.limits.maxBytes = recipe::kMaxBytes;
    spec.limits.deadline = std::chrono::milliseconds(recipe::kDeadlineMs);
    auto space = gs::SearchSpace::module(library);
    GG_TRY(search, gs::Session::begin(std::move(space), spec));
    const auto summary = search.summary();
    const bool complete = summary.completeness == gs::Completeness::Complete
            && summary.moreMatches == gs::MoreMatches::No
            && summary.stopReason == gs::StopReason::Complete;
    if (!complete)
        return gg::ok("partial search: candidates " + std::to_string(summary.currentCount)
                + ", stopReason " + std::to_string(static_cast<unsigned>(summary.stopReason)));
    return gg::ok("search complete: candidates " + std::to_string(summary.currentCount));
}

GG_MODULE(run)
