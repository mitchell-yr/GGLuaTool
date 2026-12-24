// Host-managed, process-wide search handles for the injected C++ module runtime.
//
// Everything here lives in libggtool_runtime.so (one instance per process).
// Modules never link against this library: they call the plain-C ABI built in
// detailed below through ggtool_host_call_v1, resolved at run time from
// app/src/main/assets/cpp_sdk/gghost.h.
//
// Design points worth preserving when editing:
//  * The manager owns every ggtool::search::Session.  A worker never calls
//    module code, so a module can be unloaded/revoked while a job is queued or
//    cancelling.  No C++ object crosses a DSO boundary.
//  * Only one job per handle; page/summary read an immutable published
//    Snapshot, never the Session the worker is mutating.
//  * Cancellation is a shared atomic flag checked by the M1 core between
//    blocks.  cancel/release/revoke never join a worker.
//  * The singleton is intentionally leaked at process exit (no static
//    destructor joins threads).  ggtool_host_shutdown() is for explicit
//    teardown/tests only.

#define GGHOST_BUILD_RUNTIME 1

#include "gghost.h"
#include "host_search.h"
#include "host_search_internal.h"

#include <algorithm>
#include <chrono>
#include <condition_variable>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <deque>
#include <map>
#include <memory>
#include <mutex>
#include <new>
#include <string>
#include <thread>
#include <unordered_map>
#include <utility>
#include <vector>

#if defined(__GNUC__)
#define GGHOST_EXPORT __attribute__((visibility("default")))
#else
#define GGHOST_EXPORT
#endif

