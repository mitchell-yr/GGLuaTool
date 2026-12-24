#include "ggsearch.h"

#include <chrono>
#include <cstdint>
#include <string>
#include <utility>

namespace gg = ggtool::script;
namespace recipe {
// 可修改参数 · ggsearch.h 字节模式（只读报告，永不写入）
constexpr const char* kLibraryName = "libvmpfixture.so";
constexpr std::size_t kMaxHits = 64;
constexpr std::uint64_t kMaxBytes = 0ULL;
constexpr std::uint64_t kDeadlineMs = 0ULL;
constexpr std::uint32_t kStride = 2u;
} // namespace recipe

gg::Result run(gg::Context&) {
    GG_TRY(library, gg::Library::find(recipe::kLibraryName));
    gg::search::BytePattern pattern;
    pattern.bytes = {0x41, 0x00, 0x2D, 0x4E};
    pattern.mask = {0xFF, 0xFF, 0xFF, 0xFF};
    gg::Limits limits;
    limits.maxHits = recipe::kMaxHits;
    limits.maxBytes = recipe::kMaxBytes;
    limits.deadline = std::chrono::milliseconds(recipe::kDeadlineMs);
    // beginBytes 固定按 U8 报告命中；本配方不设置字段值比较。
    gg::search::SearchSpec spec;
    spec.type = gg::search::ValueType::U8;
    spec.alignment = gg::Alignment::Stride;
    spec.stride = recipe::kStride;
    spec.limits = limits;
    auto space = gg::search::SearchSpace::module(library);
    GG_TRY(search, gg::search::Session::beginBytes(std::move(space), pattern, gg::Alignment::Stride, recipe::kStride, spec.limits));
    const auto summary = search.summary();
    const bool complete = summary.completeness == gg::search::Completeness::Complete
            && summary.moreMatches == gg::search::MoreMatches::No
            && summary.stopReason == gg::search::StopReason::Complete;
    if (!complete)
        return gg::ok("byte pattern partial: candidates " + std::to_string(summary.currentCount)
                + ", stopReason " + std::to_string(static_cast<unsigned>(summary.stopReason))
                + "; report only, not written");
    return gg::ok("byte pattern complete: candidates " + std::to_string(summary.currentCount)
            + "; report only, not written");
}

GG_MODULE(run)
