#include "ggsearch.h"

#include <algorithm>
#include <array>
#include <cassert>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <iostream>
#include <limits>
#include <memory>
#include <optional>
#include <sstream>
#include <stdexcept>
#include <string>
#include <vector>

namespace gs = ggtool::search;
namespace gm = ggtool::script::memory;
namespace gg = ggtool::script;
using Bytes = unsigned char;

namespace {

void require(bool value, const char* what) {
    if (!value) throw std::runtime_error(std::string("search test failed: ") + what);
}

template<class T>
void require(const ggtool::script::ResultValue<T>& value, const char* what) {
    require(static_cast<bool>(value), what);
}

struct TestArea {
    std::unique_ptr<Bytes[]> storage;
    std::size_t size = 0;
    gs::Region region;
    bool mapped = true;
    std::optional<std::size_t> partialFailureBytes;
    int forcedError = 0;
};

class TestBackend final : public gs::detail::Backend {
public:
    std::vector<std::unique_ptr<TestArea>> areas;
    bool ready_ = true;
    bool mapsFail = false;
    bool failAllReads = false;
    std::uint64_t clock = 0;
    std::uint64_t tick = 0;
    std::size_t readCalls = 0;
    std::size_t invalidReads = 0;
    gs::CancellationToken* cancelAfterRead = nullptr;

    gs::Region& add(std::size_t size, const std::string& permissions = "rw-p",
                    const std::string& path = "/fixture.so", std::uint64_t inode = 1,
                    gs::RegionKind kind = gs::RegionKind::Writable) {
        auto area = std::make_unique<TestArea>();
        area->storage = std::make_unique<Bytes[]>(size);
        std::memset(area->storage.get(), 0, size);
        area->size = size;
        const auto start = reinterpret_cast<std::uintptr_t>(area->storage.get());
        area->region.start = start;
        area->region.end = start + size;
        area->region.fileOffset = 0x1000;
        area->region.permissions = permissions;
        area->region.path = path;
        area->region.inode = inode;
        area->region.kind = kind;
        area->region.id = static_cast<std::uint32_t>(areas.size() + 1);
        gs::Region& region = area->region;
        areas.push_back(std::move(area));
        return region;
    }

    TestArea& area(std::size_t index) { return *areas.at(index); }
    const TestArea& area(std::size_t index) const { return *areas.at(index); }

    template<class T>
    void put(std::size_t index, std::size_t offset, T value) {
        require(offset + sizeof(T) <= areas.at(index)->size, "put in range");
        std::memcpy(areas[index]->storage.get() + offset, &value, sizeof(T));
    }

    void fill(std::size_t index, Bytes byte) {
        std::memset(areas[index]->storage.get(), byte, areas[index]->size);
    }

    bool ready(std::string& error) override {
        if (!ready_) { error = "synthetic reader unavailable"; return false; }
        error.clear();
        return true;
    }

    bool snapshot(std::vector<gs::Region>& out, std::string& error) override {
        if (mapsFail) { error = "synthetic maps failure"; return false; }
        out.clear();
        for (const auto& item : areas) {
            if (!item->mapped) continue;
            gs::Region region = item->region;
            region.id = static_cast<std::uint32_t>(out.size() + 1);
            out.push_back(std::move(region));
        }
        error.clear();
        return true;
    }

    gs::detail::ReadResult read(std::uintptr_t address, void* output,
                                std::size_t length) override {
        ++readCalls;
        if (failAllReads) return {0, EIO};
        TestArea* found = nullptr;
        for (auto& item : areas) {
            if (address >= item->region.start && address < item->region.end) {
                found = item.get();
                break;
            }
        }
        if (!found) {
            ++invalidReads;
            return {0, EFAULT};
        }
        if (!found->mapped || !gs::detail::isReadable(found->region)
                || address - found->region.start > found->size
                || length > found->size - static_cast<std::size_t>(address - found->region.start)) {
            ++invalidReads;
            return {0, EIO};
        }
        if (found->partialFailureBytes.has_value()) {
            const std::size_t allowed = *found->partialFailureBytes;
            found->partialFailureBytes.reset();
            const std::size_t n = std::min(length, allowed);
            if (n) std::memcpy(output, reinterpret_cast<const void*>(address), n);
            return {n, found->forcedError ? found->forcedError : EIO};
        }
        std::memcpy(output, reinterpret_cast<const void*>(address), length);
        if (cancelAfterRead) {
            cancelAfterRead->cancel();
            cancelAfterRead = nullptr;
        }
        return {length, 0};
    }