namespace gghost {

namespace abi = ggtool::host::abi;
namespace gs = ggtool::search;

// ---------------------------------------------------------------------------
// Small value helpers (module-facing C++ wrapper lives in gghost.h).

namespace {

bool decodeAbiValue(const abi::Value &in, gs::Value &out, std::string &error) {
    if (in.type > 9) {
        error = "value type is outside ValueType";
        return false;
    }
    out = ggtool::host::detail::valueFromBits(in.type, in.bits);
    return true;
}

bool parseRanges(const abi::Range *ranges, std::uint32_t count,
                 std::vector<gs::AddressRange> &out, std::string &error) {
    if (count == 0) return true;
    if (!ranges) {
        error = "range array is missing";
        return false;
    }
    if (count > 4096) {
        error = "too many address ranges";
        return false;
    }
    out.reserve(count);
    for (std::uint32_t i = 0; i < count; ++i) {
        if (ranges[i].end <= ranges[i].begin) {
            error = "address range is empty or reversed";
            return false;
        }
        out.push_back(gs::AddressRange{static_cast<std::uintptr_t>(ranges[i].begin),
                                       static_cast<std::uintptr_t>(ranges[i].end)});
    }
    return true;
}

bool parseSpace(const abi::Space &in, SpaceRequest &out, int &code, std::string &error) {
    code = abi::kInvalidArgument;
    out.kind = in.kind;
    out.includeReadOnly = in.include_read_only != 0;
    out.mask = in.mask;
    out.excludeMask = in.exclude_mask;
    switch (in.kind) {
        case abi::kSpaceModuleNamed:
            if (!in.module_name || in.module_name_length == 0) {
                error = "module name is required";
                return false;
            }
            if (in.module_name_length > 4096) {
                error = "module name is too long";
                return false;
            }
            out.moduleName.assign(in.module_name, in.module_name_length);
            break;
        case abi::kSpaceProcessMask:
            break;
        case abi::kSpaceAddresses:
            if (!parseRanges(in.ranges, in.range_count, out.ranges, error)) return false;
            if (out.ranges.empty()) {
                error = "address search space requires at least one range";
                return false;
            }
            break;
        default:
            code = abi::kInvalidScope;
            error = "unknown search space kind";
            return false;
    }
    if (!parseRanges(in.exclude_ranges, in.exclude_range_count, out.excludeRanges, error))
        return false;
    code = abi::kOk;
    return true;
}

bool parseSpec(const abi::Spec &in, gs::SearchSpec &out, int &code, std::string &error) {
    code = abi::kInvalidArgument;
    if (in.value_type > 9) {
        error = "value type is outside ValueType";
        return false;
    }
    if (in.alignment > 2) {
        error = "unknown alignment";
        return false;
    }
    if (in.condition.compare > 9) {
        error = "unknown comparison";
        return false;
    }
    if (in.max_hits == 0 || in.max_hits > gs::kHardMaxHits) {
        code = abi::kInvalidQuery;
        error = "maxHits is zero or exceeds the hard limit";
        return false;
    }
    if (in.max_bytes > gs::kHardMaxBytes) {
        code = abi::kInvalidQuery;
        error = "maxBytes exceeds the hard limit";
        return false;
    }
    if (in.deadline_ms > gs::kHardMaxDeadlineMs) {
        code = abi::kInvalidQuery;
        error = "deadline exceeds the hard limit";
        return false;
    }
    out = gs::SearchSpec{};
    out.type = static_cast<gs::ValueType>(in.value_type);
    out.alignment = static_cast<gs::Alignment>(in.alignment);
    out.stride = in.stride;
    out.condition.compare = static_cast<gs::Compare>(in.condition.compare);
    if (!decodeAbiValue(in.condition.first, out.condition.first, error)) return false;
    if (in.condition.has_second != 0) {
        gs::Value second;
        if (!decodeAbiValue(in.condition.second, second, error)) return false;
        out.condition.second = std::move(second);
    }
    out.limits.maxHits = static_cast<std::size_t>(in.max_hits);
    out.limits.maxBytes = in.max_bytes;
    out.limits.deadline = std::chrono::milliseconds(static_cast<std::chrono::milliseconds::rep>(in.deadline_ms));
    code = abi::kOk;
    return true;
}

void encodeSummary(const gs::SearchSummary &in, abi::Summary &out) {
    std::memset(&out, 0, sizeof(out));
    out.current_count = static_cast<std::uint64_t>(in.currentCount);
    out.regions_selected = static_cast<std::uint64_t>(in.regionsSelected);
    out.regions_scanned = static_cast<std::uint64_t>(in.regionsScanned);
    out.regions_skipped = static_cast<std::uint64_t>(in.regionsSkipped);
    out.bytes_read = in.bytesRead;
    out.read_errors = static_cast<std::uint64_t>(in.readErrors);
    out.removed_unreadable = static_cast<std::uint64_t>(in.removedUnreadable);
    out.removed_mismatch = static_cast<std::uint64_t>(in.removedMismatch);
    out.elapsed_micros = in.elapsedMicros;
    out.stop_reason = static_cast<std::uint32_t>(in.stopReason);
    out.completeness = static_cast<std::uint32_t>(in.completeness);
    out.more_matches = static_cast<std::uint32_t>(in.moreMatches);
    out.generation = in.generation;
}

void encodeHit(const gs::Hit &in, abi::Hit &out) {
    std::memset(&out, 0, sizeof(out));
    out.address = static_cast<std::uint64_t>(in.address);
    out.serial = in.serial;
    out.value_type = static_cast<std::uint32_t>(in.value.index());
    out.value_bits = ggtool::host::detail::valueBits(in.value);
    out.region_id = in.regionId;
    if (in.previousValue) {
        out.has_previous = 1;
        out.previous_bits = ggtool::host::detail::valueBits(*in.previousValue);
    }
}

// Worst-case retained memory for one handle admitted with maxHits.  The M1
// session may grow its vector to less than 2x maxHits; during refine/commit we
// can hold the session, the previous published snapshot and the new snapshot
// at once.  4x maxHits plus one block buffer is a conservative reservation.
std::uint64_t reservationFor(std::size_t maxHits) noexcept {
    const std::uint64_t perHit = static_cast<std::uint64_t>(sizeof(gs::Hit));
    return 4ull * static_cast<std::uint64_t>(maxHits) * perHit
         + static_cast<std::uint64_t>(gs::kScanChunkBytes) + 8192ull
         + static_cast<std::uint64_t>(sizeof(gs::SearchSpec));
}

std::uint64_t tokenSeed(const void *self) noexcept {
    const auto ticks = std::chrono::steady_clock::now().time_since_epoch();
    std::uint64_t seed = static_cast<std::uint64_t>(
        std::chrono::duration_cast<std::chrono::nanoseconds>(ticks).count());
    seed ^= static_cast<std::uint64_t>(reinterpret_cast<std::uintptr_t>(self)) * 0x9E3779B97F4A7C15ull;
    seed ^= static_cast<std::uint64_t>(reinterpret_cast<std::uintptr_t>(&seed));
    return seed ? seed : 0x243F6A8885A308D3ull;
}

} // namespace

struct OwnerKey {
    std::string path;
    std::uint64_t loadId = 0;
};

inline bool operator==(const OwnerKey &a, const OwnerKey &b) {
    return a.loadId == b.loadId && a.path == b.path;
}
inline bool operator<(const OwnerKey &a, const OwnerKey &b) {
    return a.path < b.path || (a.path == b.path && a.loadId < b.loadId);
}

struct HandleRecord {
    std::uint64_t token = 0;
    OwnerKey owner;
    std::uint64_t createdMs = 0;
    std::uint64_t lastUsedMs = 0;
    std::uint32_t state = abi::kStateQueued;
    std::uint32_t opSeq = 0;
    std::uint32_t committedGeneration = 0;
    std::size_t maxHits = 0;
    bool removed = false;
    bool jobActive = false;      // a Job exists for this handle (queued or running)
    bool inWorker = false;       // the worker currently owns the Session
    std::uint64_t reserved = 0;
    std::unique_ptr<gs::Session> session;              // only worker touches it while queued/running
    std::shared_ptr<const gs::Snapshot> published;     // immutable for readers
    int lastErrorCode = 0;
    std::string lastError;
    std::shared_ptr<gs::CancellationToken> activeCancel;
};

enum class JobKind { Begin, BeginUnknown, RefineKnown, RefineChange };

struct Job {
    std::shared_ptr<HandleRecord> handle;
    std::uint64_t token = 0;
    std::uint32_t opSeq = 0;
    JobKind kind = JobKind::Begin;
    SpaceRequest space;
    gs::SearchSpec spec;
    gs::Condition condition;
    gs::ChangeCondition change;
    gs::RefinePolicy policy = gs::RefinePolicy::CompleteOnly;
    std::uint32_t expectedGeneration = 0;
    std::shared_ptr<gs::CancellationToken> cancel;
};

struct Tombstone {
    OwnerKey owner;
    int code = abi::kInvalidToken;
};

// One owner per native thread.  The loader brackets gg_module_run_v1 with
// ggtool_host_scope_enter/leave on the Java scheduler thread; nested module
// invocations do not happen (one module runs at a time), and a module-created
// thread has no scope and therefore cannot touch handles.
struct ThreadOwnerScope {
    bool active = false;
    std::string path;
    std::uint64_t loadId = 0;
};

ThreadOwnerScope &threadOwnerScope() {
    static thread_local ThreadOwnerScope value;
    return value;
}

namespace {

struct OwnerStat {
    std::uint64_t handles = 0;
    std::uint64_t reserved = 0;
};

struct Outcome {
    bool ok = false;
    std::uint32_t state = abi::kStateFailed;
    std::uint32_t errorCode = 0;
    std::string error;
    std::unique_ptr<gs::Session> session;
    std::shared_ptr<const gs::Snapshot> snapshot;
};

} // namespace

// ---------------------------------------------------------------------------
// Environment: production Android implementation.

#ifdef __ANDROID__
namespace {

void applySpaceModifiers(gs::SearchSpace &space, const SpaceRequest &request) {
    if (request.includeReadOnly) space.includeReadOnly();
    if (request.excludeMask) space.exclude(request.excludeMask);
    for (const auto &range : request.excludeRanges)
        space.excludeRange(static_cast<std::uintptr_t>(range.begin),
                           static_cast<std::uintptr_t>(range.end));
}

class ProductionEnvironment final : public Environment {
public:
    gs::ResultValue<gs::SearchSpace> buildSpace(const SpaceRequest &request) override {
        switch (request.kind) {
            case abi::kSpaceModuleNamed: {
                auto space = gs::SearchSpace::moduleNamed(request.moduleName);
                if (!space) return space;
                applySpaceModifiers(space.value(), request);
                if (space.value().empty())
                    return gs::makeError(gs::Code::InvalidScope, "search space is empty after exclusions");
                return space;
            }
            case abi::kSpaceProcessMask: {
                auto space = gs::SearchSpace::process(request.mask);
                if (!space) return space;
                applySpaceModifiers(space.value(), request);
                if (space.value().empty())
                    return gs::makeError(gs::Code::InvalidScope, "search space is empty after exclusions");
                return space;
            }
            case abi::kSpaceAddresses: {
                auto space = gs::SearchSpace::addresses(request.ranges);
                if (!space) return space;
                applySpaceModifiers(space.value(), request);
                if (space.value().empty())
                    return gs::makeError(gs::Code::InvalidScope, "search space is empty after exclusions");
                return space;
            }
            default:
                return gs::makeError(gs::Code::InvalidScope, "unknown search space kind");
        }
    }
    gs::detail::Backend &backend() override { return gs::detail::defaultBackend(); }
    std::uint64_t nowMs() override {
        return static_cast<std::uint64_t>(std::chrono::duration_cast<std::chrono::milliseconds>(
            std::chrono::steady_clock::now().time_since_epoch()).count());
    }
};

} // namespace
#endif // __ANDROID__

namespace {

[[maybe_unused]] Environment *createProductionEnvironment() {
#ifdef __ANDROID__
    return new ProductionEnvironment();
#else
    return nullptr;
#endif
}

} // namespace

// ---------------------------------------------------------------------------
// HostSearchManager

class HostSearchManager {
public:
    HostSearchManager(Environment *env, bool ownsEnv, ManagerLimits limits)
        : env_(env), ownsEnv_(ownsEnv), limits_(limits) {
        tokenState_ = tokenSeed(this);
        worker_ = std::thread([this] { workerLoop(); });
        sweeper_ = std::thread([this] { sweeperLoop(); });
    }

