#include "ggsearch.h"

#include <chrono>
#include <cstdint>
#include <string>
#include <utility>

namespace gg = ggtool::script;
namespace recipe {
// 可修改参数 · ggsearch.h 字节模式（只读报告，永不写入）
constexpr const char* kLibraryName = "libvmpfixture.so";
constexpr std::size_t kMaxHits = 4096;
constexpr std::uint64_t kMaxBytes = 268435456ULL;
constexpr std::uint64_t kDeadlineMs = 3000ULL;
} // namespace recipe

gg::Result run(gg::Context&) {
    GG_TRY(library, gg::Library::find(recipe::kLibraryName));
    gg::search::BytePattern pattern;
    pattern.bytes = {0xDE, 0xA0, 0x00, 0xEF, 0x00, 0x0F};
    pattern.mask = {0xFF, 0xF0, 0x00, 0xFF, 0xF0, 0x0F};
    gg::Limits limits;
    limits.maxHits = recipe::kMaxHits;
    limits.maxBytes = recipe::kMaxBytes;
    limits.deadline = std::chrono::milliseconds(recipe::kDeadlineMs);
    // beginBytes 固定按 U8 报告命中；本配方不设置字段值比较。
    gg::search::SearchSpec spec;
    spec.type = gg::search::ValueType::U8;
    spec.alignment = gg::Alignment::Byte;
    spec.limits = limits;
    auto space = gg::search::SearchSpace::module(library);
    space.includeReadOnly();
    GG_TRY(search, gg::search::Session::beginBytes(std::move(space), pattern, spec.alignment, spec.limits));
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