    std::uint64_t nowMicros() override {
        clock += tick;
        return clock;
    }
};

gs::Condition eq(gs::Value value) { return gs::Condition{gs::Compare::Eq, std::move(value), std::nullopt}; }
gs::Condition range(gs::Value low, gs::Value high) {
    return gs::Condition{gs::Compare::InRange, std::move(low), std::move(high)};
}

gs::SearchSpec spec(gs::ValueType type, gs::Condition condition) {
    gs::SearchSpec value;
    value.type = type;
    value.condition = std::move(condition);
    value.limits.maxHits = 256;
    value.limits.maxBytes = 1024 * 1024;
    value.limits.deadline = std::chrono::milliseconds(5000);
    return value;
}

gs::ResultValue<gs::Session> begin(TestBackend& backend, const std::vector<gs::Region>& regions,
                                   const gs::SearchSpec& value,
                                   const gs::CancellationToken& cancel = gs::CancellationToken()) {
    return gs::detail::beginWithBackend(gs::SearchSpace::fromRegions(regions), value, backend, cancel);
}

template<class T>
bool same(const gs::Value& value, T expected) {
    return std::holds_alternative<T>(value) && std::get<T>(value) == expected;
}

void testTypes() {
    TestBackend backend;
    for (unsigned raw = 0; raw <= static_cast<unsigned>(gs::ValueType::F64); ++raw) {
        const gs::ValueType type = static_cast<gs::ValueType>(raw);
        const std::size_t width = gs::detail::typeSize(type);
        gs::Region& region = backend.add(512, "rw-p", "/types.so", 10 + raw);
        backend.fill(backend.areas.size() - 1, static_cast<Bytes>(0xA5));
        const std::size_t offset = 64;
        gs::Value expected{};
        switch (type) {
            case gs::ValueType::I8: expected = std::int8_t(-101); break;
            case gs::ValueType::U8: expected = std::uint8_t(0xFE); break;
            case gs::ValueType::I16: expected = std::int16_t(-12345); break;
            case gs::ValueType::U16: expected = std::uint16_t(0xBEEF); break;
            case gs::ValueType::I32: expected = std::int32_t(-123456789); break;
            case gs::ValueType::U32: expected = std::uint32_t(0xDEADBEEFu); break;
            case gs::ValueType::I64: expected = std::int64_t(-1234567890123LL); break;
            case gs::ValueType::U64: expected = std::uint64_t(0xFEDCBA9876543210ULL); break;
            case gs::ValueType::F32: expected = -123.5f; break;
            case gs::ValueType::F64: expected = 0.33333333333333331; break;
        }
        std::visit([&](auto current) { backend.put(backend.areas.size() - 1, offset, current); }, expected);
        const auto result = begin(backend, {region}, spec(type, eq(expected)));
        require(result, "typed begin");
        const auto& session = result.value();
        const auto summary = session.summary();
        require(summary.completeness == gs::Completeness::Complete, "typed complete");
        require(summary.moreMatches == gs::MoreMatches::No, "typed more no");
        require(summary.currentCount == 1, "typed count one");
        const auto page = session.page(0, 8);
        require(page && page.value().hits.size() == 1, "typed page");
        const gs::Hit& hit = page.value().hits.front();
        require(hit.address == region.start + offset, "typed address");
        require(hit.type == type, "typed hit type");
        require(hit.value.index() == expected.index(), "typed variant index");
        require(hit.type == type && hit.value == expected, "typed value roundtrip");
        require(width <= 8, "width known");
        require(summary.regionsSelected == 1 && summary.regionsScanned == 1, "region counts");
        require(summary.bytesRead == 512, "short region is read exactly once");
    }
    require(backend.invalidReads == 0, "typed reader never asks outside mapping");
}

template<class T>
void integerBoundaryCase(const char* label, gs::ValueType type, T low, T high) {
    TestBackend backend;
    gs::Region& region = backend.add(3 * sizeof(T));
    backend.put(0, 0, low);
    backend.put(0, sizeof(T), high);
    backend.put(0, 2 * sizeof(T), T(42));
    for (std::size_t index = 0; index < 2; ++index) {
        const T expected = index == 0 ? low : high;
        auto result = begin(backend, {region}, spec(type, eq(gs::Value(expected))));
        require(result, label);
        require(result.value().summary().currentCount == 1, label);
        require(result.value().page(0, 1).value().hits.front().address
                == region.start + index * sizeof(T), label);
    }
}

template<class T>
void floatBoundaryCase(const char* label, gs::ValueType type) {
    TestBackend backend;
    const std::array<T, 8> values{
        std::numeric_limits<T>::infinity(), -std::numeric_limits<T>::infinity(),
        std::numeric_limits<T>::max(), std::numeric_limits<T>::lowest(),
        std::numeric_limits<T>::denorm_min(), T(-0.0), T(0.0),
        std::numeric_limits<T>::quiet_NaN()
    };
    gs::Region& region = backend.add(values.size() * sizeof(T));
    for (std::size_t index = 0; index < values.size(); ++index)
        backend.put(0, index * sizeof(T), values[index]);
    const std::array<std::size_t, 8> expectedCount{1, 1, 1, 1, 1, 2, 2, 0};
    for (std::size_t index = 0; index < values.size(); ++index) {
        auto result = begin(backend, {region}, spec(type, eq(gs::Value(values[index]))));
        require(result, label);
        require(result.value().summary().currentCount == expectedCount[index], label);
        if (expectedCount[index] == 1) {
            const auto page = result.value().page(0, 2);
            require(page && page.value().hits.front().address == region.start + index * sizeof(T), label);
        }
    }
}

void testNumericBoundaries() {
    integerBoundaryCase<std::int8_t>("I8 min/max", gs::ValueType::I8,
                                     std::numeric_limits<std::int8_t>::min(),
                                     std::numeric_limits<std::int8_t>::max());
    integerBoundaryCase<std::uint8_t>("U8 min/max", gs::ValueType::U8, 0u, 0xFFu);
    integerBoundaryCase<std::int16_t>("I16 min/max", gs::ValueType::I16,
                                      std::numeric_limits<std::int16_t>::min(),
                                      std::numeric_limits<std::int16_t>::max());
    integerBoundaryCase<std::uint16_t>("U16 min/max", gs::ValueType::U16, 0u, 0xFFFFu);
    integerBoundaryCase<std::int32_t>("I32 min/max", gs::ValueType::I32,
                                      std::numeric_limits<std::int32_t>::min(),
                                      std::numeric_limits<std::int32_t>::max());
    integerBoundaryCase<std::uint32_t>("U32 min/max", gs::ValueType::U32, 0u, 0xFFFFFFFFu);
    integerBoundaryCase<std::int64_t>("I64 min/max", gs::ValueType::I64,
                                      std::numeric_limits<std::int64_t>::min(),
                                      std::numeric_limits<std::int64_t>::max());
    integerBoundaryCase<std::uint64_t>("U64 min/max", gs::ValueType::U64, 0ull,
                                       std::numeric_limits<std::uint64_t>::max());
    floatBoundaryCase<float>("F32 infinities/finite limits/subnormal/signed zero/NaN", gs::ValueType::F32);
    floatBoundaryCase<double>("F64 infinities/finite limits/subnormal/signed zero/NaN", gs::ValueType::F64);
}

void testAlignmentAndVariantSafety() {
    TestBackend backend;
    gs::Region& region = backend.add(512);
    const std::uint32_t target = 0x6A09E667u;
    const std::size_t unaligned = 66;
    backend.put(0, unaligned, target);
    auto natural = begin(backend, {region}, spec(gs::ValueType::U32, eq(target)));
    require(natural, "natural begin");
    require(natural.value().summary().currentCount == 0, "natural skips unaligned");
    require(natural.value().summary().completeness == gs::Completeness::Complete, "natural complete zero");
    require(natural.value().summary().moreMatches == gs::MoreMatches::No, "natural more no");
    gs::SearchSpec byte = spec(gs::ValueType::U32, eq(target));
    byte.alignment = gs::Alignment::Byte;
    auto bytes = begin(backend, {region}, byte);
    require(bytes && bytes.value().summary().currentCount == 1, "byte alignment finds unaligned");
    require(bytes.value().page(0, 1).value().hits.front().address == region.start + unaligned, "unaligned address");
    gs::SearchSpec stride = spec(gs::ValueType::U32, eq(target));
    stride.alignment = gs::Alignment::Stride;
    stride.stride = 2;
    auto strided = begin(backend, {region}, stride);
    require(strided && strided.value().summary().currentCount == 1, "stride starts at absolute multiple");
    stride.stride = 0;
    require(!begin(backend, {region}, stride), "zero stride rejected");
}

void testKnownConditionsAndFloats() {
    TestBackend backend;
    gs::Region& region = backend.add(24);
    for (std::uint32_t i = 0; i < 6; ++i) backend.put(0, i * 4, (i + 1) * 10u);
    auto check = [&](gs::Compare compare, std::uint32_t low, std::optional<std::uint32_t> high,
                     std::size_t expected) {
        gs::Condition condition{compare, gs::Value(low), std::nullopt};
        if (high) condition.second = gs::Value(*high);
        auto result = begin(backend, {region}, spec(gs::ValueType::U32, condition));
        require(result, "known condition begin");
        require(result.value().summary().currentCount == expected, "known condition count");
    };
    check(gs::Compare::Eq, 30, std::nullopt, 1);
    check(gs::Compare::Ne, 30, std::nullopt, 5);
    check(gs::Compare::Lt, 30, std::nullopt, 2);
    check(gs::Compare::Le, 30, std::nullopt, 3);
    check(gs::Compare::Gt, 40, std::nullopt, 2);
    check(gs::Compare::Ge, 40, std::nullopt, 3);
    check(gs::Compare::InRange, 20, 40u, 3);
    check(gs::Compare::OutOfRange, 20, 40u, 3);

    TestBackend floats;
    gs::Region& area = floats.add(24);
    for (std::size_t offset = 0; offset < 24; offset += 4) floats.put(0, offset, 1.0f);
    const float positiveZero = 0.0f;
    const float negativeZero = -0.0f;
    const float nan = std::numeric_limits<float>::quiet_NaN();
    floats.put(0, 4, positiveZero);
    floats.put(0, 12, negativeZero);
    floats.put(0, 20, nan);
    auto numeric = begin(floats, {area}, spec(gs::ValueType::F32, eq(positiveZero)));
    require(numeric && numeric.value().summary().currentCount == 2, "IEEE Eq treats signed zero equal");
    auto bits = begin(floats, {area}, spec(gs::ValueType::F32,
            gs::Condition{gs::Compare::BitEqual, gs::Value(positiveZero), std::nullopt}));
    require(bits && bits.value().summary().currentCount == 1, "BitEqual distinguishes signed zero");
    auto nanSearch = begin(floats, {area}, spec(gs::ValueType::F32,
            gs::Condition{gs::Compare::BitEqual, gs::Value(nan), std::nullopt}));
    require(nanSearch && nanSearch.value().summary().currentCount == 1, "BitEqual finds NaN bits");
    auto eqNan = begin(floats, {area}, spec(gs::ValueType::F32, eq(nan)));
    require(eqNan && eqNan.value().summary().currentCount == 0, "NaN never equals");
    auto orderNan = begin(floats, {area}, spec(gs::ValueType::F32,
            gs::Condition{gs::Compare::OutOfRange, gs::Value(0.0f), gs::Value(1.0f)}));
    require(orderNan && orderNan.value().summary().currentCount == 0, "NaN is not outside an ordered range");
}

void testValidationAndReaderFailure() {
    TestBackend backend;
    gs::Region& region = backend.add(64);
    std::vector<gs::Region> regions{region};
    auto invalid = begin(backend, regions, spec(gs::ValueType::U32, eq(gs::Value(1u))));
    gs::SearchSpec wrongVariant = spec(gs::ValueType::U32, eq(gs::Value(1u)));
    wrongVariant.type = gs::ValueType::F32;
    invalid = begin(backend, regions, wrongVariant);
    require(!invalid && invalid.error().code == gs::Code::InvalidQuery, "type mismatch rejected");
    auto reversed = begin(backend, regions, spec(gs::ValueType::U32, range(20u, 10u)));
    require(!reversed && reversed.error().code == gs::Code::InvalidQuery, "reversed range rejected");
    gs::SearchSpec missing = spec(gs::ValueType::U32, gs::Condition{gs::Compare::InRange, gs::Value(1u), std::nullopt});
    require(!begin(backend, regions, missing), "range missing second rejected");
    gs::SearchSpec zero = spec(gs::ValueType::U32, eq(1u)); zero.limits.maxHits = 0;
    require(!begin(backend, regions, zero), "zero maxHits rejected");
    zero.limits.maxHits = gs::kHardMaxHits + 1;
    require(!begin(backend, regions, zero), "over hard maxHits rejected");
    gs::SearchSpec tooManyBytes = spec(gs::ValueType::U32, eq(1u)); tooManyBytes.limits.maxBytes = gs::kHardMaxBytes + 1;
    require(!begin(backend, regions, tooManyBytes), "over hard bytes rejected");
    gs::SearchSpec tooLong = spec(gs::ValueType::U32, eq(1u));
    tooLong.limits.deadline = std::chrono::milliseconds(gs::kHardMaxDeadlineMs + 1);
    require(!begin(backend, regions, tooLong), "over hard deadline rejected");
    require(!begin(backend, {}, spec(gs::ValueType::U32, eq(1u))), "empty space rejected");
    gs::Region denied = region; denied.permissions = "---p";
    require(!begin(backend, {denied}, spec(gs::ValueType::U32, eq(1u))), "unreadable region rejected");
    backend.ready_ = false;
    auto unavailable = begin(backend, regions, spec(gs::ValueType::U32, eq(1u)));
    require(!unavailable && unavailable.error().code == gs::Code::ReaderUnavailable, "reader unavailable is error");
    backend.ready_ = true;
    backend.mapsFail = true;
    auto maps = begin(backend, regions, spec(gs::ValueType::U32, eq(1u)));
    require(!maps && maps.error().code == gs::Code::SearchIoFailed, "maps failure reported");
}

void testLimitsAndCancellation() {
    TestBackend backend;
    gs::Region& region = backend.add(256);
    for (std::size_t i = 0; i < 20; ++i) backend.put(0, i * 4, 7u);
    gs::SearchSpec exact = spec(gs::ValueType::U32, eq(7u)); exact.limits.maxHits = 20;
    auto complete = begin(backend, {region}, exact);
    require(complete && complete.value().summary().currentCount == 20, "exact maxHits retains all");
    require(complete.value().summary().completeness == gs::Completeness::Complete, "exact maxHits is complete");
    require(complete.value().summary().moreMatches == gs::MoreMatches::No, "exact maxHits more no");
    exact.limits.maxHits = 19;
    auto cut = begin(backend, {region}, exact);
    require(cut && cut.value().summary().currentCount == 19, "maxHits truncates storage");
    require(cut.value().summary().stopReason == gs::StopReason::HitLimit, "hit limit reason");
    require(cut.value().summary().completeness == gs::Completeness::Partial, "hit limit partial");
    require(cut.value().summary().moreMatches == gs::MoreMatches::Yes, "hit limit more yes");
    auto filtered = cut.value().refine(eq(7u));
    require(!filtered && filtered.error().code == gs::Code::PartialSession, "partial refine refused by default");

    gs::SearchSpec tiny = spec(gs::ValueType::U32, eq(0x7FFFFFFFu)); tiny.limits.maxBytes = 64;
    auto bytes = begin(backend, {region}, tiny);
    require(bytes && bytes.value().summary().stopReason == gs::StopReason::ByteLimit, "byte limit stop");
    require(bytes.value().summary().completeness == gs::Completeness::Partial, "byte limit partial");
    require(bytes.value().summary().moreMatches == gs::MoreMatches::Unknown, "byte limit more unknown");
    require(bytes.value().summary().bytesRead <= 64, "byte limit respected");

    TestBackend timed;
    gs::Region& clocked = timed.add(256);
    timed.tick = 1000000;
    gs::SearchSpec shortTime = spec(gs::ValueType::U32, eq(1u));
    shortTime.limits.deadline = std::chrono::milliseconds(1);
    auto timeout = begin(timed, {clocked}, shortTime);
    require(timeout && timeout.value().summary().stopReason == gs::StopReason::Deadline, "deadline stop");
    require(timeout.value().summary().completeness == gs::Completeness::Partial, "deadline partial");

    gs::CancellationToken cancel;
    cancel.cancel();
    auto cancelled = begin(backend, {region}, spec(gs::ValueType::U32, eq(0x12345678u)), cancel);
    require(cancelled && cancelled.value().summary().stopReason == gs::StopReason::Cancelled, "pre-cancel stop");
    require(cancelled.value().summary().completeness == gs::Completeness::Partial, "cancel partial");
}

void testPartialReadAndMultipleRegions() {
    TestBackend backend;
    gs::Region& first = backend.add(256 * 1024, "rw-p", "/first.so", 11);
    backend.put(0, 0, 0xCAFEBABEu);
    backend.area(0).partialFailureBytes = 1024;
    gs::Region& second = backend.add(4096, "rw-p", "/second.so", 12);
    backend.put(1, 128, 0xCAFEBABEu);
    auto result = begin(backend, {first, second}, spec(gs::ValueType::U32, eq(0xCAFEBABEu)));
    require(result, "partial region begin succeeds");
    const auto summary = result.value().summary();
    require(summary.completeness == gs::Completeness::Partial, "partial read makes partial");
    require(summary.stopReason == gs::StopReason::ReadError, "partial read reason");
    require(summary.moreMatches == gs::MoreMatches::Unknown, "partial read more unknown");
    require(summary.readErrors == 1, "partial read counted");
    require(summary.regionsSelected == 2 && summary.regionsScanned == 1 && summary.regionsSkipped == 1,
            "partial region counts");
    require(summary.currentCount == 2, "complete bytes and later region both kept");
    require(backend.invalidReads == 0, "no out of range reads during failure");
}

void testRefinePagesAndChanges() {
    TestBackend backend;
    gs::Region& region = backend.add(256);
    for (std::size_t i = 0; i < 16; ++i) backend.put(0, i * 4, 1121u);
    auto result = begin(backend, {region}, spec(gs::ValueType::U32, eq(1121u)));
    require(result, "refine begin");
    gs::Session session = std::move(result).value();
    const auto initial = session.summary();
    require(initial.currentCount == 16 && initial.generation == 1, "initial hits");
    const auto firstPage = session.page(3, 5);
    require(firstPage && firstPage.value().hits.size() == 5 && firstPage.value().hits.front().serial == 3, "page slice");
    const auto oldSnapshot = session.snapshot();
    require(oldSnapshot && oldSnapshot.value().hits.size() == 16, "old snapshot size");
    backend.put(0, 0, 1200u);
    backend.put(0, 4, 0u);
    auto refine = session.refine(eq(1121u));
    require(refine && refine.value().currentCount == 14 && refine.value().generation == 2, "known refine count");
    require(refine.value().removedMismatch == 2, "known refine mismatch count");
    require(session.snapshot().value().hits.size() == 14, "new snapshot reflects refine");
    require(oldSnapshot.value().hits.size() == 16 && oldSnapshot.value().generation == 1, "old snapshot immutable");
    require(oldSnapshot.value().hits.front().value == gs::Value(1121u), "old snapshot values immutable");

    TestBackend changed;
    gs::Region& area = changed.add(64);
    changed.put(0, 0, 100u);
    changed.put(0, 4, 200u);
    auto r = begin(changed, {area}, spec(gs::ValueType::U32, eq(100u)));
    require(r, "change session begin");
    auto session2 = std::move(r).value();
    changed.put(0, 0, 130u);
    auto inc = session2.refine(gs::ChangeCondition{gs::ChangeKind::Increased, std::nullopt, std::nullopt});
    require(inc && inc.value().currentCount == 1 && inc.value().removedMismatch == 0, "increase condition");
    auto hit = session2.page(0, 1).value().hits.front();
    require(hit.value == gs::Value(130u), "current value updated");
    require(hit.previousValue && *hit.previousValue == gs::Value(100u), "previous value retained");
    auto d = session2.refine(gs::ChangeCondition{gs::ChangeKind::DeltaInRange, gs::Value(1u), gs::Value(10u)});
    require(d && d.value().currentCount == 0, "delta uses previous accepted value");

    changed.put(0, 0, 0xFFFFFFFFu);
    auto wrapSession = begin(changed, {area}, spec(gs::ValueType::U32, eq(0xFFFFFFFFu)));
    require(wrapSession, "wrap session");
    auto wrap = std::move(wrapSession).value();
    changed.put(0, 0, 0u);
    auto wrapChanged = wrap.refine(gs::ChangeCondition{gs::ChangeKind::Changed, std::nullopt, std::nullopt});
    require(wrapChanged && wrapChanged.value().currentCount == 1, "unsigned wrap is changed");
}

void testChangeKindsAndUnknown() {
    TestBackend backend;
    gs::Region& region = backend.add(32);
    const std::array<std::uint32_t, 8> before{10, 20, 30, 40, 50, 60, 70, 80};
    const std::array<std::uint32_t, 8> after{10, 25, 20, 40, 50, 90, 70, 80};
    auto setValues = [&](const std::array<std::uint32_t, 8>& values) {
        for (std::size_t i = 0; i < values.size(); ++i) backend.put(0, i * 4, values[i]);
    };
    auto open = [&]() {
        setValues(before);
        auto result = gs::detail::beginUnknownWithBackend(gs::SearchSpace::fromRegions({region}),
                gs::ValueType::U32, gs::Alignment::Natural, gs::Limits{32, 4096, std::chrono::milliseconds(5000)}, backend);
        require(result, "unknown begin");
        return std::move(result).value();
    };
    auto changed = open();
    require(changed.summary().currentCount == 8, "unknown baseline count");
    setValues(after);
    auto changedResult = changed.refine(gs::ChangeCondition{gs::ChangeKind::Changed, std::nullopt, std::nullopt});
    require(changedResult && changedResult.value().currentCount == 3, "unknown changed count");
    auto unchanged = open();
    setValues(after);
    require(unchanged.refine(gs::ChangeCondition{gs::ChangeKind::Unchanged, std::nullopt, std::nullopt}).value().currentCount == 5,
            "unknown unchanged count");
    auto increased = open();
    setValues(after);
    require(increased.refine(gs::ChangeCondition{gs::ChangeKind::Increased, std::nullopt, std::nullopt}).value().currentCount == 2,
            "unknown increased count");
    auto decreased = open();
    setValues(after);
    require(decreased.refine(gs::ChangeCondition{gs::ChangeKind::Decreased, std::nullopt, std::nullopt}).value().currentCount == 1,
            "unknown decreased count");
    auto delta = open();
    setValues(after);
    auto deltaResult = delta.refine(gs::ChangeCondition{gs::ChangeKind::DeltaInRange, gs::Value(4u), gs::Value(6u)});
    require(deltaResult && deltaResult.value().currentCount == 1, "delta range count");
    require(delta.page(0, 1).value().hits.front().address == region.start + 4, "delta range address");

    gs::Limits small{4, 4096, std::chrono::milliseconds(5000)};
    setValues(before);
    auto partialResult = gs::detail::beginUnknownWithBackend(gs::SearchSpace::fromRegions({region}),
            gs::ValueType::U32, gs::Alignment::Natural, small, backend);
    require(partialResult, "partial unknown begin");
    auto partial = std::move(partialResult).value();
    require(partial.summary().completeness == gs::Completeness::Partial, "unknown baseline partial");
    require(partial.summary().moreMatches == gs::MoreMatches::Yes, "unknown baseline more");
    setValues(after);
    require(!partial.refine(gs::ChangeCondition{gs::ChangeKind::Changed, std::nullopt, std::nullopt}),
            "partial unknown default refine rejected");
    auto allowed = partial.refine(gs::ChangeCondition{gs::ChangeKind::Changed, std::nullopt, std::nullopt},
                                  gs::RefinePolicy::AllowPartialReadOnly);
    require(allowed && allowed.value().completeness == gs::Completeness::Partial, "allowed partial stays partial");
    require(allowed.value().moreMatches == gs::MoreMatches::Unknown, "allowed partial more unknown");
}

void testViewClearAndMappingLoss() {
    TestBackend backend;
    gs::Region& area = backend.add(64);
    for (std::uint32_t i = 0; i < 8; ++i) backend.put(0, i * 4, 100u + i * 10u);
    auto result = begin(backend, {area}, spec(gs::ValueType::U32, range(100u, 170u)));
    require(result, "view begin");
    gs::Session session = std::move(result).value();
    auto page = session.page(1, 3);
    require(page && page.value().total == 8 && page.value().hits.size() == 3, "page result");
    require(page.value().hits.front().value == gs::Value(110u), "page first");
    gs::ViewFilter filter;
    filter.addressMin = area.start + 12;
    filter.addressMax = area.start + 28;
    auto view = session.view(filter, 0, 20);
    require(view && view.value().total == 5 && view.value().hits.back().address == area.start + 28, "address view");
    gs::ViewFilter valueFilter;
    valueFilter.valueMin = gs::Value(120u);
    valueFilter.valueMax = gs::Value(140u);
    auto byValue = session.view(valueFilter, 0, 20);
    require(byValue && byValue.value().total == 3, "value view inclusive");
    gs::ViewFilter wrongType;
    wrongType.type = gs::ValueType::U64;
    require(!session.view(wrongType, 0, 1), "view wrong type rejected");

    backend.area(0).mapped = false;
    auto lost = session.refine(eq(100u));
    require(lost && lost.value().currentCount == 0, "unmapped candidate removed");
    require(lost.value().removedUnreadable == 8, "unmapped removed counted");
    require(lost.value().completeness == gs::Completeness::Complete, "candidate loss is not coverage loss");
    session.clear();
    require(session.page(0, 1).error().code == gs::Code::SessionClosed, "clear closes page");
    auto closed = session.refine(eq(100u));
    require(!closed && closed.error().code == gs::Code::SessionClosed, "clear closes refine");
    require(session.summary().currentCount == 0, "clear count zero");
}

void testSearchSpaceAndParsing() {
    TestBackend backend;
    gs::Region& rw = backend.add(256, "rw-p", "/rw.so", 2);
    gs::Region& ro = backend.add(256, "r--p", "/ro.so", 3);
    backend.put(0, 0, 0x13572468u);
    backend.put(1, 0, 0x13572468u);
    auto both = begin(backend, {rw, ro}, spec(gs::ValueType::U32, eq(0x13572468u)));
    require(both && both.value().summary().currentCount == 2, "fromRegions searches both selected");
    gs::SearchSpace onlyReadOnly = gs::SearchSpace::fromRegions({rw, ro}).exclude(gs::kRegionWritable);
    auto excluded = gs::detail::beginWithBackend(std::move(onlyReadOnly), spec(gs::ValueType::U32, eq(0x13572468u)), backend);
    require(excluded && excluded.value().summary().currentCount == 1, "exclude writable leaves read-only");
    require(excluded.value().page(0, 1).value().hits.front().address == ro.start, "read-only hit address");
    backend.put(0, 128, 0x13572468u);
    gs::SearchSpace trimmed = gs::SearchSpace::fromRegions({rw}).excludeRange(rw.start + 64, rw.start + 192);
    auto excludedRange = gs::detail::beginWithBackend(std::move(trimmed), spec(gs::ValueType::U32, eq(0x13572468u)), backend);
    require(excludedRange && excludedRange.value().summary().currentCount == 1, "exclude range removes middle hit");
    require(excludedRange.value().page(0, 1).value().hits.front().address == rw.start, "exclude range keeps low hit");

    gs::Region parsed;
    require(gs::detail::parseMapsLine("7f000000-7f010000 rw-p 00001000 00:01 42 /data/lib test.so", parsed, 7),
            "parse maps with path spaces");
    require(parsed.start == 0x7f000000ull && parsed.end == 0x7f010000ull, "parse addresses");
    require(parsed.fileOffset == 0x1000 && parsed.inode == 42 && parsed.id == 7, "parse metadata");
    require(parsed.path == "/data/lib test.so" && parsed.permissions == "rw-p", "parse path and permissions");
    require(gs::detail::parseMapsLine("7f020000-7f030000 r-xp 00000000 00:00 0", parsed, 8), "parse pathless");
    require(parsed.path.empty() && parsed.kind == gs::RegionKind::Executable, "pathless code classification");
    std::istringstream maps("7f000000-7f010000 rw-p 00000000 00:00 0 [stack]\n7f020000-7f030000 r--p 00000000 00:00 0 /dev/ashmem/dalvik\n");
    std::vector<gs::Region> list; std::string error;
    require(gs::detail::parseMaps(maps, list, error) && list.size() == 2, "parse map list");
    require(list[0].kind == gs::RegionKind::Stack && list[1].kind == gs::RegionKind::Ashmem, "map classification");
}

class ScriptMapBackend final : public ggtool::script::detail::Backend {
    ggtool::script::detail::Module module_;
    TestBackend* data_ = nullptr;
public:
    explicit ScriptMapBackend(const std::vector<gs::Region>& regions, TestBackend* data = nullptr)
            : data_(data) {
        module_.name = "fixture";
        module_.path = "/fixture.so";
        module_.base = regions.front().start;
        module_.end = regions.back().end;
        for (const auto& region : regions) {
            module_.regions.push_back({region.start, region.end, region.permissions, region.path,
                                       region.fileOffset, region.inode});
        }
    }
    bool findModule(const std::string& name, ggtool::script::detail::Module& result, std::string& error) override {
        if (name != "fixture") { error = "missing"; return false; }
        result = module_; return true;
    }
    std::uintptr_t resolveExport(const ggtool::script::detail::Module&, const char*, std::string&) override { return 0; }
    bool read(std::uintptr_t address, void* output, std::size_t length, std::string& error) override {
        if (!data_) return false;
        const auto result = data_->read(address, output, length);
        if (result.bytes == length && result.error == 0) return true;
        error = "synthetic script read failed";
        return false;
    }
    bool write(std::uintptr_t address, const void* input, std::size_t length, std::string& error) override {
        if (!data_) return false;
        for (auto& item : data_->areas) {
            if (address < item->region.start || address >= item->region.end) continue;
            if (!gs::detail::isWritable(item->region)
                    || length > item->region.end - address) {
                error = "synthetic script write rejected";
                return false;
            }
            std::memcpy(reinterpret_cast<void*>(address), input, length);
            return true;
        }
        error = "synthetic script write outside mapping";
        return false;
    }
    bool scanU32(const ggtool::script::detail::Module&, ggtool::script::u32,
                 std::vector<std::uintptr_t>&, std::size_t, bool, std::string&) override { return false; }
};

void testModuleFactory() {
    TestBackend backend;
    gs::Region& rw = backend.add(256, "rw-p", "/fixture.so", 20);
    gs::Region& ro = backend.add(256, "r--p", "/fixture.so", 20, gs::RegionKind::Readable);
    backend.put(0, 0, 0x2468ACE1u);
    backend.put(1, 0, 0x2468ACE1u);
    ScriptMapBackend script({rw, ro});
    auto lib = ggtool::script::Library::find(script, "fixture");
    require(lib, "library find fixture");
    gs::SearchSpace rwOnly = gs::SearchSpace::module(lib.value());
    auto first = gs::detail::beginWithBackend(std::move(rwOnly), spec(gs::ValueType::U32, eq(0x2468ACE1u)), backend);
    require(first && first.value().summary().currentCount == 1, "module() defaults to writable only");
    gs::SearchSpace all = gs::SearchSpace::module(lib.value()).includeReadOnly();
    auto second = gs::detail::beginWithBackend(std::move(all), spec(gs::ValueType::U32, eq(0x2468ACE1u)), backend);
    require(second && second.value().summary().currentCount == 2, "includeReadOnly adds read-only module segment");
}

void testFailureEdges() {
    TestBackend backend;
    gs::Region& area = backend.add(128);
    backend.put(0, 0, 0x11223344u);
    auto open = begin(backend, {area}, spec(gs::ValueType::U32, eq(0x11223344u)));
    require(open, "failure-edge open");
    gs::Session session = std::move(open).value();
    backend.failAllReads = true;
    auto allFail = session.refine(eq(0x11223344u));
    require(!allFail && allFail.error().code == gs::Code::AllRegionsFailed, "all mapped reads fail is error");
    require(session.summary().currentCount == 1 && session.summary().generation == 1, "failed refine preserves session");
    backend.failAllReads = false;
    backend.mapsFail = true;
    auto maps = session.refine(eq(0x11223344u));
    require(!maps && maps.error().code == gs::Code::SearchIoFailed, "refine maps failure");
    backend.mapsFail = false;
    gs::ChangeCondition bad{gs::ChangeKind::DeltaInRange, std::nullopt, std::nullopt};
    auto invalidChange = session.refine(bad);
    require(!invalidChange && invalidChange.error().code == gs::Code::InvalidQuery, "delta needs bounds");
}

void testEasyMemoryFacade() {
    TestBackend backend;
    gs::Region& rw = backend.add(128, "rw-p", "/fixture.so", 20);
    gs::Region& ro = backend.add(64, "r--p", "/fixture.so", 20, gs::RegionKind::Readable);
    backend.put(0, 0, std::int8_t(-5));
    backend.put(0, 1, std::uint8_t(250));
    backend.put(0, 2, std::int16_t(-12345));
    backend.put(0, 4, std::uint16_t(54321));
    backend.put(0, 8, std::int32_t(-123456789));
    backend.put(0, 12, std::uint32_t(0xDEADBEEFu));
    backend.put(0, 16, std::int64_t(-123456789012345LL));
    backend.put(0, 24, std::uint64_t(0x0123456789ABCDEFULL));
    backend.put(0, 32, 1.5f);
    backend.put(0, 40, -123.25);
    backend.put(1, 0, std::uint32_t(0xDEADBEEFu));
    ScriptMapBackend script({rw, ro}, &backend);
    auto libraryResult = gg::Library::find(script, "fixture");
    require(static_cast<bool>(libraryResult), "easy library find");
    auto& library = libraryResult.value();
    const gm::Options defaults;
    bool ok = false;
    auto i8 = gm::detail::findUniqueWithBackend<std::int8_t>(library, std::int8_t(-5), defaults, backend);
    require(i8 && i8.value().address() == rw.start && i8.value().value() == -5, "easy I8");
    auto u8 = gm::detail::findUniqueWithBackend<std::uint8_t>(library, std::uint8_t(250), defaults, backend);
    require(u8 && u8.value().address() == rw.start + 1 && u8.value().value() == 250, "easy U8");
    auto i16 = gm::detail::findUniqueWithBackend<std::int16_t>(library, std::int16_t(-12345), defaults, backend);
    require(i16 && i16.value().address() == rw.start + 2 && i16.value().value() == -12345, "easy I16");
    auto u16 = gm::detail::findUniqueWithBackend<std::uint16_t>(library, std::uint16_t(54321), defaults, backend);
    require(u16 && u16.value().address() == rw.start + 4 && u16.value().value() == 54321, "easy U16");
    auto i32 = gm::detail::findUniqueWithBackend<std::int32_t>(library, std::int32_t(-123456789), defaults, backend);
    require(i32 && i32.value().address() == rw.start + 8 && i32.value().value() == -123456789, "easy I32");
    auto u32 = gm::detail::findUniqueWithBackend<std::uint32_t>(library, 0xDEADBEEFu, defaults, backend);
    // The same value is present in the read-only mapping; the convenience layer must not select it.
    require(u32 && u32.value().address() == rw.start + 12 && u32.value().value() == 0xDEADBEEFu,
            "easy U32 writable only");
    auto i64 = gm::detail::findUniqueWithBackend<std::int64_t>(library, std::int64_t(-123456789012345LL), defaults, backend);
    require(i64 && i64.value().address() == rw.start + 16 && i64.value().value() == -123456789012345LL, "easy I64");
    auto u64 = gm::detail::findUniqueWithBackend<std::uint64_t>(library, std::uint64_t(0x0123456789ABCDEFULL), defaults, backend);
    require(u64 && u64.value().address() == rw.start + 24 && u64.value().value() == 0x0123456789ABCDEFULL, "easy U64");
    auto f32 = gm::detail::findUniqueWithBackend<float>(library, 1.5f, defaults, backend);
    require(f32 && f32.value().address() == rw.start + 32 && f32.value().value() == 1.5f, "easy F32");
    auto f64 = gm::detail::findUniqueWithBackend<double>(library, -123.25, defaults, backend);
    require(f64 && f64.value().address() == rw.start + 40 && f64.value().value() == -123.25, "easy F64");
    ok = true;
    require(ok, "all scalar facade mappings");

    backend.put(0, 48, std::uint32_t(0xDEADBEEFu)); // now two writable candidates plus the read-only one
    auto no = gm::detail::findUniqueWithBackend<std::uint32_t>(library, std::uint32_t(0x12345678u), defaults, backend);
    require(!no && no.error().code == gg::Code::NoCandidate, "easy NoCandidate");
    auto many = gm::detail::findUniqueWithBackend<std::uint32_t>(library, 0xDEADBEEFu, defaults, backend);
    require(!many && many.error().code == gg::Code::Multiple, "easy Multiple");
    gm::Options one;
    one.limits.maxHits = 1;
    auto partial = gm::detail::findUniqueWithBackend<std::uint32_t>(library, 0xDEADBEEFu, one, backend);
    require(!partial && partial.error().code == gg::Code::PartialSession, "easy PartialSession");
    auto hostPublic = gm::findUnique<std::uint32_t>(library, 0xDEADBEEFu);
    require(!hostPublic && hostPublic.error().code == gg::Code::ReaderUnavailable, "easy host has no default reader");

    TestBackend writer;
    gs::Region& area = writer.add(128, "rw-p", "/fixture.so", 21);
    gs::Region& readOnly = writer.add(32, "r--p", "/fixture.so", 21, gs::RegionKind::Readable);
    writer.put(0, 0, 1121u);
    writer.put(0, 4, std::uint16_t(555));
    writer.put(0, 6, std::uint16_t(7));
    writer.put(0, 8, 1.5f);
    writer.put(0, 16, std::uint16_t(777));
    writer.put(0, 32, 0xDEADBEEFu);
    writer.put(0, 36, 0xDEADBEEFu);
    writer.put(0, 127, std::uint8_t(0xA5));
    writer.put(1, 0, 1121u); // same first value in read-only mapping, must be ignored
    ScriptMapBackend mapped({area, readOnly}, &writer);
    auto mappedResult = gg::Library::find(mapped, "fixture");
    require(static_cast<bool>(mappedResult), "easy writer library");
    auto& lib = mappedResult.value();
    auto hitResult = gm::detail::findUniqueWithBackend<std::uint32_t>(lib, 1121u, defaults, writer);
    require(static_cast<bool>(hitResult), "easy unique 1121");
    auto& hit = hitResult.value();
    require(hit.address() == area.start && hit.value() == 1121u, "easy hit snapshot");
    auto same = hit.read<std::uint32_t>();
    require(same && same.value() == 1121u, "easy read matched field");
    auto neighbor = hit.read<std::uint16_t>(16);
    require(neighbor && neighbor.value() == 777, "easy offset read");
    auto changedOffset = hit.patch<std::uint16_t>(16, neighbor.value(), 888);
    require(changedOffset && changedOffset.value().before == 777 && changedOffset.value().after == 888
            && changedOffset.value().address == area.start + 16, "easy offset patch");
    auto cross = hit.read<std::uint16_t>(127);
    require(!cross && cross.error().code == gg::Code::InvalidOffset, "easy offset cannot cross region");
    auto badPatch = hit.patch<std::uint16_t>(127, std::uint16_t(0), std::uint16_t(1));
    require(!badPatch && badPatch.error().code == gg::Code::InvalidOffset
            && writer.area(0).storage[127] == 0xA5, "easy bad patch has no side effect");
    auto overflow = hit.read<std::uint8_t>(std::numeric_limits<std::uintptr_t>::max());
    require(!overflow && overflow.error().code == gg::Code::InvalidOffset, "easy offset overflow");
    auto changedSame = hit.patch(1121u, 12648430u);
    require(changedSame && changedSame.value().before == 1121u && changedSame.value().after == 12648430u,
            "easy same-address patch");
    require(hit.value() == 1121u, "easy Found keeps matched snapshot");
    auto replaced = gm::detail::replaceUniqueWithBackend<std::uint32_t>(lib, 12648430u, 42u, defaults, writer);
    require(replaced && replaced.value().before == 12648430u && replaced.value().after == 42u,
            "easy replaceUnique");
    auto fresh = gm::detail::findUniqueWithBackend<std::uint32_t>(lib, 42u, defaults, writer);
    require(static_cast<bool>(fresh), "easy replace reread");
    writer.put(0, 0, 99u);
    auto stale = fresh.value().patch(42u, 123u);
    require(!stale && stale.error().code == gg::Code::UnexpectedValue, "easy stale old value rejected");
    std::uint32_t observed = 0;
    std::memcpy(&observed, writer.area(0).storage.get(), sizeof(observed));
    require(observed == 99u, "easy stale patch did not write");

    // Restore a small typed structure and exercise the ergonomic group builders.
    writer.put(0, 0, 1121u);
    writer.put(0, 4, std::uint16_t(555));
    writer.put(0, 16, std::uint16_t(777));
    gm::Options stride;
    stride.alignment = gs::Alignment::Stride;
    stride.stride = 2;
    auto group = gm::detail::findGroupWithBackend<std::uint32_t>(lib, {
            gm::lt<std::uint16_t>(6, std::uint16_t(10)),
            gm::eq<std::uint16_t>(4, std::uint16_t(555)),
            gm::inRange<float>(8, 1.0f, 2.0f),
            gm::eq<std::uint32_t>(0, 1121u)
    }, stride, writer);
    require(static_cast<bool>(group), "easy findGroup sorts and matches");
    require(group.value().address() == area.start && group.value().value() == 1121u, "easy group primary hit");
    auto groupedOld = group.value().read<std::uint16_t>(16);
    require(groupedOld && groupedOld.value() == 777, "easy group offset read");
    auto groupedChange = group.value().patch<std::uint16_t>(16, groupedOld.value(), 889);
    require(groupedChange && groupedChange.value().after == 889, "easy group offset patch");
    auto wrongType = gm::detail::findGroupWithBackend<std::uint16_t>(lib, {
            gm::eq<std::uint32_t>(0, 1121u), gm::eq<std::uint16_t>(4, std::uint16_t(555))
    }, defaults, writer);
    require(!wrongType && wrongType.error().code == gg::Code::InvalidQuery, "easy group first type required");
    const auto helpers = {gm::eq<std::uint32_t>(0, 1u), gm::ne<std::uint32_t>(0, 1u),
            gm::le<std::uint32_t>(0, 1u), gm::gt<std::uint32_t>(0, 1u),
            gm::ge<std::uint32_t>(0, 1u), gm::outOfRange<std::uint32_t>(0, 1u, 2u),
            gm::bitEq<std::uint32_t>(0, 1u), gm::bitNotEq<std::uint32_t>(0, 1u),
            gm::token<std::uint32_t>(0, gs::Compare::Eq, 1u)};
    require(helpers.size() == 9, "easy token helper family");
}

void testPatternsAndBytes() {
    TestBackend backend;
    gs::Region& area = backend.add(256);
    backend.put(0, 0, 1121u);
    backend.put(0, 4, 555u);
    backend.put(0, 8, 79u);
    backend.put(0, 12, 888u);
    backend.put(0, 32, 1121u);
    backend.put(0, 36, 556u);
    backend.put(0, 40, 79u);
    gs::Pattern numeric;
    numeric.spanBytes = 12;
    numeric.tokens = {
        {0, gs::ValueType::U32, gs::Compare::Eq, gs::Value(1121u), std::nullopt},
        {4, gs::ValueType::U32, gs::Compare::Eq, gs::Value(555u), std::nullopt},
        {8, gs::ValueType::U32, gs::Compare::Eq, gs::Value(79u), std::nullopt}
    };
    gs::Limits limits{32, 4096, std::chrono::milliseconds(5000)};
    auto exact = gs::detail::beginPatternWithBackend(gs::SearchSpace::fromRegions({area}),
            numeric, gs::Alignment::Natural, limits, backend);
    require(exact, "pattern begin");
    require(exact.value().summary().currentCount == 1, "pattern rejects near miss");
    const auto patternHit = exact.value().page(0, 1).value().hits.front();
    require(patternHit.address == area.start && patternHit.type == gs::ValueType::U32
            && patternHit.value == gs::Value(1121u), "pattern hit records primary token");

    backend.put(0, 64, std::uint16_t(0xBEEF));
    backend.put(0, 68, 1.5f);
    backend.put(0, 72, std::uint8_t(0x7E));
    gs::Pattern mixed;
    mixed.spanBytes = 9;
    mixed.tokens = {
        {0, gs::ValueType::U16, gs::Compare::Eq, gs::Value(std::uint16_t(0xBEEF)), std::nullopt},
        {4, gs::ValueType::F32, gs::Compare::Eq, gs::Value(1.5f), std::nullopt},
        {8, gs::ValueType::U8, gs::Compare::Eq, gs::Value(std::uint8_t(0x7E)), std::nullopt}
    };
    auto mixedResult = gs::detail::beginPatternWithBackend(gs::SearchSpace::fromRegions({area}),
            mixed, gs::Alignment::Natural, limits, backend);
    require(mixedResult && mixedResult.value().summary().currentCount == 1, "mixed-width wildcard group");
    require(mixedResult.value().page(0, 1).value().hits.front().address == area.start + 64,
            "mixed pattern address");

    const std::size_t readsBeforeInvalid = backend.readCalls;
    gs::Pattern invalid = numeric;
    invalid.tokens.front().byteOffset = 4;
    auto badStart = gs::detail::beginPatternWithBackend(gs::SearchSpace::fromRegions({area}),
            invalid, gs::Alignment::Natural, limits, backend);
    require(!badStart && badStart.error().code == gs::Code::InvalidQuery, "pattern must start at zero");
    invalid = numeric;
    invalid.tokens[1].byteOffset = 2;
    auto overlap = gs::detail::beginPatternWithBackend(gs::SearchSpace::fromRegions({area}),
            invalid, gs::Alignment::Natural, limits, backend);
    require(!overlap && overlap.error().code == gs::Code::InvalidQuery, "overlapping pattern tokens rejected");
    invalid = numeric;
    invalid.spanBytes = 8;
    auto outside = gs::detail::beginPatternWithBackend(gs::SearchSpace::fromRegions({area}),
            invalid, gs::Alignment::Natural, limits, backend);
    require(!outside && outside.error().code == gs::Code::InvalidQuery, "token outside span rejected");
    invalid = numeric;
    invalid.tokens[0].first = gs::Value(std::uint16_t(1));
    auto incompatible = gs::detail::beginPatternWithBackend(gs::SearchSpace::fromRegions({area}),
            invalid, gs::Alignment::Natural, limits, backend);
    require(!incompatible && incompatible.error().code == gs::Code::InvalidQuery, "pattern token type enforced");
    invalid = gs::Pattern{};
    require(!gs::detail::beginPatternWithBackend(gs::SearchSpace::fromRegions({area}),
            invalid, gs::Alignment::Natural, limits, backend), "empty pattern rejected");
    invalid = numeric;
    invalid.tokens.assign(65, numeric.tokens.front());
    require(!gs::detail::beginPatternWithBackend(gs::SearchSpace::fromRegions({area}),
            invalid, gs::Alignment::Natural, limits, backend), "too many pattern tokens rejected");
    require(backend.readCalls == readsBeforeInvalid, "invalid patterns never touch memory");

    backend.put(0, 128, std::uint8_t(0xDE));
    backend.put(0, 129, std::uint8_t(0xAD));
    backend.put(0, 130, std::uint8_t(0xBE));
    backend.put(0, 131, std::uint8_t(0xEF));
    gs::BytePattern bytes;
    bytes.bytes = {0xDE, 0xAD, 0x0E, 0xEF};
    bytes.mask = {0xFF, 0xFF, 0x0F, 0xFF};
    auto bytesResult = gs::detail::beginBytesWithBackend(gs::SearchSpace::fromRegions({area}),
            bytes, gs::Alignment::Byte, limits, backend);
    require(bytesResult && bytesResult.value().summary().currentCount == 1, "masked bytes count");
    const auto byteHit = bytesResult.value().page(0, 1).value().hits.front();
    require(byteHit.address == area.start + 128 && byteHit.type == gs::ValueType::U8
            && byteHit.value == gs::Value(std::uint8_t(0xDE)), "masked bytes hit");
    gs::BytePattern badMask = bytes;
    badMask.mask.pop_back();
    require(!gs::detail::beginBytesWithBackend(gs::SearchSpace::fromRegions({area}),
            badMask, gs::Alignment::Byte, limits, backend), "mask length enforced");
    gs::BytePattern empty;
    require(!gs::detail::beginBytesWithBackend(gs::SearchSpace::fromRegions({area}),
            empty, gs::Alignment::Byte, limits, backend), "empty byte pattern rejected");

    TestBackend large;
    const std::size_t size = gs::kScanChunkBytes + 64;
    gs::Region& big = large.add(size);
    const std::size_t boundary = gs::kScanChunkBytes - 4;
    large.put(0, boundary, 1121u);
    large.put(0, boundary + 4, 555u);
    large.put(0, boundary + 8, 79u);
    gs::Limits largeLimits{32, size, std::chrono::milliseconds(5000)};
    auto crossed = gs::detail::beginPatternWithBackend(gs::SearchSpace::fromRegions({big}),
            numeric, gs::Alignment::Natural, largeLimits, large);
    require(crossed && crossed.value().summary().currentCount == 1, "pattern crossing chunk boundary");
    require(crossed.value().page(0, 1).value().hits.front().address == big.start + boundary,
            "cross-chunk pattern address");

    TestBackend byteStride;
    gs::Region& bytesArea = byteStride.add(256);
    const std::array<std::uint8_t, 4> rawBytes{0x12, 0x34, 0x56, 0x78};
    for (std::size_t i = 0; i < rawBytes.size(); ++i) {
        byteStride.put(0, 129 + i, rawBytes[i]);
        byteStride.put(0, 134 + i, rawBytes[i]);
    }
    gs::BytePattern exactBytes{std::vector<std::uint8_t>(rawBytes.begin(), rawBytes.end()),
                               std::vector<std::uint8_t>(4, 0xFF)};
    auto allBytePositions = gs::detail::beginBytesWithBackend(gs::SearchSpace::fromRegions({bytesArea}),
            exactBytes, gs::Alignment::Byte, limits, byteStride);
    require(allBytePositions && allBytePositions.value().summary().currentCount == 2,
            "Byte alignment sees both byte windows");
    auto evenBytes = gs::detail::beginBytesWithBackend(gs::SearchSpace::fromRegions({bytesArea}),
            exactBytes, gs::Alignment::Stride, 2, limits, byteStride);
    require(evenBytes && evenBytes.value().summary().currentCount == 1, "byte pattern stride is honored");
    require(evenBytes.value().page(0, 1).value().hits.front().address == bytesArea.start + 134,
            "byte pattern stride address");
    auto zeroByteStride = gs::detail::beginBytesWithBackend(gs::SearchSpace::fromRegions({bytesArea}),
            exactBytes, gs::Alignment::Stride, 0, limits, byteStride);
    require(!zeroByteStride && zeroByteStride.error().code == gs::Code::InvalidQuery,
            "zero byte-pattern stride rejected");

    TestBackend patternStride;
    gs::Region& strideArea = patternStride.add(128);
    patternStride.put(0, 4, 1121u);
    patternStride.put(0, 8, 555u);
    patternStride.put(0, 12, 79u);
    auto alignedPattern = gs::detail::beginPatternWithBackend(gs::SearchSpace::fromRegions({strideArea}),
            numeric, gs::Alignment::Natural, limits, patternStride);
    require(alignedPattern && alignedPattern.value().summary().currentCount == 1, "natural pattern ignores stride offset");
    auto stridedPattern = gs::detail::beginPatternWithBackend(gs::SearchSpace::fromRegions({strideArea}),
            numeric, gs::Alignment::Stride, 8, limits, patternStride);
    require(stridedPattern && stridedPattern.value().summary().currentCount == 0, "typed pattern stride is honored");
    patternStride.put(0, 16, 1121u);
    patternStride.put(0, 20, 555u);
    patternStride.put(0, 24, 79u);
    auto stridedPatternHit = gs::detail::beginPatternWithBackend(gs::SearchSpace::fromRegions({strideArea}),
            numeric, gs::Alignment::Stride, 8, limits, patternStride);
    require(stridedPatternHit && stridedPatternHit.value().summary().currentCount == 1
            && stridedPatternHit.value().page(0, 1).value().hits.front().address == strideArea.start + 16,
            "strided typed pattern finds the matching stride address");
    auto zeroPatternStride = gs::detail::beginPatternWithBackend(gs::SearchSpace::fromRegions({strideArea}),
            numeric, gs::Alignment::Stride, 0, limits, patternStride);
    require(!zeroPatternStride && zeroPatternStride.error().code == gs::Code::InvalidQuery,
            "zero typed-pattern stride rejected");
}

void testChangeEdgeSemantics() {
    TestBackend unsignedWrap;
    gs::Region& u = unsignedWrap.add(8);
    unsignedWrap.put(0, 0, std::numeric_limits<std::uint32_t>::max());
    auto wrapResult = begin(unsignedWrap, {u}, spec(gs::ValueType::U32, eq(std::numeric_limits<std::uint32_t>::max())));
    require(wrapResult, "wrap edge begin");
    auto wrap = std::move(wrapResult).value();
    unsignedWrap.put(0, 0, 0u);
    auto notGained = wrap.refine(gs::ChangeCondition{gs::ChangeKind::Increased, std::nullopt, std::nullopt});
    require(notGained && notGained.value().currentCount == 0, "unsigned wrap is not an increase");
    unsignedWrap.put(0, 0, std::numeric_limits<std::uint32_t>::max());
    auto wrapAgain = begin(unsignedWrap, {u}, spec(gs::ValueType::U32, eq(std::numeric_limits<std::uint32_t>::max())));
    require(wrapAgain, "wrap second begin");
    auto wrapSecond = std::move(wrapAgain).value();
    unsignedWrap.put(0, 0, 0u);
    auto lost = wrapSecond.refine(gs::ChangeCondition{gs::ChangeKind::Decreased, std::nullopt, std::nullopt});
    require(lost && lost.value().currentCount == 1, "unsigned wrap compares declared order");

    TestBackend signedBytes;
    gs::Region& s = signedBytes.add(8);
    signedBytes.put(0, 0, std::int8_t(-1));
    auto signedResult = begin(signedBytes, {s}, spec(gs::ValueType::I8, eq(std::int8_t(-1))));
    require(signedResult, "signed edge begin");
    auto signedSession = std::move(signedResult).value();
    signedBytes.put(0, 0, std::int8_t(0));
    auto signedIncrease = signedSession.refine(gs::ChangeCondition{gs::ChangeKind::Increased, std::nullopt, std::nullopt});
    require(signedIncrease && signedIncrease.value().currentCount == 1, "signed -1 to 0 is increase");

    TestBackend nanBackend;
    gs::Region& nanArea = nanBackend.add(16);
    const float nan = std::numeric_limits<float>::quiet_NaN();
    nanBackend.put(0, 0, nan);
    auto nanOpen = [&]() {
        auto result = begin(nanBackend, {nanArea}, spec(gs::ValueType::F32,
                gs::Condition{gs::Compare::BitEqual, gs::Value(nan), std::nullopt}));
        require(result, "NaN baseline begin");
        return std::move(result).value();
    };
    auto nanSame = nanOpen();
    auto notUnchanged = nanSame.refine(gs::ChangeCondition{gs::ChangeKind::Unchanged, std::nullopt, std::nullopt});
    require(notUnchanged && notUnchanged.value().currentCount == 0, "NaN is never unchanged under IEEE Eq");
    auto nanChanged = nanOpen();
    auto changedNan = nanChanged.refine(gs::ChangeCondition{gs::ChangeKind::Changed, std::nullopt, std::nullopt});
    require(changedNan && changedNan.value().currentCount == 1, "NaN is changed under IEEE Ne");
    auto nanOrdered = nanOpen();
    auto nanIncrease = nanOrdered.refine(gs::ChangeCondition{gs::ChangeKind::Increased, std::nullopt, std::nullopt});
    require(nanIncrease && nanIncrease.value().currentCount == 0, "NaN has no increase order");

    TestBackend outside;
    gs::Region& o = outside.add(8);
    outside.put(0, 0, 1.0f);
    auto floatResult = begin(outside, {o}, spec(gs::ValueType::F32, eq(1.0f)));
    require(floatResult, "float delta begin");
    auto floatSession = std::move(floatResult).value();
    outside.put(0, 0, 1.25f);
    auto insideFloat = floatSession.refine(gs::ChangeCondition{
            gs::ChangeKind::DeltaInRange, gs::Value(0.2f), gs::Value(0.3f)});
    require(insideFloat && insideFloat.value().currentCount == 1, "float delta range");
    outside.put(0, 0, 1.0f);
    auto floatOutsideResult = begin(outside, {o}, spec(gs::ValueType::F32, eq(1.0f)));
    require(floatOutsideResult, "float outside begin");
    auto floatOutsideSession = std::move(floatOutsideResult).value();
    outside.put(0, 0, 1.25f);
    auto outsideFloat = floatOutsideSession.refine(gs::ChangeCondition{
            gs::ChangeKind::DeltaOutsideRange, gs::Value(-0.1f), gs::Value(0.1f)});
    require(outsideFloat && outsideFloat.value().currentCount == 1, "float delta outside");
}

} // namespace

