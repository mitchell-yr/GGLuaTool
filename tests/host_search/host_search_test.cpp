// Host tests for the runtime's HostSearchManager (app/src/main/cpp/host_search.cpp).
//
// These run on the desktop against a synthetic ggtool::search::detail::Backend
// and clock.  They exercise the real manager, its real worker/sweeper threads,
// the real plain-C ABI and the module-facing gghost.h wrapper.  Only the
// Android memory backend / SearchSpace constructors are replaced.

#define GGHOST_HOST_TEST_CLIENT 1
#include "gghost.h"
#include "host_search.h"
#include "host_search_internal.h"

#include <algorithm>
#include <atomic>
#include <cerrno>
#include <chrono>
#include <condition_variable>
#include <cstdint>
#include <cstring>
#include <iostream>
#include <memory>
#include <mutex>
#include <stdexcept>
#include <string>
#include <thread>
#include <vector>

namespace host = ggtool::host;
namespace gs = ggtool::search;
namespace abi = ggtool::host::abi;

namespace {

#define CHECK(x) do { if (!(x)) throw std::runtime_error( \
    std::string("CHECK failed, line ") + std::to_string(__LINE__) + ": " #x); } while (0)

struct Area {
    std::unique_ptr<unsigned char[]> storage;
    std::size_t size = 0;
    gs::Region region;
};

class TestBackend final : public gs::detail::Backend {
public:
    std::vector<std::unique_ptr<Area>> areas;
    std::atomic<bool> holdReads{false};
    std::atomic<bool> readEntered{false};
    std::mutex gateMu;
    std::condition_variable gateCv;
    std::atomic<std::uint64_t> nowUs{1000000};
    std::string moduleName = "fixture.so";

    Area &add(std::size_t size) {
        auto area = std::make_unique<Area>();
        area->storage = std::make_unique<unsigned char[]>(size);
        std::memset(area->storage.get(), 0, size);
        area->size = size;
        area->region = gs::Region{};
        area->region.start = reinterpret_cast<std::uintptr_t>(area->storage.get());
        area->region.end = area->region.start + size;
        area->region.permissions = "rw-p";
        area->region.path = moduleName;
        area->region.inode = 1;
        area->region.kind = gs::RegionKind::Writable;
        area->region.id = static_cast<std::uint32_t>(areas.size());
        areas.push_back(std::move(area));
        return *areas.back();
    }

    std::vector<gs::Region> regions() {
        std::vector<gs::Region> out;
        for (const auto &area : areas) {
            gs::Region region = area->region;
            region.id = static_cast<std::uint32_t>(out.size());
            out.push_back(std::move(region));
        }
        return out;
    }

    bool ready(std::string &) override { return true; }

    bool snapshot(std::vector<gs::Region> &out, std::string &) override {
        out = regions();
        return true;
    }

    gs::detail::ReadResult read(std::uintptr_t address, void *output, std::size_t length) override {
        if (holdReads.load(std::memory_order_acquire)) {
            std::unique_lock<std::mutex> lock(gateMu);
            if (holdReads.load(std::memory_order_acquire)) {
                readEntered.store(true, std::memory_order_release);
                gateCv.notify_all();
                gateCv.wait(lock, [this] { return !holdReads.load(std::memory_order_acquire); });
            }
        }
        for (const auto &area : areas) {
            const auto &region = area->region;
            if (address >= region.start && address < region.end && length <= region.end - address) {
                std::memcpy(output, reinterpret_cast<const void *>(address), length);
                return gs::detail::ReadResult{length, 0};
            }
        }
        return gs::detail::ReadResult{0, EIO};
    }

    std::uint64_t nowMicros() override { return nowUs.load(std::memory_order_relaxed); }

    void blockReads() {
        std::lock_guard<std::mutex> lock(gateMu);
        readEntered.store(false, std::memory_order_release);
        holdReads.store(true, std::memory_order_release);
    }

    void allowReads() {
        std::lock_guard<std::mutex> lock(gateMu);
        holdReads.store(false, std::memory_order_release);
        gateCv.notify_all();
    }

    void waitReadEntered() {
        std::unique_lock<std::mutex> lock(gateMu);
        if (!gateCv.wait_for(lock, std::chrono::seconds(5), [this] {
                return readEntered.load(std::memory_order_acquire);
            }))
            throw std::runtime_error("the search worker never reached the backend read; begin may have blocked");
    }
};

class TestEnv final : public gghost::Environment {
public:
    explicit TestEnv(TestBackend *backend) : testBackend_(backend) {}