    ~HostSearchManager() {
        shutdown();
        if (ownsEnv_) delete env_;
    }

    HostSearchManager(const HostSearchManager &) = delete;
    HostSearchManager &operator=(const HostSearchManager &) = delete;

    int call(const abi::Request &request, abi::Response &response) noexcept {
        if (response.struct_size != sizeof(abi::Response) ||
            response.abi_version != abi::kAbiVersion)
            return abi::kInvalidArgument;
        resetResponse(response);
        if (request.struct_size != sizeof(abi::Request) ||
            request.abi_version != abi::kAbiVersion)
            return failResponse(response, abi::kInvalidArgument, "incompatible host search ABI");
        try {
            const auto &scope = threadOwnerScope();
            if (!scope.active)
                return failResponse(response, abi::kForbidden,
                                    "no active module invocation scope on this thread");
            const OwnerKey owner{scope.path, scope.loadId};
            switch (request.op) {
                case abi::kOpBeginKnown: return beginOp(request, response, owner, false);
                case abi::kOpBeginUnknown: return beginOp(request, response, owner, true);
                case abi::kOpRefineKnown: return refineOp(request, response, owner, false);
                case abi::kOpRefineChange: return refineOp(request, response, owner, true);
                case abi::kOpSummary: return summaryOp(request, response, owner);
                case abi::kOpPage: return pageOp(request, response, owner);
                case abi::kOpCancel: return cancelOp(request, response, owner);
                case abi::kOpRelease: return releaseOp(request, response, owner);
                default:
                    return failResponse(response, abi::kInvalidArgument,
                                        "unknown host search operation");
            }
        } catch (const std::bad_alloc &) {
            return failResponse(response, abi::kOutOfMemory,
                                "host search manager is out of memory");
        } catch (...) {
            return failResponse(response, abi::kInternal, "host search manager internal error");
        }
    }

    void sweepNow() {
        std::lock_guard<std::mutex> lock(mu_);
        sweepExpiredLocked(env_->nowMs());
    }

    testing::Stats stats() {
        std::lock_guard<std::mutex> lock(mu_);
        testing::Stats out;
        out.handles = handles_.size();
        out.queued = queue_.size();
        for (const auto &entry : handles_) {
            if (entry.second->jobActive) ++out.activeJobs;
        }
        out.memoryUsed = memoryTotal_;
        out.owners = ownerStats_.size();
        out.tombstones = tombstones_.size();
        return out;
    }

    void revokeOwner(const OwnerKey &owner) {
        std::lock_guard<std::mutex> lock(mu_);
        std::vector<std::shared_ptr<HandleRecord>> victims;
        for (auto &entry : handles_)
            if (entry.second->owner == owner) victims.push_back(entry.second);
        for (auto &handle : victims) {
            handle->state = abi::kStateExpired;
            removeHandleLocked(handle, abi::kInvalidToken);
        }
        cv_.notify_all();
    }

    void clearAll() {
        std::lock_guard<std::mutex> lock(mu_);
        std::vector<std::shared_ptr<HandleRecord>> victims;
        victims.reserve(handles_.size());
        for (auto &entry : handles_) victims.push_back(entry.second);
        for (auto &handle : victims) {
            handle->state = abi::kStateExpired;
            removeHandleLocked(handle, abi::kInvalidToken);
        }
        cv_.notify_all();
    }

    void shutdown() {
        {
            std::lock_guard<std::mutex> lock(mu_);
            stopping_ = true;
            std::vector<std::shared_ptr<HandleRecord>> victims;
            victims.reserve(handles_.size());
            for (auto &entry : handles_) victims.push_back(entry.second);
            queue_.clear();
            for (auto &handle : victims) {
                handle->state = abi::kStateExpired;
                if (handle->activeCancel) handle->activeCancel->cancel();
                if (!handle->inWorker) {
                    // Queued jobs were dropped with queue_.clear(); nothing
                    // will ever finalize these records, so finalize now.
                    handle->jobActive = false;
                }
            }
            for (auto &handle : victims) removeHandleLocked(handle, abi::kInvalidToken);
        }
        cv_.notify_all();
        sweeperCv_.notify_all();
        if (worker_.joinable()) worker_.join();
        if (sweeper_.joinable()) sweeper_.join();
    }

private:
    // ---- response helpers -------------------------------------------------
    static void resetResponse(abi::Response &response) noexcept {
        std::memset(&response, 0, sizeof(response));
        response.struct_size = sizeof(abi::Response);
        response.abi_version = abi::kAbiVersion;
    }