int main() {
    std::cout << std::unitbuf;
    try {
        testTypes();
        std::cout << "types: PASS\n";
        testNumericBoundaries();
        std::cout << "numeric boundaries: PASS\n";
        testAlignmentAndVariantSafety();
        std::cout << "alignment: PASS\n";
        testKnownConditionsAndFloats();
        std::cout << "conditions/floats: PASS\n";
        testValidationAndReaderFailure();
        std::cout << "validation/reader: PASS\n";
        testLimitsAndCancellation();
        std::cout << "limits/cancel: PASS\n";
        testPartialReadAndMultipleRegions();
        std::cout << "partial/multiple: PASS\n";
        testRefinePagesAndChanges();
        std::cout << "refine/pages: PASS\n";
        testChangeKindsAndUnknown();
        std::cout << "change/unknown: PASS\n";
        testViewClearAndMappingLoss();
        std::cout << "view/clear/mapping: PASS\n";
        testSearchSpaceAndParsing();
        std::cout << "space/maps: PASS\n";
        testModuleFactory();
        std::cout << "module: PASS\n";
        testEasyMemoryFacade();
        std::cout << "easy memory facade: PASS\n";
        testFailureEdges();
        std::cout << "failure edges: PASS\n";
        testPatternsAndBytes();
        std::cout << "patterns/bytes: PASS\n";
        testChangeEdgeSemantics();
        std::cout << "change edges: PASS\n";
        std::cout << "SEARCH CORE TESTS PASS\n";
        return 0;
    } catch (const std::exception& error) {
        std::cerr << error.what() << "\n";
        return 1;
    }
}