    gs::ResultValue<gs::SearchSpace> buildSpace(const gghost::SpaceRequest &request) override {
        if (request.kind == abi::kSpaceModuleNamed && request.moduleName != testBackend_->moduleName)
            return gs::makeError(gs::Code::NotFound, "fixture module not found");
        auto space = gs::SearchSpace::fromRegions(testBackend_->regions());
        if (request.includeReadOnly) space.includeReadOnly();
        if (request.excludeMask) space.exclude(request.excludeMask);
        for (const auto &range : request.excludeRanges)
            space.excludeRange(static_cast<std::uintptr_t>(range.begin),
                               static_cast<std::uintptr_t>(range.end));
        if (space.empty()) return gs::makeError(gs::Code::InvalidScope, "search space is empty");
        return space;
    }

    gs::detail::Backend &backend() override { return *testBackend_; }
    std::uint64_t nowMs() override { return clockMs.load(std::memory_order_relaxed); }

    std::atomic<std::uint64_t> clockMs{1000};
    TestBackend *testBackend_;
};

struct Fixture {
    TestBackend backend;
    TestEnv env{&backend};

    explicit Fixture(const gghost::ManagerLimits &limits = gghost::defaultManagerLimits()) {
        gghost::testing::reset(&env, limits);
    }
    ~Fixture() {
        backend.allowReads();
        gghost::testing::shutdown();
    }
    Fixture(const Fixture &) = delete;
    Fixture &operator=(const Fixture &) = delete;