    static void setMessage(abi::Response &response, const std::string &message) noexcept {
        const std::size_t capacity = sizeof(response.message) - 1;
        const std::size_t count = std::min(message.size(), capacity);
        if (count) std::memcpy(response.message, message.data(), count);
        response.message[count] = '\0';
        response.message[capacity] = '\0';
    }

    static int failResponse(abi::Response &response, int code, const std::string &message) noexcept {
        response.status = code;
        setMessage(response, message);
        return code;
    }

    // ---- handle bookkeeping (all *Locked methods require mu_) ------------
    std::uint64_t ownerHandlesCountLocked(const OwnerKey &owner) const {
        const auto it = ownerStats_.find(owner);
        return it == ownerStats_.end() ? 0 : it->second.handles;
    }

    std::uint64_t ownerReservedLocked(const OwnerKey &owner) const {
        const auto it = ownerStats_.find(owner);
        return it == ownerStats_.end() ? 0 : it->second.reserved;
    }

    void cleanupOwnerLocked(const OwnerKey &owner) {
        const auto it = ownerStats_.find(owner);
        if (it != ownerStats_.end() && it->second.handles == 0 && it->second.reserved == 0)
            ownerStats_.erase(it);
    }

    std::uint64_t nextTokenLocked() noexcept {
        for (;;) {
            tokenState_ += 0x9E3779B97F4A7C15ull;
            std::uint64_t z = tokenState_;
            z = (z ^ (z >> 30)) * 0xBF58476D1CE4E5B9ull;
            z = (z ^ (z >> 27)) * 0x94D049BB133111EBull;
            z ^= z >> 31;
            if (z != 0 && handles_.find(z) == handles_.end() &&
                tombstones_.find(z) == tombstones_.end())
                return z;
        }
    }

    void addTombstoneLocked(std::uint64_t token, const OwnerKey &owner, int code) {
        tombstones_[token] = Tombstone{owner, code};
        tombstoneOrder_.push_back(token);
        while (tombstoneOrder_.size() > limits_.maxTombstones) {
            const std::uint64_t old = tombstoneOrder_.front();
            tombstoneOrder_.pop_front();
            const auto it = tombstones_.find(old);
            if (it != tombstones_.end() && it->second.owner == owner) {
                // Do not erase a newer tombstone with the same token (tokens
                // are never reused, but keep this robust against duplicates).
                tombstones_.erase(it);
            }
        }
    }

    void releaseResourcesLocked(const std::shared_ptr<HandleRecord> &handle) {
        handle->session.reset();
        handle->published.reset();
        if (handle->reserved != 0) {
            const std::uint64_t amount = handle->reserved;
            handle->reserved = 0;
            memoryTotal_ = memoryTotal_ >= amount ? memoryTotal_ - amount : 0;
            const auto it = ownerStats_.find(handle->owner);
            if (it != ownerStats_.end()) {
                it->second.reserved = it->second.reserved >= amount
                    ? it->second.reserved - amount : 0;
            }
        }
        handle->activeCancel.reset();
        cleanupOwnerLocked(handle->owner);
    }

    void removeHandleLocked(const std::shared_ptr<HandleRecord> &handle, int tombstoneCode) {
        if (handle->removed) return;
        handle->removed = true;
        handles_.erase(handle->token);
        addTombstoneLocked(handle->token, handle->owner, tombstoneCode);
        const auto it = ownerStats_.find(handle->owner);
        if (it != ownerStats_.end() && it->second.handles > 0) --it->second.handles;
        if (handle->activeCancel) handle->activeCancel->cancel();
        if (!handle->inWorker) {
            // No worker will ever finalize this record: drop session/published
            // and return its memory reservation now.  A queued Job may still
            // hold a shared_ptr; when the worker pops it, it sees removed.
            handle->jobActive = false;
            releaseResourcesLocked(handle);
        }
        cleanupOwnerLocked(handle->owner);
    }

    void sweepExpiredLocked(std::uint64_t nowMs) {
        std::vector<std::shared_ptr<HandleRecord>> victims;
        for (auto &entry : handles_) {
            const auto &handle = entry.second;
            const bool idleExpired = nowMs >= handle->lastUsedMs &&
                nowMs - handle->lastUsedMs >= limits_.idleTtlMs;
            const bool absoluteExpired = nowMs >= handle->createdMs &&
                nowMs - handle->createdMs >= limits_.absoluteTtlMs;
            if (idleExpired || absoluteExpired) victims.push_back(handle);
        }
        for (auto &handle : victims) {
            handle->state = abi::kStateExpired;
            removeHandleLocked(handle, abi::kExpired);
        }
    }

    std::shared_ptr<HandleRecord> lookupLocked(std::uint64_t token, const OwnerKey &owner,
                                               int &code, std::string &message) {
        const auto it = handles_.find(token);
        if (it == handles_.end()) {
            const auto tomb = tombstones_.find(token);
            if (tomb != tombstones_.end() && tomb->second.owner == owner) {
                code = tomb->second.code;
                if (code == abi::kExpired)
                    message = "search handle has expired";
                else
                    message = "search handle was released or invalidated";
            } else {
                code = abi::kInvalidToken;
                message = "unknown search handle";
            }
            return nullptr;
        }
        const auto &handle = it->second;
        if (!(handle->owner == owner)) {
            code = abi::kForbidden;
            message = "search handle belongs to another module";
            return nullptr;
        }
        code = abi::kOk;
        return handle;
    }

