#include "ggsearch.h"

#include <chrono>
#include <cstdint>
#include <string>

namespace gg = ggtool::script;
namespace gs = ggtool::search;

namespace recipe {
// 可修改参数 · 便捷 API：只搜可写映射；完整且唯一才修改，写入复核旧值并读回
constexpr const char* kLibraryName = "libvmpfixture.so";
constexpr std::uint32_t kSearchValue = static_cast<std::uint32_t>(1121ULL);
constexpr std::size_t kMaxHits = 4096;
constexpr std::uint64_t kMaxBytes = 268435456ULL;
constexpr std::uint64_t kDeadlineMs = 3000ULL;
constexpr std::uint32_t kNewValue = static_cast<std::uint32_t>(12648430ULL);
} // namespace recipe

gg::Result run(gg::Context&) {
    GG_TRY(library, gg::Library::find(recipe::kLibraryName));
    gg::memory::Options options;
    options.alignment = gs::Alignment::Natural;
    options.limits.maxHits = recipe::kMaxHits;
    options.limits.maxBytes = recipe::kMaxBytes;
    options.limits.deadline = std::chrono::milliseconds(recipe::kDeadlineMs);
    GG_TRY(change, gg::memory::replaceUnique<std::uint32_t>(library, recipe::kSearchValue, recipe::kNewValue, options));
    return gg::ok("candidate 1, updated " + std::to_string(change.before)
                  + " -> " + std::to_string(change.after));
}

GG_MODULE(run)