    host::SpaceSpec space() const { return host::SpaceSpec::moduleNamed("fixture.so"); }
};

void putU32(Area &area, std::size_t offset, std::uint32_t value) {
    std::memcpy(area.storage.get() + offset, &value, sizeof(value));
}

gs::SearchSpec specU32(std::uint32_t value, std::size_t maxHits = 64) {
    gs::SearchSpec spec;
    spec.type = gs::ValueType::U32;
    spec.condition.compare = gs::Compare::Eq;
    spec.condition.first = gs::Value(value);
    spec.alignment = gs::Alignment::Byte;
    spec.stride = 1;
    spec.limits.maxHits = maxHits;
    return spec;
}

gs::Condition eqU32(std::uint32_t value) {
    gs::Condition condition;
    condition.compare = gs::Compare::Eq;
    condition.first = gs::Value(value);
    return condition;
}

struct Scope {
    Scope(const char *path, std::uint64_t loadId) { ggtool_host_scope_enter(path, loadId); }
    ~Scope() { ggtool_host_scope_leave(); }
    Scope(const Scope &) = delete;
    Scope &operator=(const Scope &) = delete;
};

host::Summary settle(const host::Handle &handle) {
    for (int i = 0; i < 10000; ++i) {
        auto result = handle.summary();
        if (!result) throw std::runtime_error("summary failed: " + result.error().message);
        const auto state = result.value().state;
        if (state != host::State::Queued && state != host::State::Running)
            return result.value();
        std::this_thread::sleep_for(std::chrono::milliseconds(1));
    }
    throw std::runtime_error("timed out waiting for an asynchronous handle operation");
}

void waitStatsZero() {
    for (int i = 0; i < 5000; ++i) {
        const auto stats = gghost::testing::stats();
        if (stats.handles == 0 && stats.queued == 0 && stats.activeJobs == 0 &&
            stats.memoryUsed == 0 && stats.owners == 0)
            return;
        std::this_thread::sleep_for(std::chrono::milliseconds(1));
    }
    const auto stats = gghost::testing::stats();
    throw std::runtime_error("manager resources did not return to zero: handles=" +
        std::to_string(stats.handles) + " queued=" + std::to_string(stats.queued) +
        " jobs=" + std::to_string(stats.activeJobs) + " memory=" + std::to_string(stats.memoryUsed) +
        " owners=" + std::to_string(stats.owners));
}

// ---------------------------------------------------------------------------

void testAsyncBeginRefinePageRelease() {
    Fixture f;
    Area &area = f.backend.add(4096);
    putU32(area, 0, 0x11223344u);
    putU32(area, 16, 0x11223344u);
    Scope scope("/fixture/a.so", 1);

    f.backend.blockReads();
    auto started = host::beginKnown(f.space(), specU32(0x11223344u));
    CHECK(started);
    const host::Handle handle = started.value();
    CHECK(handle.token() != 0);

    // beginKnown returned even though the worker is blocked inside read().
    f.backend.waitReadEntered();
    auto running = handle.summary();
    CHECK(running);
    CHECK(running.value().state == host::State::Running);
    CHECK(running.value().generation == 0);
    auto earlyPage = handle.page(0, 0, 16);
    CHECK(earlyPage);
    CHECK(earlyPage.value().total == 0);
    CHECK(earlyPage.value().hits.empty());
    auto busy = handle.refineKnown(0, eqU32(1));
    CHECK(!busy);
    CHECK(busy.error().code == host::Code::Busy);

    f.backend.allowReads();
    auto ready = settle(handle);
    CHECK(ready.state == host::State::Ready);
    CHECK(ready.generation == 1);
    CHECK(ready.search.currentCount == 2);
    CHECK(ready.search.completeness == gs::Completeness::Complete);
    CHECK(ready.search.moreMatches == gs::MoreMatches::No);

    auto page = handle.page(1, 0, 10);
    CHECK(page);
    CHECK(page.value().generation == 1);
    CHECK(page.value().total == 2);
    CHECK(page.value().hits.size() == 2);
    CHECK(page.value().hits[0].address == area.region.start + 0);
    CHECK(page.value().hits[1].address == area.region.start + 16);
    CHECK(std::get<std::uint32_t>(page.value().hits[0].value) == 0x11223344u);
    CHECK(page.value().hits[0].type == gs::ValueType::U32);
    CHECK(!page.value().hits[0].previousValue.has_value());

    auto offsetPage = handle.page(1, 1, 1);
    CHECK(offsetPage);
    CHECK(offsetPage.value().offset == 1);
    CHECK(offsetPage.value().total == 2);
    CHECK(offsetPage.value().hits.size() == 1);
    CHECK(offsetPage.value().hits[0].address == area.region.start + 16);

    auto stalePage = handle.page(0, 0, 10);
    CHECK(!stalePage);
    CHECK(stalePage.error().code == host::Code::StaleGeneration);
    auto staleRefine = handle.refineKnown(0, eqU32(1));
    CHECK(!staleRefine);
    CHECK(staleRefine.error().code == host::Code::StaleGeneration);

    // Cross-event refine: keep the token, come back in a later invocation.
    putU32(area, 16, 0x55667788u);
    auto queued = handle.refineKnown(1, eqU32(0x55667788u));
    CHECK(queued);
    CHECK(queued.value().state == host::State::Queued);
    CHECK(queued.value().generation == 1);   // old committed generation until commit
    auto refined = settle(handle);
    CHECK(refined.state == host::State::Ready);
    CHECK(refined.generation == 2);
    CHECK(refined.search.currentCount == 1);

    auto refinedPage = handle.page(2, 0, 10);
    CHECK(refinedPage);
    CHECK(refinedPage.value().hits.size() == 1);
    CHECK(refinedPage.value().hits[0].address == area.region.start + 16);
    CHECK(std::get<std::uint32_t>(refinedPage.value().hits[0].value) == 0x55667788u);
    CHECK(refinedPage.value().hits[0].previousValue.has_value());
    CHECK(std::get<std::uint32_t>(*refinedPage.value().hits[0].previousValue) == 0x11223344u);

    auto released = handle.release();
    CHECK(released);
    CHECK(released.value().state == host::State::Released);
    auto gone = handle.summary();
    CHECK(!gone);
    CHECK(gone.error().code == host::Code::InvalidToken);
    waitStatsZero();
}

void testOwnerAndAbiMisuse() {
    Fixture f;
    Area &area = f.backend.add(256);
    putU32(area, 8, 0x01020304u);
    Scope owner("/fixture/a.so", 11);

    auto started = host::beginKnown(f.space(), specU32(0x01020304u));
    CHECK(started);
    const host::Handle handle = started.value();
    CHECK(settle(handle).state == host::State::Ready);

    // No invocation scope (e.g. a module-created thread) cannot use handles.
    ggtool_host_scope_leave();
    auto noScope = handle.summary();
    CHECK(!noScope);
    CHECK(noScope.error().code == host::Code::Forbidden);

    // Another module load cannot use A's token, even though the token value
    // is a process-wide identifier.
    ggtool_host_scope_enter("/fixture/b.so", 12);
    auto foreign = handle.summary();
    CHECK(!foreign);
    CHECK(foreign.error().code == host::Code::Forbidden);
    auto foreignPage = handle.page(1, 0, 10);
    CHECK(!foreignPage);
    CHECK(foreignPage.error().code == host::Code::Forbidden);
    auto foreignCancel = handle.cancel();
    CHECK(!foreignCancel);
    CHECK(foreignCancel.error().code == host::Code::Forbidden);
    auto foreignRelease = handle.release();
    CHECK(!foreignRelease);
    CHECK(foreignRelease.error().code == host::Code::Forbidden);

    ggtool_host_scope_enter("/fixture/a.so", 11);
    auto stillThere = handle.summary();
    CHECK(stillThere && stillThere.value().state == host::State::Ready);

    host::Handle unknown(0xDEADBEEFull);
    auto unknownSummary = unknown.summary();
    CHECK(!unknownSummary);
    CHECK(unknownSummary.error().code == host::Code::InvalidToken);

    // Direct plain-C ABI: malformed request/response structs are rejected.
    abi::Request request{};
    request.abi_version = abi::kAbiVersion;
    request.struct_size = sizeof(request) - 1;
    abi::Response response{};
    response.struct_size = sizeof(response);
    response.abi_version = abi::kAbiVersion;
    CHECK(ggtool_host_call_v1(&request, &response) == abi::kInvalidArgument);

    request = abi::Request{};
    request.struct_size = sizeof(request);
    request.abi_version = abi::kAbiVersion;
    request.op = 9999;
    response = abi::Response{};
    response.struct_size = sizeof(response);
    response.abi_version = abi::kAbiVersion;
    CHECK(ggtool_host_call_v1(&request, &response) == abi::kInvalidArgument);
    CHECK(response.status == abi::kInvalidArgument);

    auto released = handle.release();
    CHECK(released);
    waitStatsZero();
}

void testTtlIdleAndAbsolute() {
    gghost::ManagerLimits limits;
    limits.idleTtlMs = 1000;
    limits.absoluteTtlMs = 5000;
    limits.sweepIntervalMs = 100000; // only the explicit test sweep runs
    Fixture f(limits);
    Area &area = f.backend.add(256);
    putU32(area, 0, 0x33445566u);
    Scope scope("/fixture/ttl.so", 21);

    f.env.clockMs.store(1000);
    auto first = host::beginKnown(f.space(), specU32(0x33445566u));
    CHECK(first);
    const host::Handle idle = first.value();
    CHECK(settle(idle).state == host::State::Ready);

    f.env.clockMs.store(1900);
    CHECK(idle.summary());                 // refreshes lastUsed to 1900
    f.env.clockMs.store(2800);
    CHECK(idle.summary());                 // refreshes lastUsed to 2800
    f.env.clockMs.store(3700);             // 900 ms since last use (< 1000)
    CHECK(idle.summary());
    f.env.clockMs.store(4800);             // 1100 ms since last use
    gghost::testing::sweep();
    auto expired = idle.summary();
    CHECK(!expired);
    CHECK(expired.error().code == host::Code::Expired);
    CHECK(gghost::testing::stats().handles == 0);
    CHECK(gghost::testing::stats().memoryUsed == 0);

    f.env.clockMs.store(5000);
    auto second = host::beginKnown(f.space(), specU32(0x33445566u));
    CHECK(second);
    const host::Handle absolute = second.value();
    CHECK(settle(absolute).state == host::State::Ready);  // created = 5000
    for (int i = 0; i < 5; ++i) {
        f.env.clockMs.store(f.env.clockMs.load() + 900);
        CHECK(absolute.summary());          // keeps idle TTL fresh, bumps lastUsed
    }
    // clock = 9500; absolute TTL expires at 10000 while idle TTL (900 ms)
    // is still fresh.  Move to 10100: idle 600 ms, absolute 5100 ms.
    f.env.clockMs.store(10100);
    gghost::testing::sweep();
    auto absoluteExpired = absolute.summary();
    CHECK(!absoluteExpired);
    CHECK(absoluteExpired.error().code == host::Code::Expired);
    waitStatsZero();
}

void testPerOwnerAndGlobalCountLimits() {
    gghost::ManagerLimits limits;
    limits.maxHandlesPerOwner = 1;
    limits.maxHandlesTotal = 2;
    limits.idleTtlMs = 1000000;
    limits.absoluteTtlMs = 1000000;
    Fixture f(limits);
    Area &area = f.backend.add(256);
    putU32(area, 0, 0x0A0B0C0Du);

    ggtool_host_scope_enter("/fixture/limit-a.so", 31);
    auto a1 = host::beginKnown(f.space(), specU32(0x0A0B0C0Du));
    CHECK(a1);
    CHECK(settle(a1.value()).state == host::State::Ready);
    auto a2 = host::beginKnown(f.space(), specU32(0x0A0B0C0Du));
    CHECK(!a2);
    CHECK(a2.error().code == host::Code::LimitExceeded);

    ggtool_host_scope_enter("/fixture/limit-b.so", 32);
    auto b1 = host::beginKnown(f.space(), specU32(0x0A0B0C0Du));
    CHECK(b1);
    CHECK(settle(b1.value()).state == host::State::Ready);
    ggtool_host_scope_enter("/fixture/limit-c.so", 33);
    auto c1 = host::beginKnown(f.space(), specU32(0x0A0B0C0Du));
    CHECK(!c1);
    CHECK(c1.error().code == host::Code::LimitExceeded);

    // Releasing A's handle frees its per-owner slot without disturbing B.
    ggtool_host_scope_enter("/fixture/limit-a.so", 31);
    CHECK(a1.value().release());
    auto a3 = host::beginKnown(f.space(), specU32(0x0A0B0C0Du));
    CHECK(a3);
    CHECK(settle(a3.value()).state == host::State::Ready);
    ggtool_host_scope_leave();
    ggtool_host_scope_enter("/fixture/limit-b.so", 32);
    CHECK(b1.value().summary());
    CHECK(b1.value().release());
    ggtool_host_scope_enter("/fixture/limit-a.so", 31);
    CHECK(a3.value().release());
    waitStatsZero();
}

void testMemoryLimits() {
    gghost::ManagerLimits limits;
    limits.maxMemoryPerOwner = 120000;
    limits.maxMemoryTotal = 400000;
    limits.idleTtlMs = 1000000;
    limits.absoluteTtlMs = 1000000;
    Fixture f(limits);
    Area &area = f.backend.add(256);
    (void)area;
    Scope scope("/fixture/mem.so", 41);

    // A large maxHits must be rejected by the host budget before any worker
    // memory is allocated.  (The M1 per-search limit is independent.)
    auto tooBig = host::beginKnown(f.space(), specU32(0, 10000));
    CHECK(!tooBig);
    CHECK(tooBig.error().code == host::Code::LimitExceeded);

    auto small = host::beginKnown(f.space(), specU32(0, 64));
    CHECK(small);
    CHECK(settle(small.value()).state == host::State::Ready);
    // A second handle cannot fit in the remaining per-owner memory.
    auto second = host::beginKnown(f.space(), specU32(0, 64));
    CHECK(!second);
    CHECK(second.error().code == host::Code::LimitExceeded);

    CHECK(small.value().release());
    waitStatsZero();
    auto again = host::beginKnown(f.space(), specU32(0, 64));
    CHECK(again);
    CHECK(settle(again.value()).state == host::State::Ready);
    CHECK(again.value().release());
    waitStatsZero();
}

void testCancelRunningAndQueued() {
    Fixture f;
    const std::size_t size = 256 * 1024;
    Area &area = f.backend.add(size);
    for (std::size_t offset = 0; offset + 4 <= size; offset += 8)
        putU32(area, offset, 0xCAFEBABEu);
    Scope scope("/fixture/cancel.so", 51);

    f.backend.blockReads();
    auto started = host::beginKnown(f.space(), specU32(0xCAFEBABEu, 65536));
    CHECK(started);
    const host::Handle running = started.value();
    f.backend.waitReadEntered();
    auto before = running.summary();
    CHECK(before && before.value().state == host::State::Running);
    auto cancel = running.cancel();
    CHECK(cancel);
    f.backend.allowReads();
    auto cancelled = settle(running);
    CHECK(cancelled.state == host::State::Cancelled);
    CHECK(cancelled.search.stopReason == gs::StopReason::Cancelled);
    CHECK(cancelled.search.completeness == gs::Completeness::Partial);
    CHECK(cancelled.generation >= 1);
    auto partialPage = running.page(cancelled.generation, 0, 8);
    CHECK(partialPage);
    CHECK(partialPage.value().total > 0);   // the first chunk was already scanned

    // Partial origin: default refine policy is refused asynchronously.
    auto refused = running.refineKnown(cancelled.generation, eqU32(0xCAFEBABEu));
    CHECK(refused);
    auto failed = settle(running);
    CHECK(failed.state == host::State::Failed);
    CHECK(failed.errorCode == host::Code::PartialSession);
    CHECK(failed.generation == cancelled.generation); // nothing was committed
    auto allowPartial = running.refineKnown(
        cancelled.generation, eqU32(0xCAFEBABEu), gs::RefinePolicy::AllowPartialReadOnly);
    CHECK(allowPartial);
    auto observed = settle(running);
    CHECK(observed.state != host::State::Failed);
    CHECK(observed.generation == cancelled.generation + 1);
    CHECK(observed.search.completeness == gs::Completeness::Partial);
    CHECK(running.release());
    waitStatsZero();

    // Cancel a queued operation while the single worker is busy with another
    // handle.  The queued handle reports Cancelled immediately and release
    // drops it without the worker ever touching a stale record.
    f.backend.blockReads();
    auto runningAgain = host::beginKnown(f.space(), specU32(0xCAFEBABEu, 65536));
    CHECK(runningAgain);
    const host::Handle head = runningAgain.value();
    f.backend.waitReadEntered();
    auto queued = host::beginKnown(f.space(), specU32(0xCAFEBABEu, 64));
    CHECK(queued);
    const host::Handle tail = queued.value();
    auto queuedSummary = tail.summary();
    CHECK(queuedSummary && queuedSummary.value().state == host::State::Queued);
    auto queuedCancel = tail.cancel();
    CHECK(queuedCancel);
    CHECK(queuedCancel.value().state == host::State::Cancelled);
    CHECK(tail.summary().value().state == host::State::Cancelled);
    CHECK(tail.release());
    CHECK(tail.summary().error().code == host::Code::InvalidToken);
    f.backend.allowReads();
    auto headDone = settle(head);
    CHECK(headDone.state == host::State::Ready);
    CHECK(head.release());
    waitStatsZero();

    // Release a running handle: token goes away immediately; the worker sees
    // the cancellation flag, discards the result and returns its budget.
    f.backend.blockReads();
    auto runningThird = host::beginKnown(f.space(), specU32(0xCAFEBABEu, 65536));
    CHECK(runningThird);
    const host::Handle third = runningThird.value();
    f.backend.waitReadEntered();
    auto released = third.release();
    CHECK(released);
    CHECK(third.summary().error().code == host::Code::InvalidToken);
    f.backend.allowReads();
    waitStatsZero();
}

void testOwnerRevokeAndClear() {
    Fixture f;
    Area &area = f.backend.add(4096);
    putU32(area, 0, 0x0D15EA5Eu);
    ggtool_host_scope_enter("/fixture/revoke.so", 61);

    auto first = host::beginKnown(f.space(), specU32(0x0D15EA5Eu));
    CHECK(first);
    const host::Handle old = first.value();
    CHECK(settle(old).state == host::State::Ready);

    ggtool_host_revoke_owner("/fixture/revoke.so", 61);
    auto invalid = old.summary();
    CHECK(!invalid);
    CHECK(invalid.error().code == host::Code::InvalidToken);
    CHECK(gghost::testing::stats().handles == 0);
    CHECK(gghost::testing::stats().memoryUsed == 0);

    // Same path with a new load id is a new owner and cannot use old tokens.
    ggtool_host_scope_enter("/fixture/revoke.so", 62);
    CHECK(old.summary().error().code == host::Code::InvalidToken);
    auto second = host::beginKnown(f.space(), specU32(0x0D15EA5Eu));
    CHECK(second);
    const host::Handle live = second.value();
    CHECK(settle(live).state == host::State::Ready);

    // Revoke while the worker is blocked in a read.
    f.backend.blockReads();
    auto third = host::beginKnown(f.space(), specU32(0x0D15EA5Eu));
    CHECK(third);
    const host::Handle running = third.value();
    f.backend.waitReadEntered();
    ggtool_host_revoke_owner("/fixture/revoke.so", 62);
    CHECK(running.summary().error().code == host::Code::InvalidToken);
    CHECK(live.summary().error().code == host::Code::InvalidToken);
    f.backend.allowReads();
    waitStatsZero();

    ggtool_host_scope_enter("/fixture/revoke.so", 63);
    auto fourth = host::beginKnown(f.space(), specU32(0x0D15EA5Eu));
    CHECK(fourth);
    const host::Handle cleared = fourth.value();
    CHECK(settle(cleared).state == host::State::Ready);
    ggtool_host_clear_all();
    CHECK(cleared.summary().error().code == host::Code::InvalidToken);
    waitStatsZero();
    // clear_all() keeps the manager usable for the still-active scope.
    auto fifth = host::beginKnown(f.space(), specU32(0x0D15EA5Eu));
    CHECK(fifth);
    CHECK(settle(fifth.value()).state == host::State::Ready);
    CHECK(fifth.value().release());
    waitStatsZero();
}

void testChangeRefine() {
    Fixture f;
    Area &area = f.backend.add(256);
    putU32(area, 0, 100u);
    putU32(area, 8, 100u);
    Scope scope("/fixture/change.so", 71);

    auto started = host::beginKnown(f.space(), specU32(100u));
    CHECK(started);
    const host::Handle handle = started.value();
    auto ready = settle(handle);
    CHECK(ready.state == host::State::Ready);
    CHECK(ready.search.currentCount == 2);

    putU32(area, 0, 200u);   // changed
    putU32(area, 8, 100u);   // unchanged
    gs::ChangeCondition changed;
    changed.kind = gs::ChangeKind::Changed;
    auto queued = handle.refineChange(ready.generation, changed);
    CHECK(queued);
    auto refined = settle(handle);
    CHECK(refined.state == host::State::Ready);
    CHECK(refined.generation == ready.generation + 1);
    CHECK(refined.search.currentCount == 1);
    auto page = handle.page(refined.generation, 0, 10);
    CHECK(page);
    CHECK(page.value().hits.size() == 1);
    CHECK(page.value().hits[0].address == area.region.start + 0);
    CHECK(std::get<std::uint32_t>(page.value().hits[0].value) == 200u);
    CHECK(page.value().hits[0].previousValue.has_value());
    CHECK(std::get<std::uint32_t>(*page.value().hits[0].previousValue) == 100u);
    CHECK(handle.release());
    waitStatsZero();
}

void testUnknownBaselineAsync() {
    Fixture f;
    Area &area = f.backend.add(64);
    for (std::size_t i = 0; i < area.size; ++i) area.storage[i] = static_cast<unsigned char>(i);
    Scope scope("/fixture/unknown.so", 91);

    gs::Limits limits;
    limits.maxHits = 256;
    auto started = host::beginUnknown(f.space(), gs::ValueType::U8, gs::Alignment::Byte, limits);
    CHECK(started);
    const host::Handle handle = started.value();
    auto baseline = settle(handle);
    CHECK(baseline.state == host::State::Ready);
    CHECK(baseline.generation == 1);
    CHECK(baseline.search.currentCount == 64);
    CHECK(baseline.search.completeness == gs::Completeness::Complete);
    auto page = handle.page(1, 0, 100);
    CHECK(page);
    CHECK(page.value().hits.size() == 64);
    CHECK(page.value().hits[5].address == area.region.start + 5);
    CHECK(std::get<std::uint8_t>(page.value().hits[5].value) == 5u);

    area.storage[5] = 0xFE;
    gs::ChangeCondition changed;
    changed.kind = gs::ChangeKind::Changed;
    auto queued = handle.refineChange(1, changed);
    CHECK(queued);
    auto refined = settle(handle);
    CHECK(refined.state == host::State::Ready);
    CHECK(refined.generation == 2);
    CHECK(refined.search.currentCount == 1);
    CHECK(refined.search.completeness == gs::Completeness::Complete);
    auto refinedPage = handle.page(2, 0, 10);
    CHECK(refinedPage);
    CHECK(refinedPage.value().hits.size() == 1);
    CHECK(refinedPage.value().hits[0].address == area.region.start + 5);
    CHECK(std::get<std::uint8_t>(refinedPage.value().hits[0].value) == 0xFE);
    CHECK(refinedPage.value().hits[0].previousValue.has_value());
    CHECK(std::get<std::uint8_t>(*refinedPage.value().hits[0].previousValue) == 5u);
    CHECK(handle.release());
    waitStatsZero();

    gs::Limits limited;
    limited.maxHits = 64;
    auto stride = host::beginUnknown(f.space(), gs::ValueType::U8,
                                     gs::Alignment::Stride, limited);
    CHECK(!stride);
    CHECK(stride.error().code == host::Code::InvalidQuery);
}

void testLifecycleHooksDoNotCreateManager() {
    Fixture f;
    CHECK(!gghost::testing::exists());
    // revoke/clear are called from OFF-like paths; they must not spawn a
    // manager (worker/sweeper threads) when no search has ever been used.
    ggtool_host_revoke_owner("/fixture/never-used.so", 1);
    ggtool_host_clear_all();
    CHECK(!gghost::testing::exists());

    Area &area = f.backend.add(256);
    putU32(area, 0, 0x11112222u);
    ggtool_host_scope_enter("/fixture/lifecycle.so", 2);
    auto handle = host::beginKnown(f.space(), specU32(0x11112222u));
    CHECK(handle);
    CHECK(gghost::testing::exists());
    CHECK(settle(handle.value()).state == host::State::Ready);
    CHECK(handle.value().release());
    waitStatsZero();
    ggtool_host_scope_leave();

    // An explicit shutdown removes the global instance; later lifecycle hooks
    // are no-ops again and do not construct a replacement manager.
    ggtool_host_shutdown();
    CHECK(!gghost::testing::exists());
    ggtool_host_revoke_owner("/fixture/lifecycle.so", 2);
    ggtool_host_clear_all();
    CHECK(!gghost::testing::exists());
}

void testInvalidInputAndAsyncFailure() {
    Fixture f;
    (void)f.backend.add(256);
    Scope scope("/fixture/invalid.so", 81);

    // Cheap validation happens before admission.
    auto zeroHits = host::beginKnown(f.space(), specU32(0, 0));
    CHECK(!zeroHits);
    CHECK(zeroHits.error().code == host::Code::InvalidQuery);

    // A type-tag mismatch is rejected asynchronously by M1 as Failed.
    gs::SearchSpec bad = specU32(0);
    bad.condition.first = gs::Value(std::int32_t(0)); // I32 tag for a U32 session
    auto accepted = host::beginKnown(f.space(), bad);
    CHECK(accepted);
    auto outcome = settle(accepted.value());
    CHECK(outcome.state == host::State::Failed);
    CHECK(outcome.errorCode == host::Code::InvalidQuery);
    CHECK(outcome.generation == 0);
    CHECK(accepted.value().summary().value().generation == 0);
    CHECK(accepted.value().page(0, 0, 4).value().total == 0);
    CHECK(accepted.value().release());
    waitStatsZero();

    // Unknown space kind / bad spec enum are rejected without a token.
    auto missing = host::beginKnown(f.space(), specU32(0));
    CHECK(missing);
    CHECK(missing.value().release());
    waitStatsZero();
    Scope other("/fixture/invalid2.so", 82);
    gs::SearchSpec badAlignment = specU32(0);
    badAlignment.alignment = static_cast<gs::Alignment>(7);
    auto rejected = host::beginKnown(f.space(), badAlignment);
    CHECK(!rejected);
    CHECK(rejected.error().code == host::Code::InvalidArgument);
}

} // namespace