    // ---- operations -------------------------------------------------------
    int beginOp(const abi::Request &request, abi::Response &response,
                const OwnerKey &owner, bool unknown) {
        if (!request.spec || !request.space)
            return failResponse(response, abi::kInvalidArgument,
                                "begin requires spec and space");
        gs::SearchSpec spec;
        SpaceRequest space;
        int code = abi::kOk;
        std::string error;
        if (!parseSpec(*request.spec, spec, code, error) ||
            !parseSpace(*request.space, space, code, error))
            return failResponse(response, code, error);
        if (unknown && spec.alignment == gs::Alignment::Stride)
            return failResponse(response, abi::kInvalidQuery,
                                "unknown-value search does not accept Stride alignment");

        const std::uint64_t now = env_->nowMs();
        const std::uint64_t reserve = reservationFor(spec.limits.maxHits);

        std::lock_guard<std::mutex> lock(mu_);
        if (stopping_)
            return failResponse(response, abi::kSessionClosed, "host search runtime is stopped");
        sweepExpiredLocked(now);
        if (ownerHandlesCountLocked(owner) >= limits_.maxHandlesPerOwner)
            return failResponse(response, abi::kLimitExceeded,
                                "too many live search handles for this module");
        if (handles_.size() >= limits_.maxHandlesTotal)
            return failResponse(response, abi::kLimitExceeded,
                                "too many live host search handles");
        const std::uint64_t ownerUsed = ownerReservedLocked(owner);
        if (reserve > limits_.maxMemoryPerOwner || ownerUsed > limits_.maxMemoryPerOwner - reserve)
            return failResponse(response, abi::kLimitExceeded,
                                "host search memory budget exceeded for this module");
        if (reserve > limits_.maxMemoryTotal || memoryTotal_ > limits_.maxMemoryTotal - reserve)
            return failResponse(response, abi::kLimitExceeded,
                                "host search memory budget exceeded");

        auto handle = std::make_shared<HandleRecord>();
        auto job = std::make_shared<Job>();
        handle->token = nextTokenLocked();
        handle->owner = owner;
        handle->createdMs = now;
        handle->lastUsedMs = now;
        handle->state = abi::kStateQueued;
        handle->opSeq = 1;
        handle->maxHits = spec.limits.maxHits;
        handle->reserved = reserve;
        handle->jobActive = true;
        handle->activeCancel = std::make_shared<gs::CancellationToken>();

        job->handle = handle;
        job->token = handle->token;
        job->opSeq = handle->opSeq;
        job->kind = unknown ? JobKind::BeginUnknown : JobKind::Begin;
        job->space = std::move(space);
        job->spec = std::move(spec);
        job->cancel = handle->activeCancel;

        handles_.emplace(handle->token, handle);
        auto &stat = ownerStats_[owner];
        stat.handles += 1;
        stat.reserved += reserve;
        memoryTotal_ += reserve;
        queue_.push_back(std::move(job));
        cv_.notify_one();

        response.status = abi::kOk;
        response.token = handle->token;
        response.state = abi::kStateQueued;
        response.generation = 0;
        return abi::kOk;
    }

    int refineOp(const abi::Request &request, abi::Response &response,
                 const OwnerKey &owner, bool change) {
        if (request.policy > 1)
            return failResponse(response, abi::kInvalidArgument, "unknown refine policy");
        const std::uint64_t now = env_->nowMs();

        std::lock_guard<std::mutex> lock(mu_);
        if (stopping_)
            return failResponse(response, abi::kSessionClosed, "host search runtime is stopped");
        sweepExpiredLocked(now);
        int code = abi::kOk;
        std::string message;
        auto handle = lookupLocked(request.token, owner, code, message);
        if (!handle) return failResponse(response, code, message);
        handle->lastUsedMs = now;
        if (handle->jobActive)
            return failResponse(response, abi::kBusy,
                                "search handle already has an operation in flight");
        if (!handle->session || handle->committedGeneration != request.generation)
            return failResponse(response, abi::kStaleGeneration,
                                "generation does not match the committed generation");

        // The condition's value type tags are checked loosely here (0..9);
        // M1 Session::refine validates them against the actual session type
        // and reports InvalidQuery asynchronously if they do not match.
        gs::Condition known;
        gs::ChangeCondition changed;
        if (change) {
            if (!request.change)
                return failResponse(response, abi::kInvalidArgument,
                                    "refine(change) requires a change condition");
            if (request.change->kind > 5)
                return failResponse(response, abi::kInvalidArgument, "unknown change condition");
            changed.kind = static_cast<gs::ChangeKind>(request.change->kind);
            if (request.change->has_first != 0) {
                gs::Value value;
                if (!decodeAbiValue(request.change->first, value, message))
                    return failResponse(response, abi::kInvalidArgument, message);
                changed.first = std::move(value);
            }
            if (request.change->has_second != 0) {
                gs::Value value;
                if (!decodeAbiValue(request.change->second, value, message))
                    return failResponse(response, abi::kInvalidArgument, message);
                changed.second = std::move(value);
            }
        } else {
            if (!request.condition)
                return failResponse(response, abi::kInvalidArgument,
                                    "refine requires a condition");
            if (request.condition->compare > 9)
                return failResponse(response, abi::kInvalidArgument, "unknown comparison");
            known.compare = static_cast<gs::Compare>(request.condition->compare);
            if (!decodeAbiValue(request.condition->first, known.first, message))
                return failResponse(response, abi::kInvalidArgument, message);
            if (request.condition->has_second != 0) {
                gs::Value value;
                if (!decodeAbiValue(request.condition->second, value, message))
                    return failResponse(response, abi::kInvalidArgument, message);
                known.second = std::move(value);
            }
        }

        auto cancel = std::make_shared<gs::CancellationToken>();
        auto job = std::make_shared<Job>();
        job->handle = handle;
        job->token = handle->token;
        job->opSeq = ++handle->opSeq;
        job->kind = change ? JobKind::RefineChange : JobKind::RefineKnown;
        job->condition = std::move(known);
        job->change = std::move(changed);
        job->policy = static_cast<gs::RefinePolicy>(request.policy);
        job->expectedGeneration = request.generation;
        job->cancel = cancel;

        handle->jobActive = true;
        handle->activeCancel = cancel;
        handle->state = abi::kStateQueued;
        handle->lastErrorCode = 0;
        handle->lastError.clear();
        queue_.push_back(std::move(job));
        cv_.notify_one();

        response.status = abi::kOk;
        response.token = handle->token;
        response.state = abi::kStateQueued;
        response.generation = handle->committedGeneration;
        return abi::kOk;
    }

