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
constexpr gs::ValueType kType = gs::ValueType::I32;
constexpr gs::Compare kCompare = gs::Compare::InRange;
constexpr std::int32_t kSearchLow = static_cast<std::int32_t>(-100LL);
constexpr std::int32_t kSearchHigh = static_cast<std::int32_t>(1000LL);
constexpr std::size_t kMaxHits = 512;
constexpr std::uint64_t kMaxBytes = 1048576ULL;
constexpr std::uint64_t kDeadlineMs = 1500ULL;
} // namespace recipe

gg::Result run(gg::Context&) {
    GG_TRY(library, gg::Library::find(recipe::kLibraryName));
    gs::SearchSpec spec;
    spec.type = recipe::kType;
    spec.condition.compare = recipe::kCompare;
    spec.condition.first = gs::Value{recipe::kSearchLow};
    spec.condition.second = gs::Value{recipe::kSearchHigh};
    spec.alignment = gs::Alignment::Byte;
    spec.limits.maxHits = recipe::kMaxHits;
    spec.limits.maxBytes = recipe::kMaxBytes;
    spec.limits.deadline = std::chrono::milliseconds(recipe::kDeadlineMs);
    auto space = gs::SearchSpace::module(library);
    space.includeReadOnly();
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