int main(int argc, char **argv) {
    struct Case { const char *name; void (*fn)(); };
    const Case cases[] = {
        {"async begin/refine/page/release", testAsyncBeginRefinePageRelease},
        {"owner isolation and ABI misuse", testOwnerAndAbiMisuse},
        {"TTL idle and absolute", testTtlIdleAndAbsolute},
        {"per-owner and global count limits", testPerOwnerAndGlobalCountLimits},
        {"memory limits", testMemoryLimits},
        {"cancel running and queued", testCancelRunningAndQueued},
        {"owner revoke and clear", testOwnerRevokeAndClear},
        {"change-condition refine", testChangeRefine},
        {"unknown baseline and change refine", testUnknownBaselineAsync},
        {"lifecycle hooks do not create manager", testLifecycleHooksDoNotCreateManager},
        {"invalid input and async failure", testInvalidInputAndAsyncFailure},
    };
    int failed = 0;
    for (const auto &item : cases) {
        if (argc > 1 && std::string(item.name).find(argv[1]) == std::string::npos) continue;
        std::cout << "RUN  " << item.name << std::endl;
        try {
            item.fn();
            std::cout << "PASS " << item.name << std::endl;
        } catch (const std::exception &error) {
            ++failed;
            std::cout << "FAIL " << item.name << ": " << error.what() << std::endl;
        } catch (...) {
            ++failed;
            std::cout << "FAIL " << item.name << ": unknown exception" << std::endl;
        }
    }
    std::cout << (failed ? "FAILED " : "OK ") << (failed ? failed : 0) << " failure(s)" << std::endl;
    return failed ? 1 : 0;
}