    int summaryOp(const abi::Request &request, abi::Response &response, const OwnerKey &owner) {
        const std::uint64_t now = env_->nowMs();
        std::lock_guard<std::mutex> lock(mu_);
        if (stopping_)
            return failResponse(response, abi::kSessionClosed, "host search runtime is stopped");
        sweepExpiredLocked(now);
        int code = abi::kOk;
        std::string message;
        auto handle = lookupLocked(request.token, owner, code, message);
        if (!handle) return failResponse(response, code, message);
        handle->lastUsedMs = now;

        response.status = abi::kOk;
        response.token = handle->token;
        response.state = handle->state;
        response.generation = handle->committedGeneration;
        response.error_code = static_cast<std::uint32_t>(handle->lastErrorCode);
        setMessage(response, handle->lastError);
        if (handle->published) encodeSummary(handle->published->summary, response.summary);
        return abi::kOk;
    }

    int pageOp(const abi::Request &request, abi::Response &response, const OwnerKey &owner) {
        const std::uint64_t now = env_->nowMs();
        std::shared_ptr<const gs::Snapshot> snapshot;
        std::uint32_t generation = 0;
        std::uint32_t state = 0;
        std::uint64_t token = 0;
        {
            std::lock_guard<std::mutex> lock(mu_);
            if (stopping_)
                return failResponse(response, abi::kSessionClosed,
                                    "host search runtime is stopped");
            sweepExpiredLocked(now);
            int code = abi::kOk;
            std::string message;
            auto handle = lookupLocked(request.token, owner, code, message);
            if (!handle) return failResponse(response, code, message);
            handle->lastUsedMs = now;
            if (handle->committedGeneration != request.generation)
                return failResponse(response, abi::kStaleGeneration,
                                    "generation does not match the committed generation");
            if (request.count > gs::kMaxPageSize)
                return failResponse(response, abi::kInvalidQuery,
                                    "page size exceeds hard limit");
            if (request.offset > 0xFFFFFFFFull)
                return failResponse(response, abi::kInvalidQuery, "page offset is out of range");
            if (request.count > 0 && !request.hits)
                return failResponse(response, abi::kInvalidArgument,
                                    "page requires an output buffer");
            snapshot = handle->published;
            generation = handle->committedGeneration;
            state = handle->state;
            token = handle->token;
        }

        response.status = abi::kOk;
        response.state = state;
        response.token = token;
        response.generation = generation;
        response.page_generation = generation;
        response.page_offset = static_cast<std::uint32_t>(request.offset);
        response.page_total = snapshot ? static_cast<std::uint32_t>(snapshot->hits.size()) : 0;
        response.hit_count = 0;
        if (!snapshot || request.count == 0) return abi::kOk;

        const std::size_t capacity = std::min<std::size_t>(request.count, request.hit_capacity);
        if (capacity == 0) return abi::kOk;
        const std::size_t total = snapshot->hits.size();
        const std::size_t offset = static_cast<std::size_t>(request.offset);
        if (offset >= total) return abi::kOk;
        const std::size_t finish = std::min(total, offset + capacity);
        for (std::size_t i = offset; i < finish; ++i)
            encodeHit(snapshot->hits[i], request.hits[i - offset]);
        response.hit_count = static_cast<std::uint32_t>(finish - offset);
        return abi::kOk;
    }

    int cancelOp(const abi::Request &request, abi::Response &response, const OwnerKey &owner) {
        const std::uint64_t now = env_->nowMs();
        std::lock_guard<std::mutex> lock(mu_);
        if (stopping_)
            return failResponse(response, abi::kSessionClosed, "host search runtime is stopped");
        sweepExpiredLocked(now);
        int code = abi::kOk;
        std::string message;
        auto handle = lookupLocked(request.token, owner, code, message);
        if (!handle) return failResponse(response, code, message);
        handle->lastUsedMs = now;
        if (handle->jobActive && handle->activeCancel) handle->activeCancel->cancel();
        if (handle->jobActive && handle->state == abi::kStateQueued) {
            // The worker has not started the job yet.  Report cancellation now;
            // when the worker pops the job it sees the flag and finalizes it.
            handle->state = abi::kStateCancelled;
            handle->lastErrorCode = abi::kSearchCancelled;
            handle->lastError = "search was cancelled";
        }
        response.status = abi::kOk;
        response.token = handle->token;
        response.state = handle->state;
        response.generation = handle->committedGeneration;
        response.error_code = static_cast<std::uint32_t>(handle->lastErrorCode);
        setMessage(response, handle->lastError);
        if (handle->published) encodeSummary(handle->published->summary, response.summary);
        cv_.notify_all();
        return abi::kOk;
    }

    int releaseOp(const abi::Request &request, abi::Response &response, const OwnerKey &owner) {
        const std::uint64_t now = env_->nowMs();
        std::lock_guard<std::mutex> lock(mu_);
        if (stopping_)
            return failResponse(response, abi::kSessionClosed, "host search runtime is stopped");
        sweepExpiredLocked(now);
        int code = abi::kOk;
        std::string message;
        auto handle = lookupLocked(request.token, owner, code, message);
        if (!handle) return failResponse(response, code, message);
        const std::uint32_t generation = handle->committedGeneration;
        const std::uint64_t token = handle->token;
        handle->state = abi::kStateReleased;
        removeHandleLocked(handle, abi::kInvalidToken);
        cv_.notify_all();
        response.status = abi::kOk;
        response.token = token;
        response.state = abi::kStateReleased;
        response.generation = generation;
        return abi::kOk;
    }

