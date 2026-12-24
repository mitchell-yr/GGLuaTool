#include "ggsearch.h"

#include <chrono>
#include <cstdint>
#include <limits>
#include <string>
#include <utility>

namespace gg = ggtool::script;
namespace recipe {
// 可修改参数 · ggsearch.h 类型化值组（单次窗口扫描；只读报告，永不写入）
constexpr const char* kLibraryName = "libvmpfixture.so";
constexpr std::size_t kMaxHits = 4096;
constexpr std::uint64_t kMaxBytes = 268435456ULL;
constexpr std::uint64_t kDeadlineMs = 3000ULL;
constexpr std::size_t kTokenCount = 5;
constexpr std::uint32_t kSpanBytes = 16u;
} // namespace recipe

gg::Result run(gg::Context&) {
    GG_TRY(library, gg::Library::find(recipe::kLibraryName));
    gg::search::Pattern pattern;
    pattern.spanBytes = recipe::kSpanBytes;
    pattern.tokens.reserve(recipe::kTokenCount);
    {
        gg::search::PatternToken token{};
        token.byteOffset = 0u;
        token.type = gg::search::ValueType::U32;
        token.compare = gg::search::Compare::Eq;
        token.first.emplace<std::uint32_t>(static_cast<std::uint32_t>(1121ULL));
        pattern.tokens.push_back(token);
    }
    {
        gg::search::PatternToken token{};
        token.byteOffset = 4u;
        token.type = gg::search::ValueType::U16;
        token.compare = gg::search::Compare::Eq;
        token.first.emplace<std::uint16_t>(static_cast<std::uint16_t>(555ULL));
        pattern.tokens.push_back(token);
    }
    {
        gg::search::PatternToken token{};
        token.byteOffset = 6u;
        token.type = gg::search::ValueType::U16;
        token.compare = gg::search::Compare::Eq;
        token.first.emplace<std::uint16_t>(static_cast<std::uint16_t>(0ULL));
        pattern.tokens.push_back(token);
    }
    {
        gg::search::PatternToken token{};
        token.byteOffset = 8u;
        token.type = gg::search::ValueType::U32;
        token.compare = gg::search::Compare::Lt;
        token.first.emplace<std::uint32_t>(static_cast<std::uint32_t>(80ULL));
        pattern.tokens.push_back(token);
    }
    {
        gg::search::PatternToken token{};
        token.byteOffset = 12u;
        token.type = gg::search::ValueType::U32;
        token.compare = gg::search::Compare::Ge;
        token.first.emplace<std::uint32_t>(static_cast<std::uint32_t>(888ULL));
        pattern.tokens.push_back(token);
    }
    gg::Limits limits;
    limits.maxHits = recipe::kMaxHits;
    limits.maxBytes = recipe::kMaxBytes;
    limits.deadline = std::chrono::milliseconds(recipe::kDeadlineMs);
    gg::search::SearchSpec spec;
    spec.type = gg::search::ValueType::U32;
    spec.alignment = gg::Alignment::Natural;
    spec.limits = limits;
    auto space = gg::search::SearchSpace::module(library);
    GG_TRY(search, gg::search::Session::beginPattern(std::move(space), pattern, spec.alignment, spec.limits));
    const auto summary = search.summary();
    const bool complete = summary.completeness == gg::search::Completeness::Complete
            && summary.moreMatches == gg::search::MoreMatches::No
            && summary.stopReason == gg::search::StopReason::Complete;
    if (!complete)
        return gg::ok("pattern group partial: candidates " + std::to_string(summary.currentCount)
                + ", stopReason " + std::to_string(static_cast<unsigned>(summary.stopReason))
                + "; report only, not written");
    return gg::ok("pattern group complete: candidates " + std::to_string(summary.currentCount)
            + "; report only, not written");
}

GG_MODULE(run)
