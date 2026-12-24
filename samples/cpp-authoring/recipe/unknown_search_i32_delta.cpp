#include "gghost.h"

#include <chrono>
#include <cstdint>
#include <limits>
#include <string>
#include <utility>
#include <variant>

namespace gg = ggtool::script;
namespace recipe {
// 可修改参数 · gghost.h 未知值搜索（静态宿主 Handle；只读报告，永不写入）
constexpr const char* kLibraryName = "libvmpfixture.so";
constexpr gg::search::ValueType kType = gg::search::ValueType::I32;
constexpr gg::search::ChangeKind kChange = gg::search::ChangeKind::DeltaOutsideRange;
constexpr std::int32_t kDeltaLow = static_cast<std::int32_t>(-100LL);
constexpr std::int32_t kDeltaHigh = static_cast<std::int32_t>(100LL);
constexpr std::size_t kMaxHits = 4096;
constexpr std::uint64_t kMaxBytes = 268435456ULL;
constexpr std::uint64_t kDeadlineMs = 3000ULL;
} // namespace recipe

namespace {
gg::host::Handle unknownHandle;
std::uint32_t refineQueuedFor = 0;

void resetUnknown() {
    if (unknownHandle) (void) unknownHandle.release();
    unknownHandle = gg::host::Handle();
    refineQueuedFor = 0;
}
} // namespace

gg::Result run(gg::Context&) {
    gg::host::SpaceSpec space = gg::host::SpaceSpec::moduleNamed(recipe::kLibraryName);
    if (!unknownHandle) {
        gg::Limits limits;
        limits.maxHits = recipe::kMaxHits;
        limits.maxBytes = recipe::kMaxBytes;
        limits.deadline = std::chrono::milliseconds(recipe::kDeadlineMs);
        auto opened = gg::host::beginUnknown(space, recipe::kType, gg::Alignment::Natural, limits);
        if (!opened)
            return gg::fail(gg::Code::Internal, "beginUnknown failed (" + std::to_string(static_cast<int>(opened.error().code)) + "): " + opened.error().message);
        unknownHandle = std::move(opened).value();
        refineQueuedFor = 0;
        return gg::ok("unknown baseline queued");
    }
    auto summaryResult = unknownHandle.summary();
    if (!summaryResult) {
        const auto code = summaryResult.error().code;
        if (code == gg::host::Code::Expired || code == gg::host::Code::InvalidToken
                || code == gg::host::Code::Forbidden || code == gg::host::Code::SessionClosed) {
            resetUnknown();
            return gg::ok("unknown handle reset after expiry/revocation; rerun to start a new baseline");
        }
        return gg::fail(gg::Code::Internal, "host summary failed (" + std::to_string(static_cast<int>(code)) + "): " + summaryResult.error().message);
    }
    auto snapshot = std::move(summaryResult).value();
    if (snapshot.state == gg::host::State::Expired || snapshot.state == gg::host::State::Released) {
        resetUnknown();
        return gg::ok("unknown handle reset after expiry/revocation; rerun to start a new baseline");
    }
    if (snapshot.state == gg::host::State::Failed || snapshot.state == gg::host::State::Cancelled) {
        std::string reason = snapshot.error;
        if (reason.empty()) reason = std::to_string(static_cast<int>(snapshot.errorCode));
        const bool failed = snapshot.state == gg::host::State::Failed;
        resetUnknown();
        return gg::fail(gg::Code::Internal, std::string(failed ? "unknown search Failed: "
                : "unknown search Cancelled: ") + reason + "; baseline state reset");
    }
    if (snapshot.state == gg::host::State::Queued || snapshot.state == gg::host::State::Running)
        return gg::ok("unknown search running: generation " + std::to_string(snapshot.generation)
                + ", candidates " + std::to_string(snapshot.search.currentCount));
    if (snapshot.generation == 0)
        return gg::ok("unknown search has no committed generation yet");
    if (snapshot.generation == 1) {
        if (snapshot.search.completeness != gg::search::Completeness::Complete
                || snapshot.search.moreMatches != gg::search::MoreMatches::No
                || snapshot.search.stopReason != gg::search::StopReason::Complete)
            return gg::ok("unknown baseline Partial: candidates " + std::to_string(snapshot.search.currentCount)
                    + ", stopReason " + std::to_string(static_cast<unsigned>(snapshot.search.stopReason))
                    + "; not refined, not written");
        if (refineQueuedFor == snapshot.generation)
            return gg::ok("unknown refine pending: baseline candidates " + std::to_string(snapshot.search.currentCount));
        gg::search::ChangeCondition change;
        change.kind = recipe::kChange;
        change.first = gg::search::Value{recipe::kDeltaLow};
        change.second = gg::search::Value{recipe::kDeltaHigh};
        auto refined = unknownHandle.refineChange(snapshot.generation, change);
        if (!refined) {
            const auto code = refined.error().code;
            if (code == gg::host::Code::Expired || code == gg::host::Code::InvalidToken
                    || code == gg::host::Code::Forbidden || code == gg::host::Code::SessionClosed) {
                resetUnknown();
                return gg::ok("unknown handle reset after expiry/revocation; rerun to start a new baseline");
            }
            if (code == gg::host::Code::Busy) return gg::ok("unknown refine pending");
            if (code == gg::host::Code::StaleGeneration) return gg::ok("unknown refine skipped: stale generation");
            return gg::fail(gg::Code::Internal, "refineChange failed (" + std::to_string(static_cast<int>(code)) + "): " + refined.error().message);
        }
        refineQueuedFor = snapshot.generation;
        return gg::ok("unknown baseline complete: candidates " + std::to_string(snapshot.search.currentCount) + "; refineChange queued");
    }
    if (snapshot.search.completeness != gg::search::Completeness::Complete)
        return gg::ok("unknown refine Partial: generation " + std::to_string(snapshot.generation)
                + ", candidates " + std::to_string(snapshot.search.currentCount)
                + ", stopReason " + std::to_string(static_cast<unsigned>(snapshot.search.stopReason))
                + "; report only, not written");
    return gg::ok("unknown search complete: generation " + std::to_string(snapshot.generation)
            + ", candidates " + std::to_string(snapshot.search.currentCount)
            + "; report only, not written");
}

GG_MODULE(run)