    // ---- worker -----------------------------------------------------------
    Outcome execute(const Job &job, std::unique_ptr<gs::Session> &session) {
        Outcome out;
        if (job.kind == JobKind::Begin || job.kind == JobKind::BeginUnknown) {
            auto space = env_->buildSpace(job.space);
            if (!space) {
                auto error = std::move(space).error();
                out.errorCode = static_cast<std::uint32_t>(error.code);
                out.error = error.message;
                out.state = abi::kStateFailed;
                return out;
            }
            const bool unknown = job.kind == JobKind::BeginUnknown;
            auto created = unknown
                ? gs::detail::beginUnknownWithBackend(std::move(space).value(), job.spec.type,
                                                       job.spec.alignment, job.spec.limits,
                                                       env_->backend(), *job.cancel)
                : gs::detail::beginWithBackend(std::move(space).value(), job.spec,
                                               env_->backend(), *job.cancel);
            if (!created) {
                auto error = std::move(created).error();
                out.errorCode = static_cast<std::uint32_t>(error.code);
                out.error = error.message;
                out.state = static_cast<int>(error.code) == abi::kSearchCancelled
                    ? abi::kStateCancelled : abi::kStateFailed;
                return out;
            }
            out.session = std::make_unique<gs::Session>(std::move(created).value());
        } else {
            if (!session) {
                out.errorCode = abi::kSessionClosed;
                out.error = "search session is missing";
                out.state = abi::kStateFailed;
                return out;
            }
            gs::ResultValue<gs::SearchSummary> refined = job.kind == JobKind::RefineKnown
                ? session->refine(job.condition, job.policy, *job.cancel)
                : session->refine(job.change, job.policy, *job.cancel);
            if (!refined) {
                auto error = std::move(refined).error();
                out.errorCode = static_cast<std::uint32_t>(error.code);
                out.error = error.message;
                out.state = static_cast<int>(error.code) == abi::kSearchCancelled
                    ? abi::kStateCancelled : abi::kStateFailed;
                return out;
            }
            out.session = std::move(session);
        }

        auto snapshot = out.session->snapshot();
        if (!snapshot) {
            auto error = std::move(snapshot).error();
            out.errorCode = static_cast<std::uint32_t>(error.code);
            out.error = error.message;
            out.state = abi::kStateFailed;
            return out;
        }
        out.snapshot = std::make_shared<const gs::Snapshot>(std::move(snapshot).value());
        out.ok = true;
        out.state = out.snapshot->summary.stopReason == gs::StopReason::Cancelled
            ? abi::kStateCancelled : abi::kStateReady;
        if (out.state == abi::kStateCancelled) {
            out.errorCode = abi::kSearchCancelled;
            out.error = "search was cancelled";
        }
        return out;
    }

    void workerLoop() {
        for (;;) {
            std::shared_ptr<Job> job;
            std::unique_ptr<gs::Session> session;
            {
                std::unique_lock<std::mutex> lock(mu_);
                cv_.wait(lock, [this] { return stopping_ || !queue_.empty(); });
                if (queue_.empty()) {
                    if (stopping_) return;
                    continue;
                }
                job = std::move(queue_.front());
                queue_.pop_front();
                auto &handle = *job->handle;
                if (handle.removed) {
                    handle.jobActive = false;
                    handle.inWorker = false;
                    handle.activeCancel.reset();
                    releaseResourcesLocked(job->handle);
                    continue;
                }
                if (job->cancel->cancelled()) {
                    handle.jobActive = false;
                    handle.activeCancel.reset();
                    handle.state = abi::kStateCancelled;
                    handle.lastErrorCode = abi::kSearchCancelled;
                    handle.lastError = "search was cancelled";
                    continue;
                }
                handle.inWorker = true;
                handle.state = abi::kStateRunning;
                if (job->kind != JobKind::Begin && job->kind != JobKind::BeginUnknown) {
                    session = std::move(handle.session);
                    if (!session) {
                        handle.jobActive = false;
                        handle.inWorker = false;
                        handle.activeCancel.reset();
                        handle.state = abi::kStateFailed;
                        handle.lastErrorCode = abi::kSessionClosed;
                        handle.lastError = "search session is missing";
                        continue;
                    }
                }
            }

            Outcome out;
            try {
                out = execute(*job, session);
            } catch (const std::bad_alloc &) {
                out.ok = false;
                out.errorCode = abi::kOutOfMemory;
                out.error = "host search worker is out of memory";
                out.state = abi::kStateFailed;
            } catch (...) {
                out.ok = false;
                out.errorCode = abi::kInternal;
                out.error = "host search worker failed";
                out.state = abi::kStateFailed;
            }

            std::lock_guard<std::mutex> lock(mu_);
            auto &handle = *job->handle;
            handle.jobActive = false;
            handle.inWorker = false;
            handle.activeCancel.reset();
            if (handle.removed) {
                // releaseResourcesLocked also frees anything execute produced.
                releaseResourcesLocked(job->handle);
                continue;
            }
            if (out.session) {
                handle.session = std::move(out.session);
            } else if (session) {
                // Refine failed before handing its session to the outcome; the
                // session is still at the last committed generation.
                handle.session = std::move(session);
            }
            if (out.ok) {
                handle.published = std::move(out.snapshot);
                if (handle.published)
                    handle.committedGeneration = handle.published->generation;
                handle.state = out.state;
                handle.lastErrorCode = static_cast<int>(out.errorCode);
                handle.lastError = std::move(out.error);
            } else {
                handle.state = out.state == abi::kStateReady ? abi::kStateFailed : out.state;
                handle.lastErrorCode = static_cast<int>(out.errorCode);
                handle.lastError = std::move(out.error);
            }
        }
    }

    void sweeperLoop() {
        // Separate condition variable: queue notifications (notify_one) must
        // never be consumed by the TTL sweeper while the worker sleeps.
        std::unique_lock<std::mutex> lock(mu_);
        const std::uint64_t interval = std::max<std::uint64_t>(10, limits_.sweepIntervalMs);
        for (;;) {
            sweeperCv_.wait_for(lock, std::chrono::milliseconds(interval),
                                [this] { return stopping_; });
            if (stopping_) return;
            sweepExpiredLocked(env_->nowMs());
        }
    }

