#include "ggsearch.h"

#include <chrono>
#include <cstdint>
#include <string>
#include <utility>

namespace gg = ggtool::script;
namespace gs = ggtool::search;

namespace recipe {
// 可修改参数 · ggsearch.h 字节模式（只读报告，永不写入）
constexpr const char* kLibraryName = "libvmpfixture.so";
constexpr std::size_t kMaxHits = 512;
constexpr std::uint64_t kMaxBytes = 1048576ULL;
constexpr std::uint64_t kDeadlineMs = 1500ULL;
} // namespace recipe

gg::Result run(gg::Context&) {
    GG_TRY(library, gg::Library::find(recipe::kLibraryName));
    gs::BytePattern pattern;
    pattern.bytes = {0x41, 0xE4, 0xB8, 0xAD};
    pattern.mask = {0xFF, 0xFF, 0xFF, 0xFF};
    gs::Limits limits;
    limits.maxHits = recipe::kMaxHits;
    limits.maxBytes = recipe::kMaxBytes;
    limits.deadline = std::chrono::milliseconds(recipe::kDeadlineMs);
    // beginBytes 固定按 U8 报告命中；本配方不设置字段值比较。
    gs::SearchSpec spec;
    spec.type = gs::ValueType::U8;
    spec.alignment = gs::Alignment::Natural;
    spec.limits = limits;
    auto space = gs::SearchSpace::module(library);
    space.includeReadOnly();
    GG_TRY(search, gs::Session::beginBytes(std::move(space), pattern, spec.alignment, spec.limits));
    const auto summary = search.summary();
    const bool complete = summary.completeness == gs::Completeness::Complete
            && summary.moreMatches == gs::MoreMatches::No
            && summary.stopReason == gs::StopReason::Complete;
    if (!complete)
        return gg::ok("byte pattern partial: candidates " + std::to_string(summary.currentCount)
                + ", stopReason " + std::to_string(static_cast<unsigned>(summary.stopReason))
                + "; report only, not written");
    return gg::ok("byte pattern complete: candidates " + std::to_string(summary.currentCount)
            + "; report only, not written");
}

GG_MODULE(run)