    Environment *env_;
    bool ownsEnv_;
    ManagerLimits limits_;
    std::mutex mu_;
    std::condition_variable cv_;
    std::condition_variable sweeperCv_;
    std::thread worker_;
    std::thread sweeper_;
    bool stopping_ = false;
    std::unordered_map<std::uint64_t, std::shared_ptr<HandleRecord>> handles_;
    std::deque<std::shared_ptr<Job>> queue_;
    std::map<OwnerKey, OwnerStat> ownerStats_;
    std::unordered_map<std::uint64_t, Tombstone> tombstones_;
    std::deque<std::uint64_t> tombstoneOrder_;
    std::uint64_t memoryTotal_ = 0;
    std::uint64_t tokenState_ = 0;
};

// ---------------------------------------------------------------------------
// Process-wide instance and loader hooks.

namespace {

std::mutex gInstanceMutex;
// shared_ptr so an in-flight call/revoke keeps the manager alive while
// ggtool_host_shutdown() removes the global instance and tears it down.
std::shared_ptr<HostSearchManager> gInstance;
#ifdef GGHOST_TESTING
Environment *gTestEnvironment = nullptr;
ManagerLimits gTestLimits;
bool gTestLimitsSet = false;
#endif

std::shared_ptr<HostSearchManager> managerInstance() {
    std::lock_guard<std::mutex> lock(gInstanceMutex);
    if (!gInstance) {
        Environment *env = nullptr;
        ManagerLimits limits = defaultManagerLimits();
#ifdef GGHOST_TESTING
        env = gTestEnvironment;
        if (gTestLimitsSet) limits = gTestLimits;
#else
        env = createProductionEnvironment();
#endif
        if (!env) return nullptr;
        bool owns = true;
#ifdef GGHOST_TESTING
        owns = false;
#endif
        gInstance = std::shared_ptr<HostSearchManager>(new HostSearchManager(env, owns, limits));
    }
    return gInstance;
}

// Returns the current manager without creating one.  Lifecycle hooks (revoke,
// clear) must stay cheap and side-effect-free when no search was ever started.
std::shared_ptr<HostSearchManager> existingManager() {
    std::lock_guard<std::mutex> lock(gInstanceMutex);
    return gInstance;
}

} // namespace

} // namespace gghost

// ---------------------------------------------------------------------------
// C hooks used by inject_runtime.c and host_* entry points.

extern "C" GGHOST_EXPORT void ggtool_host_scope_enter(const char *module_path,
                                                       std::uint64_t load_id) {
    auto &scope = gghost::threadOwnerScope();
    if (!module_path || !*module_path) {
        scope.active = false;
        scope.path.clear();
        scope.loadId = 0;
        return;
    }
    scope.active = true;
    scope.path = module_path;
    scope.loadId = load_id;
}

extern "C" GGHOST_EXPORT void ggtool_host_scope_leave(void) {
    auto &scope = gghost::threadOwnerScope();
    scope.active = false;
    scope.path.clear();
    scope.loadId = 0;
}

extern "C" GGHOST_EXPORT void ggtool_host_revoke_owner(const char *module_path,
                                                        std::uint64_t load_id) {
    if (!module_path) return;
    gghost::OwnerKey owner{std::string(module_path), load_id};
    // Do not lazily create the manager: this is called from lifecycle paths
    // (e.g. overlay OFF) that may never have used a search handle.
    std::shared_ptr<gghost::HostSearchManager> manager = gghost::existingManager();
    if (manager) manager->revokeOwner(owner);
}

extern "C" GGHOST_EXPORT void ggtool_host_clear_all(void) {
    std::shared_ptr<gghost::HostSearchManager> manager = gghost::existingManager();
    if (manager) manager->clearAll();
}

extern "C" GGHOST_EXPORT void ggtool_host_shutdown(void) {
    std::shared_ptr<gghost::HostSearchManager> manager;
    {
        std::lock_guard<std::mutex> lock(gghost::gInstanceMutex);
        manager = std::move(gghost::gInstance);
        gghost::gInstance.reset();
    }
    // In-flight callers hold their own shared_ptr, so the object (and its
    // threads) stay alive until they return; shutdown() only joins the manager
    // threads.  Manager code never takes gInstanceMutex.
    if (manager) {
        manager->shutdown();
        manager.reset();
    }
}

extern "C" GGHOST_EXPORT int ggtool_host_call_v1(const ggtool::host::abi::Request *request,
                                                  ggtool::host::abi::Response *response) {
    if (!request || !response) return ggtool::host::abi::kInvalidArgument;
    if (response->struct_size != sizeof(ggtool::host::abi::Response) ||
        response->abi_version != ggtool::host::abi::kAbiVersion)
        return ggtool::host::abi::kInvalidArgument;
    // Hold a reference for the whole call so a concurrent shutdown cannot
    // destroy the manager under us.
    std::shared_ptr<gghost::HostSearchManager> manager = gghost::managerInstance();
    if (!manager) {
        std::memset(response, 0, sizeof(*response));
        response->struct_size = sizeof(ggtool::host::abi::Response);
        response->abi_version = ggtool::host::abi::kAbiVersion;
        response->status = ggtool::host::abi::kHostUnavailable;
        std::snprintf(response->message, sizeof(response->message),
                      "GGTool host search runtime is not loaded");
        return response->status;
    }
    return manager->call(*request, *response);
}

// ---------------------------------------------------------------------------
// Test-only hooks (never compiled into the shipped runtime).

#ifdef GGHOST_TESTING
namespace gghost {
namespace testing {

void reset(Environment *env, const ManagerLimits &limits) {
    std::shared_ptr<HostSearchManager> old;
    {
        std::lock_guard<std::mutex> lock(gInstanceMutex);
        old = std::move(gInstance);
        gInstance.reset();
        gTestEnvironment = env;
        gTestLimits = limits;
        gTestLimitsSet = env != nullptr;
    }
    if (old) {
        old->shutdown();
        old.reset();
    }
}

void sweep() {
    std::shared_ptr<HostSearchManager> manager = managerInstance();
    if (manager) manager->sweepNow();
}

Stats stats() {
    std::shared_ptr<HostSearchManager> manager = managerInstance();
    return manager ? manager->stats() : Stats{};
}

void shutdown() {
    std::shared_ptr<HostSearchManager> old;
    {
        std::lock_guard<std::mutex> lock(gInstanceMutex);
        old = std::move(gInstance);
        gInstance.reset();
        gTestEnvironment = nullptr;
        gTestLimitsSet = false;
    }
    if (old) {
        old->shutdown();
        old.reset();
    }
}

bool exists() {
    std::lock_guard<std::mutex> lock(gInstanceMutex);
    return gInstance != nullptr;
}

} // namespace testing
} // namespace gghost
#endif // GGHOST_TESTING
