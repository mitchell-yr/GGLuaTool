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
    gg::search::Region region;
    bool mapped = true;
    std::optional<std::size_t> partialFailureBytes;
    int forcedError = 0;
};

class TestBackend final : public gg::search::detail::Backend {
public:
    std::vector<std::unique_ptr<TestArea>> areas;
    bool ready_ = true;
    bool mapsFail = false;
    bool failAllReads = false;
    std::uint64_t clock = 0;
    std::uint64_t tick = 0;
    std::size_t readCalls = 0;
    std::size_t invalidReads = 0;
    gg::search::CancellationToken* cancelAfterRead = nullptr;

    gg::search::Region& add(std::size_t size, const std::string& permissions = "rw-p",
                    const std::string& path = "/fixture.so", std::uint64_t inode = 1,
                    gg::search::RegionKind kind = gg::search::RegionKind::Writable) {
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
        gg::search::Region& region = area->region;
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

    bool snapshot(std::vector<gg::search::Region>& out, std::string& error) override {
        if (mapsFail) { error = "synthetic maps failure"; return false; }
        out.clear();
        for (const auto& item : areas) {
            if (!item->mapped) continue;
            gg::search::Region region = item->region;
            region.id = static_cast<std::uint32_t>(out.size() + 1);
            out.push_back(std::move(region));
        }
        error.clear();
        return true;
    }

    gg::search::detail::ReadResult read(std::uintptr_t address, void* output,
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
        if (!found->mapped || !gg::search::detail::isReadable(found->region)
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

gg::search::Condition eq(gg::search::Value value) { return gg::search::Condition{gg::search::Compare::Eq, std::move(value), std::nullopt}; }
gg::search::Condition range(gg::search::Value low, gg::search::Value high) {
    return gg::search::Condition{gg::search::Compare::InRange, std::move(low), std::move(high)};
}

gg::search::SearchSpec spec(gg::search::ValueType type, gg::search::Condition condition) {
    gg::search::SearchSpec value;
    value.type = type;
    value.condition = std::move(condition);
    value.limits.maxHits = 256;
    value.limits.maxBytes = 1024 * 1024;
    value.limits.deadline = std::chrono::milliseconds(5000);
    return value;
}

gg::search::ResultValue<gg::search::Session> begin(TestBackend& backend, const std::vector<gg::search::Region>& regions,
                                   const gg::search::SearchSpec& value,
                                   const gg::search::CancellationToken& cancel = gg::search::CancellationToken()) {
    return gg::search::detail::beginWithBackend(gg::search::SearchSpace::fromRegions(regions), value, backend, cancel);
}

template<class T>
bool same(const gg::search::Value& value, T expected) {
    return std::holds_alternative<T>(value) && std::get<T>(value) == expected;
}

void testTypes() {
    TestBackend backend;
    for (unsigned raw = 0; raw <= static_cast<unsigned>(gg::search::ValueType::F64); ++raw) {
        const gg::search::ValueType type = static_cast<gg::search::ValueType>(raw);
        const std::size_t width = gg::search::detail::typeSize(type);
        gg::search::Region& region = backend.add(512, "rw-p", "/types.so", 10 + raw);
        backend.fill(backend.areas.size() - 1, static_cast<Bytes>(0xA5));
        const std::size_t offset = 64;
        gg::search::Value expected{};
        switch (type) {
            case gg::search::ValueType::I8: expected = std::int8_t(-101); break;
            case gg::search::ValueType::U8: expected = std::uint8_t(0xFE); break;
            case gg::search::ValueType::I16: expected = std::int16_t(-12345); break;
            case gg::search::ValueType::U16: expected = std::uint16_t(0xBEEF); break;
            case gg::search::ValueType::I32: expected = std::int32_t(-123456789); break;
            case gg::search::ValueType::U32: expected = std::uint32_t(0xDEADBEEFu); break;
            case gg::search::ValueType::I64: expected = std::int64_t(-1234567890123LL); break;
            case gg::search::ValueType::U64: expected = std::uint64_t(0xFEDCBA9876543210ULL); break;
            case gg::search::ValueType::F32: expected = -123.5f; break;
            case gg::search::ValueType::F64: expected = 0.33333333333333331; break;
        }
        std::visit([&](auto current) { backend.put(backend.areas.size() - 1, offset, current); }, expected);
        const auto result = begin(backend, {region}, spec(type, eq(expected)));
        require(result, "typed begin");
        const auto& session = result.value();
        const auto summary = session.summary();
        require(summary.completeness == gg::search::Completeness::Complete, "typed complete");
        require(summary.moreMatches == gg::search::MoreMatches::No, "typed more no");
        require(summary.currentCount == 1, "typed count one");
        const auto page = session.page(0, 8);
        require(page && page.value().hits.size() == 1, "typed page");
        const gg::search::Hit& hit = page.value().hits.front();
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
void integerBoundaryCase(const char* label, gg::search::ValueType type, T low, T high) {
    TestBackend backend;
    gg::search::Region& region = backend.add(3 * sizeof(T));
    backend.put(0, 0, low);
    backend.put(0, sizeof(T), high);
    backend.put(0, 2 * sizeof(T), T(42));
    for (std::size_t index = 0; index < 2; ++index) {
        const T expected = index == 0 ? low : high;
        auto result = begin(backend, {region}, spec(type, eq(gg::search::Value(expected))));
        require(result, label);
        require(result.value().summary().currentCount == 1, label);
        require(result.value().page(0, 1).value().hits.front().address
                == region.start + index * sizeof(T), label);
    }
}

template<class T>
void floatBoundaryCase(const char* label, gg::search::ValueType type) {
    TestBackend backend;
    const std::array<T, 8> values{
        std::numeric_limits<T>::infinity(), -std::numeric_limits<T>::infinity(),
        std::numeric_limits<T>::max(), std::numeric_limits<T>::lowest(),
        std::numeric_limits<T>::denorm_min(), T(-0.0), T(0.0),
        std::numeric_limits<T>::quiet_NaN()
    };
    gg::search::Region& region = backend.add(values.size() * sizeof(T));
    for (std::size_t index = 0; index < values.size(); ++index)
        backend.put(0, index * sizeof(T), values[index]);
    const std::array<std::size_t, 8> expectedCount{1, 1, 1, 1, 1, 2, 2, 0};
    for (std::size_t index = 0; index < values.size(); ++index) {
        auto result = begin(backend, {region}, spec(type, eq(gg::search::Value(values[index]))));
        require(result, label);
        require(result.value().summary().currentCount == expectedCount[index], label);
        if (expectedCount[index] == 1) {
            const auto page = result.value().page(0, 2);
            require(page && page.value().hits.front().address == region.start + index * sizeof(T), label);
        }
    }
}

void testNumericBoundaries() {
    integerBoundaryCase<std::int8_t>("I8 min/max", gg::search::ValueType::I8,
                                     std::numeric_limits<std::int8_t>::min(),
                                     std::numeric_limits<std::int8_t>::max());
    integerBoundaryCase<std::uint8_t>("U8 min/max", gg::search::ValueType::U8, 0u, 0xFFu);
    integerBoundaryCase<std::int16_t>("I16 min/max", gg::search::ValueType::I16,
                                      std::numeric_limits<std::int16_t>::min(),
                                      std::numeric_limits<std::int16_t>::max());
    integerBoundaryCase<std::uint16_t>("U16 min/max", gg::search::ValueType::U16, 0u, 0xFFFFu);
    integerBoundaryCase<std::int32_t>("I32 min/max", gg::search::ValueType::I32,
                                      std::numeric_limits<std::int32_t>::min(),
                                      std::numeric_limits<std::int32_t>::max());
    integerBoundaryCase<std::uint32_t>("U32 min/max", gg::search::ValueType::U32, 0u, 0xFFFFFFFFu);
    integerBoundaryCase<std::int64_t>("I64 min/max", gg::search::ValueType::I64,
                                      std::numeric_limits<std::int64_t>::min(),
                                      std::numeric_limits<std::int64_t>::max());
    integerBoundaryCase<std::uint64_t>("U64 min/max", gg::search::ValueType::U64, 0ull,
                                       std::numeric_limits<std::uint64_t>::max());
    floatBoundaryCase<float>("F32 infinities/finite limits/subnormal/signed zero/NaN", gg::search::ValueType::F32);
    floatBoundaryCase<double>("F64 infinities/finite limits/subnormal/signed zero/NaN", gg::search::ValueType::F64);
}

void testAlignmentAndVariantSafety() {
    TestBackend backend;
    gg::search::Region& region = backend.add(512);
    const std::uint32_t target = 0x6A09E667u;
    const std::size_t unaligned = 66;
    backend.put(0, unaligned, target);
    auto natural = begin(backend, {region}, spec(gg::search::ValueType::U32, eq(target)));
    require(natural, "natural begin");
    require(natural.value().summary().currentCount == 0, "natural skips unaligned");
    require(natural.value().summary().completeness == gg::search::Completeness::Complete, "natural complete zero");
    require(natural.value().summary().moreMatches == gg::search::MoreMatches::No, "natural more no");
    gg::search::SearchSpec byte = spec(gg::search::ValueType::U32, eq(target));
    byte.alignment = gg::Alignment::Byte;
    auto bytes = begin(backend, {region}, byte);
    require(bytes && bytes.value().summary().currentCount == 1, "byte alignment finds unaligned");
    require(bytes.value().page(0, 1).value().hits.front().address == region.start + unaligned, "unaligned address");
    gg::search::SearchSpec stride = spec(gg::search::ValueType::U32, eq(target));
    stride.alignment = gg::Alignment::Stride;
    stride.stride = 2;
    auto strided = begin(backend, {region}, stride);
    require(strided && strided.value().summary().currentCount == 1, "stride starts at absolute multiple");
    stride.stride = 0;
    require(!begin(backend, {region}, stride), "zero stride rejected");
}

void testKnownConditionsAndFloats() {
    TestBackend backend;
    gg::search::Region& region = backend.add(24);
    for (std::uint32_t i = 0; i < 6; ++i) backend.put(0, i * 4, (i + 1) * 10u);
    auto check = [&](gg::search::Compare compare, std::uint32_t low, std::optional<std::uint32_t> high,
                     std::size_t expected) {
        gg::search::Condition condition{compare, gg::search::Value(low), std::nullopt};
        if (high) condition.second = gg::search::Value(*high);
        auto result = begin(backend, {region}, spec(gg::search::ValueType::U32, condition));
        require(result, "known condition begin");
        require(result.value().summary().currentCount == expected, "known condition count");
    };
    check(gg::search::Compare::Eq, 30, std::nullopt, 1);
    check(gg::search::Compare::Ne, 30, std::nullopt, 5);
    check(gg::search::Compare::Lt, 30, std::nullopt, 2);
    check(gg::search::Compare::Le, 30, std::nullopt, 3);
    check(gg::search::Compare::Gt, 40, std::nullopt, 2);
    check(gg::search::Compare::Ge, 40, std::nullopt, 3);
    check(gg::search::Compare::InRange, 20, 40u, 3);
    check(gg::search::Compare::OutOfRange, 20, 40u, 3);

    TestBackend floats;
    gg::search::Region& area = floats.add(24);
    for (std::size_t offset = 0; offset < 24; offset += 4) floats.put(0, offset, 1.0f);
    const float positiveZero = 0.0f;
    const float negativeZero = -0.0f;
    const float nan = std::numeric_limits<float>::quiet_NaN();
    floats.put(0, 4, positiveZero);
    floats.put(0, 12, negativeZero);
    floats.put(0, 20, nan);
    auto numeric = begin(floats, {area}, spec(gg::search::ValueType::F32, eq(positiveZero)));
    require(numeric && numeric.value().summary().currentCount == 2, "IEEE Eq treats signed zero equal");
    auto bits = begin(floats, {area}, spec(gg::search::ValueType::F32,
            gg::search::Condition{gg::search::Compare::BitEqual, gg::search::Value(positiveZero), std::nullopt}));
    require(bits && bits.value().summary().currentCount == 1, "BitEqual distinguishes signed zero");
    auto nanSearch = begin(floats, {area}, spec(gg::search::ValueType::F32,
            gg::search::Condition{gg::search::Compare::BitEqual, gg::search::Value(nan), std::nullopt}));
    require(nanSearch && nanSearch.value().summary().currentCount == 1, "BitEqual finds NaN bits");
    auto eqNan = begin(floats, {area}, spec(gg::search::ValueType::F32, eq(nan)));
    require(eqNan && eqNan.value().summary().currentCount == 0, "NaN never equals");
    auto orderNan = begin(floats, {area}, spec(gg::search::ValueType::F32,
            gg::search::Condition{gg::search::Compare::OutOfRange, gg::search::Value(0.0f), gg::search::Value(1.0f)}));
    require(orderNan && orderNan.value().summary().currentCount == 0, "NaN is not outside an ordered range");
}

void testValidationAndReaderFailure() {
    TestBackend backend;
    gg::search::Region& region = backend.add(64);
    std::vector<gg::search::Region> regions{region};
    auto invalid = begin(backend, regions, spec(gg::search::ValueType::U32, eq(gg::search::Value(1u))));
    gg::search::SearchSpec wrongVariant = spec(gg::search::ValueType::U32, eq(gg::search::Value(1u)));
    wrongVariant.type = gg::search::ValueType::F32;
    invalid = begin(backend, regions, wrongVariant);
    require(!invalid && invalid.error().code == gg::search::Code::InvalidQuery, "type mismatch rejected");
    auto reversed = begin(backend, regions, spec(gg::search::ValueType::U32, range(20u, 10u)));
    require(!reversed && reversed.error().code == gg::search::Code::InvalidQuery, "reversed range rejected");
    gg::search::SearchSpec missing = spec(gg::search::ValueType::U32, gg::search::Condition{gg::search::Compare::InRange, gg::search::Value(1u), std::nullopt});
    require(!begin(backend, regions, missing), "range missing second rejected");
    gg::search::SearchSpec zero = spec(gg::search::ValueType::U32, eq(1u)); zero.limits.maxHits = 0;
    require(!begin(backend, regions, zero), "zero maxHits rejected");
    zero.limits.maxHits = gg::search::kHardMaxHits + 1;
    require(!begin(backend, regions, zero), "over hard maxHits rejected");
    gg::search::SearchSpec tooManyBytes = spec(gg::search::ValueType::U32, eq(1u)); tooManyBytes.limits.maxBytes = gg::search::kHardMaxBytes + 1;
    require(!begin(backend, regions, tooManyBytes), "over hard bytes rejected");
    gg::search::SearchSpec tooLong = spec(gg::search::ValueType::U32, eq(1u));
    tooLong.limits.deadline = std::chrono::milliseconds(gg::search::kHardMaxDeadlineMs + 1);
    require(!begin(backend, regions, tooLong), "over hard deadline rejected");
    require(!begin(backend, {}, spec(gg::search::ValueType::U32, eq(1u))), "empty space rejected");
    gg::search::Region denied = region; denied.permissions = "---p";
    require(!begin(backend, {denied}, spec(gg::search::ValueType::U32, eq(1u))), "unreadable region rejected");
    backend.ready_ = false;
    auto unavailable = begin(backend, regions, spec(gg::search::ValueType::U32, eq(1u)));
    require(!unavailable && unavailable.error().code == gg::search::Code::ReaderUnavailable, "reader unavailable is error");
    backend.ready_ = true;
    backend.mapsFail = true;
    auto maps = begin(backend, regions, spec(gg::search::ValueType::U32, eq(1u)));
    require(!maps && maps.error().code == gg::search::Code::SearchIoFailed, "maps failure reported");
}

void testLimitsAndCancellation() {
    TestBackend backend;
    gg::search::Region& region = backend.add(256);
    for (std::size_t i = 0; i < 20; ++i) backend.put(0, i * 4, 7u);
    gg::search::SearchSpec exact = spec(gg::search::ValueType::U32, eq(7u)); exact.limits.maxHits = 20;
    auto complete = begin(backend, {region}, exact);
    require(complete && complete.value().summary().currentCount == 20, "exact maxHits retains all");
    require(complete.value().summary().completeness == gg::search::Completeness::Complete, "exact maxHits is complete");
    require(complete.value().summary().moreMatches == gg::search::MoreMatches::No, "exact maxHits more no");
    exact.limits.maxHits = 19;
    auto cut = begin(backend, {region}, exact);
    require(cut && cut.value().summary().currentCount == 19, "maxHits truncates storage");
    require(cut.value().summary().stopReason == gg::search::StopReason::HitLimit, "hit limit reason");
    require(cut.value().summary().completeness == gg::search::Completeness::Partial, "hit limit partial");
    require(cut.value().summary().moreMatches == gg::search::MoreMatches::Yes, "hit limit more yes");
    auto filtered = cut.value().refine(eq(7u));
    require(!filtered && filtered.error().code == gg::search::Code::PartialSession, "partial refine refused by default");

    gg::search::SearchSpec tiny = spec(gg::search::ValueType::U32, eq(0x7FFFFFFFu)); tiny.limits.maxBytes = 64;
    auto bytes = begin(backend, {region}, tiny);
    require(bytes && bytes.value().summary().stopReason == gg::search::StopReason::ByteLimit, "byte limit stop");
    require(bytes.value().summary().completeness == gg::search::Completeness::Partial, "byte limit partial");
    require(bytes.value().summary().moreMatches == gg::search::MoreMatches::Unknown, "byte limit more unknown");
    require(bytes.value().summary().bytesRead <= 64, "byte limit respected");

    TestBackend timed;
    gg::search::Region& clocked = timed.add(256);
    timed.tick = 1000000;
    gg::search::SearchSpec shortTime = spec(gg::search::ValueType::U32, eq(1u));
    shortTime.limits.deadline = std::chrono::milliseconds(1);
    auto timeout = begin(timed, {clocked}, shortTime);
    require(timeout && timeout.value().summary().stopReason == gg::search::StopReason::Deadline, "deadline stop");
    require(timeout.value().summary().completeness == gg::search::Completeness::Partial, "deadline partial");

    gg::search::CancellationToken cancel;
    cancel.cancel();
    auto cancelled = begin(backend, {region}, spec(gg::search::ValueType::U32, eq(0x12345678u)), cancel);
    require(cancelled && cancelled.value().summary().stopReason == gg::search::StopReason::Cancelled, "pre-cancel stop");
    require(cancelled.value().summary().completeness == gg::search::Completeness::Partial, "cancel partial");
}

void testPartialReadAndMultipleRegions() {
    TestBackend backend;
    gg::search::Region& first = backend.add(256 * 1024, "rw-p", "/first.so", 11);
    backend.put(0, 0, 0xCAFEBABEu);
    backend.area(0).partialFailureBytes = 1024;
    gg::search::Region& second = backend.add(4096, "rw-p", "/second.so", 12);
    backend.put(1, 128, 0xCAFEBABEu);
    auto result = begin(backend, {first, second}, spec(gg::search::ValueType::U32, eq(0xCAFEBABEu)));
    require(result, "partial region begin succeeds");
    const auto summary = result.value().summary();
    require(summary.completeness == gg::search::Completeness::Partial, "partial read makes partial");
    require(summary.stopReason == gg::search::StopReason::ReadError, "partial read reason");
    require(summary.moreMatches == gg::search::MoreMatches::Unknown, "partial read more unknown");
    require(summary.readErrors == 1, "partial read counted");
    require(summary.regionsSelected == 2 && summary.regionsScanned == 1 && summary.regionsSkipped == 1,
            "partial region counts");
    require(summary.currentCount == 2, "complete bytes and later region both kept");
    require(backend.invalidReads == 0, "no out of range reads during failure");
}

void testRefinePagesAndChanges() {
    TestBackend backend;
    gg::search::Region& region = backend.add(256);
    for (std::size_t i = 0; i < 16; ++i) backend.put(0, i * 4, 1121u);
    auto result = begin(backend, {region}, spec(gg::search::ValueType::U32, eq(1121u)));
    require(result, "refine begin");
    gg::search::Session session = std::move(result).value();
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
    require(oldSnapshot.value().hits.front().value == gg::search::Value(1121u), "old snapshot values immutable");

    TestBackend changed;
    gg::search::Region& area = changed.add(64);
    changed.put(0, 0, 100u);
    changed.put(0, 4, 200u);
    auto r = begin(changed, {area}, spec(gg::search::ValueType::U32, eq(100u)));
    require(r, "change session begin");
    auto session2 = std::move(r).value();
    changed.put(0, 0, 130u);
    auto inc = session2.refine(gg::search::ChangeCondition{gg::search::ChangeKind::Increased, std::nullopt, std::nullopt});
    require(inc && inc.value().currentCount == 1 && inc.value().removedMismatch == 0, "increase condition");
    auto hit = session2.page(0, 1).value().hits.front();
    require(hit.value == gg::search::Value(130u), "current value updated");
    require(hit.previousValue && *hit.previousValue == gg::search::Value(100u), "previous value retained");
    auto d = session2.refine(gg::search::ChangeCondition{gg::search::ChangeKind::DeltaInRange, gg::search::Value(1u), gg::search::Value(10u)});
    require(d && d.value().currentCount == 0, "delta uses previous accepted value");

    changed.put(0, 0, 0xFFFFFFFFu);
    auto wrapSession = begin(changed, {area}, spec(gg::search::ValueType::U32, eq(0xFFFFFFFFu)));
    require(wrapSession, "wrap session");
    auto wrap = std::move(wrapSession).value();
    changed.put(0, 0, 0u);
    auto wrapChanged = wrap.refine(gg::search::ChangeCondition{gg::search::ChangeKind::Changed, std::nullopt, std::nullopt});
    require(wrapChanged && wrapChanged.value().currentCount == 1, "unsigned wrap is changed");
}

void testChangeKindsAndUnknown() {
    TestBackend backend;
    gg::search::Region& region = backend.add(32);
    const std::array<std::uint32_t, 8> before{10, 20, 30, 40, 50, 60, 70, 80};
    const std::array<std::uint32_t, 8> after{10, 25, 20, 40, 50, 90, 70, 80};
    auto setValues = [&](const std::array<std::uint32_t, 8>& values) {
        for (std::size_t i = 0; i < values.size(); ++i) backend.put(0, i * 4, values[i]);
    };
    auto open = [&]() {
        setValues(before);
        auto result = gg::search::detail::beginUnknownWithBackend(gg::search::SearchSpace::fromRegions({region}),
                gg::search::ValueType::U32, gg::Alignment::Natural, gg::Limits{32, 4096, std::chrono::milliseconds(5000)}, backend);
        require(result, "unknown begin");
        return std::move(result).value();
    };
    auto changed = open();
    require(changed.summary().currentCount == 8, "unknown baseline count");
    setValues(after);
    auto changedResult = changed.refine(gg::search::ChangeCondition{gg::search::ChangeKind::Changed, std::nullopt, std::nullopt});
    require(changedResult && changedResult.value().currentCount == 3, "unknown changed count");
    auto unchanged = open();
    setValues(after);
    require(unchanged.refine(gg::search::ChangeCondition{gg::search::ChangeKind::Unchanged, std::nullopt, std::nullopt}).value().currentCount == 5,
            "unknown unchanged count");
    auto increased = open();
    setValues(after);
    require(increased.refine(gg::search::ChangeCondition{gg::search::ChangeKind::Increased, std::nullopt, std::nullopt}).value().currentCount == 2,
            "unknown increased count");
    auto decreased = open();
    setValues(after);
    require(decreased.refine(gg::search::ChangeCondition{gg::search::ChangeKind::Decreased, std::nullopt, std::nullopt}).value().currentCount == 1,
            "unknown decreased count");
    auto delta = open();
    setValues(after);
    auto deltaResult = delta.refine(gg::search::ChangeCondition{gg::search::ChangeKind::DeltaInRange, gg::search::Value(4u), gg::search::Value(6u)});
    require(deltaResult && deltaResult.value().currentCount == 1, "delta range count");
    require(delta.page(0, 1).value().hits.front().address == region.start + 4, "delta range address");

    gg::Limits small{4, 4096, std::chrono::milliseconds(5000)};
    setValues(before);
    auto partialResult = gg::search::detail::beginUnknownWithBackend(gg::search::SearchSpace::fromRegions({region}),
            gg::search::ValueType::U32, gg::Alignment::Natural, small, backend);
    require(partialResult, "partial unknown begin");
    auto partial = std::move(partialResult).value();
    require(partial.summary().completeness == gg::search::Completeness::Partial, "unknown baseline partial");
    require(partial.summary().moreMatches == gg::search::MoreMatches::Yes, "unknown baseline more");
    setValues(after);
    require(!partial.refine(gg::search::ChangeCondition{gg::search::ChangeKind::Changed, std::nullopt, std::nullopt}),
            "partial unknown default refine rejected");
    auto allowed = partial.refine(gg::search::ChangeCondition{gg::search::ChangeKind::Changed, std::nullopt, std::nullopt},
                                  gg::search::RefinePolicy::AllowPartialReadOnly);
    require(allowed && allowed.value().completeness == gg::search::Completeness::Partial, "allowed partial stays partial");
    require(allowed.value().moreMatches == gg::search::MoreMatches::Unknown, "allowed partial more unknown");

    // Unknown-value searches must preserve Byte alignment.  This exercises an
    // unaligned baseline that Natural alignment is unable to report.
    TestBackend byteBackend;
    gg::search::Region& byteRegion = byteBackend.add(5);
    byteBackend.put(0, 1, static_cast<std::uint32_t>(0xAABBCCDDu));
    auto byteBaseline = gg::search::detail::beginUnknownWithBackend(
            gg::search::SearchSpace::fromRegions({byteRegion}), gg::search::ValueType::U32,
            gg::Alignment::Byte, gg::Limits{16, 4096, std::chrono::milliseconds(5000)}, byteBackend);
    require(byteBaseline, "unknown byte-aligned baseline");
    auto byteSession = std::move(byteBaseline).value();
    auto bytePage = byteSession.page(0, 16);
    require(bytePage, "unknown byte-aligned page");
    bool foundUnaligned = false;
    for (const auto& hit : bytePage.value().hits)
        if (hit.address == byteRegion.start + 1) foundUnaligned = true;
    require(foundUnaligned, "unknown byte alignment preserves unaligned candidate");

    auto invalid = spec(gg::search::ValueType::U32, eq(1u));
    invalid.alignment = static_cast<gg::Alignment>(99);
    auto invalidResult = begin(byteBackend, {byteRegion}, invalid);
    require(!invalidResult && invalidResult.error().code == gg::Code::InvalidQuery,
            "invalid alignment rejected before scan");
}

void testViewClearAndMappingLoss() {
    TestBackend backend;
    gg::search::Region& area = backend.add(64);
    for (std::uint32_t i = 0; i < 8; ++i) backend.put(0, i * 4, 100u + i * 10u);
    auto result = begin(backend, {area}, spec(gg::search::ValueType::U32, range(100u, 170u)));
    require(result, "view begin");
    gg::search::Session session = std::move(result).value();
    auto page = session.page(1, 3);
    require(page && page.value().total == 8 && page.value().hits.size() == 3, "page result");
    require(page.value().hits.front().value == gg::search::Value(110u), "page first");
    gg::search::ViewFilter filter;
    filter.addressMin = area.start + 12;
    filter.addressMax = area.start + 28;
    auto view = session.view(filter, 0, 20);
    require(view && view.value().total == 5 && view.value().hits.back().address == area.start + 28, "address view");
    gg::search::ViewFilter valueFilter;
    valueFilter.valueMin = gg::search::Value(120u);
    valueFilter.valueMax = gg::search::Value(140u);
    auto byValue = session.view(valueFilter, 0, 20);
    require(byValue && byValue.value().total == 3, "value view inclusive");
    gg::search::ViewFilter wrongType;
    wrongType.type = gg::search::ValueType::U64;
    require(!session.view(wrongType, 0, 1), "view wrong type rejected");

    backend.area(0).mapped = false;
    auto lost = session.refine(eq(100u));
    require(lost && lost.value().currentCount == 0, "unmapped candidate removed");
    require(lost.value().removedUnreadable == 8, "unmapped removed counted");
    require(lost.value().completeness == gg::search::Completeness::Complete, "candidate loss is not coverage loss");
    session.clear();
    require(session.page(0, 1).error().code == gg::search::Code::SessionClosed, "clear closes page");
    auto closed = session.refine(eq(100u));
    require(!closed && closed.error().code == gg::search::Code::SessionClosed, "clear closes refine");
    require(session.summary().currentCount == 0, "clear count zero");
}

void testSearchSpaceAndParsing() {
    TestBackend backend;
    gg::search::Region& rw = backend.add(256, "rw-p", "/rw.so", 2);
    gg::search::Region& ro = backend.add(256, "r--p", "/ro.so", 3);
    backend.put(0, 0, 0x13572468u);
    backend.put(1, 0, 0x13572468u);
    auto both = begin(backend, {rw, ro}, spec(gg::search::ValueType::U32, eq(0x13572468u)));
    require(both && both.value().summary().currentCount == 2, "fromRegions searches both selected");
    gg::search::SearchSpace onlyReadOnly = gg::search::SearchSpace::fromRegions({rw, ro}).exclude(gg::search::kRegionWritable);
    auto excluded = gg::search::detail::beginWithBackend(std::move(onlyReadOnly), spec(gg::search::ValueType::U32, eq(0x13572468u)), backend);
    require(excluded && excluded.value().summary().currentCount == 1, "exclude writable leaves read-only");
    require(excluded.value().page(0, 1).value().hits.front().address == ro.start, "read-only hit address");
    backend.put(0, 128, 0x13572468u);
    gg::search::SearchSpace trimmed = gg::search::SearchSpace::fromRegions({rw}).excludeRange(rw.start + 64, rw.start + 192);
    auto excludedRange = gg::search::detail::beginWithBackend(std::move(trimmed), spec(gg::search::ValueType::U32, eq(0x13572468u)), backend);
    require(excludedRange && excludedRange.value().summary().currentCount == 1, "exclude range removes middle hit");
    require(excludedRange.value().page(0, 1).value().hits.front().address == rw.start, "exclude range keeps low hit");

    gg::search::Region parsed;
    require(gg::search::detail::parseMapsLine("7f000000-7f010000 rw-p 00001000 00:01 42 /data/lib test.so", parsed, 7),
            "parse maps with path spaces");
    require(parsed.start == 0x7f000000ull && parsed.end == 0x7f010000ull, "parse addresses");
    require(parsed.fileOffset == 0x1000 && parsed.inode == 42 && parsed.id == 7, "parse metadata");
    require(parsed.path == "/data/lib test.so" && parsed.permissions == "rw-p", "parse path and permissions");
    require(gg::search::detail::parseMapsLine("7f020000-7f030000 r-xp 00000000 00:00 0", parsed, 8), "parse pathless");
    require(parsed.path.empty() && parsed.kind == gg::search::RegionKind::Executable, "pathless code classification");
    std::istringstream maps("7f000000-7f010000 rw-p 00000000 00:00 0 [stack]\n7f020000-7f030000 r--p 00000000 00:00 0 /dev/ashmem/dalvik\n");
    std::vector<gg::search::Region> list; std::string error;
    require(gg::search::detail::parseMaps(maps, list, error) && list.size() == 2, "parse map list");
    require(list[0].kind == gg::search::RegionKind::Stack && list[1].kind == gg::search::RegionKind::Ashmem, "map classification");
}

class ScriptMapBackend final : public ggtool::script::detail::Backend {
    ggtool::script::detail::Module module_;
    TestBackend* data_ = nullptr;
public:
    explicit ScriptMapBackend(const std::vector<gg::search::Region>& regions, TestBackend* data = nullptr)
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
            if (!gg::search::detail::isWritable(item->region)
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
};

void testModuleFactory() {
    TestBackend backend;
    gg::search::Region& rw = backend.add(256, "rw-p", "/fixture.so", 20);
    gg::search::Region& ro = backend.add(256, "r--p", "/fixture.so", 20, gg::search::RegionKind::Readable);
    backend.put(0, 0, 0x2468ACE1u);
    backend.put(1, 0, 0x2468ACE1u);
    ScriptMapBackend script({rw, ro});
    auto lib = ggtool::script::Library::find(script, "fixture");
    require(lib, "library find fixture");
    gg::search::SearchSpace rwOnly = gg::search::SearchSpace::module(lib.value());
    auto first = gg::search::detail::beginWithBackend(std::move(rwOnly), spec(gg::search::ValueType::U32, eq(0x2468ACE1u)), backend);
    require(first && first.value().summary().currentCount == 1, "module() defaults to writable only");
    gg::search::SearchSpace all = gg::search::SearchSpace::module(lib.value()).includeReadOnly();
    auto second = gg::search::detail::beginWithBackend(std::move(all), spec(gg::search::ValueType::U32, eq(0x2468ACE1u)), backend);
    require(second && second.value().summary().currentCount == 2, "includeReadOnly adds read-only module segment");
}

void testFailureEdges() {
    TestBackend backend;
    gg::search::Region& area = backend.add(128);
    backend.put(0, 0, 0x11223344u);
    auto open = begin(backend, {area}, spec(gg::search::ValueType::U32, eq(0x11223344u)));
    require(open, "failure-edge open");
    gg::search::Session session = std::move(open).value();
    backend.failAllReads = true;
    auto allFail = session.refine(eq(0x11223344u));
    require(!allFail && allFail.error().code == gg::search::Code::AllRegionsFailed, "all mapped reads fail is error");
    require(session.summary().currentCount == 1 && session.summary().generation == 1, "failed refine preserves session");
    backend.failAllReads = false;
    backend.mapsFail = true;
    auto maps = session.refine(eq(0x11223344u));
    require(!maps && maps.error().code == gg::search::Code::SearchIoFailed, "refine maps failure");
    backend.mapsFail = false;
    gg::search::ChangeCondition bad{gg::search::ChangeKind::DeltaInRange, std::nullopt, std::nullopt};
    auto invalidChange = session.refine(bad);
    require(!invalidChange && invalidChange.error().code == gg::search::Code::InvalidQuery, "delta needs bounds");
}

void testEasyMemoryFacade() {
    TestBackend backend;
    gg::search::Region& rw = backend.add(128, "rw-p", "/fixture.so", 20);
    gg::search::Region& ro = backend.add(64, "r--p", "/fixture.so", 20, gg::search::RegionKind::Readable);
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
    const gg::SearchOptions defaults;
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
    gg::SearchOptions one;
    one.limits.maxHits = 1;
    auto partial = gm::detail::findUniqueWithBackend<std::uint32_t>(library, 0xDEADBEEFu, one, backend);
    require(!partial && partial.error().code == gg::Code::PartialSession, "easy PartialSession");
    auto hostPublic = gm::findUnique<std::uint32_t>(library, 0xDEADBEEFu);
    require(!hostPublic && hostPublic.error().code == gg::Code::ReaderUnavailable, "easy host has no default reader");

    TestBackend writer;
    gg::search::Region& area = writer.add(128, "rw-p", "/fixture.so", 21);
    gg::search::Region& readOnly = writer.add(32, "r--p", "/fixture.so", 21, gg::search::RegionKind::Readable);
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
    gg::SearchOptions stride;
    stride.alignment = gg::Alignment::Stride;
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
            gm::token<std::uint32_t>(0, gg::search::Compare::Eq, 1u)};
    require(helpers.size() == 9, "easy token helper family");
}

void testPatternsAndBytes() {
    TestBackend backend;
    gg::search::Region& area = backend.add(256);
    backend.put(0, 0, 1121u);
    backend.put(0, 4, 555u);
    backend.put(0, 8, 79u);
    backend.put(0, 12, 888u);
    backend.put(0, 32, 1121u);
    backend.put(0, 36, 556u);
    backend.put(0, 40, 79u);
    gg::search::Pattern numeric;
    numeric.spanBytes = 12;
    numeric.tokens = {
        {0, gg::search::ValueType::U32, gg::search::Compare::Eq, gg::search::Value(1121u), std::nullopt},
        {4, gg::search::ValueType::U32, gg::search::Compare::Eq, gg::search::Value(555u), std::nullopt},
        {8, gg::search::ValueType::U32, gg::search::Compare::Eq, gg::search::Value(79u), std::nullopt}
    };
    gg::Limits limits{32, 4096, std::chrono::milliseconds(5000)};
    auto exact = gg::search::detail::beginPatternWithBackend(gg::search::SearchSpace::fromRegions({area}),
            numeric, gg::Alignment::Natural, limits, backend);
    require(exact, "pattern begin");
    require(exact.value().summary().currentCount == 1, "pattern rejects near miss");
    const auto patternHit = exact.value().page(0, 1).value().hits.front();
    require(patternHit.address == area.start && patternHit.type == gg::search::ValueType::U32
            && patternHit.value == gg::search::Value(1121u), "pattern hit records primary token");

    backend.put(0, 64, std::uint16_t(0xBEEF));
    backend.put(0, 68, 1.5f);
    backend.put(0, 72, std::uint8_t(0x7E));
    gg::search::Pattern mixed;
    mixed.spanBytes = 9;
    mixed.tokens = {
        {0, gg::search::ValueType::U16, gg::search::Compare::Eq, gg::search::Value(std::uint16_t(0xBEEF)), std::nullopt},
        {4, gg::search::ValueType::F32, gg::search::Compare::Eq, gg::search::Value(1.5f), std::nullopt},
        {8, gg::search::ValueType::U8, gg::search::Compare::Eq, gg::search::Value(std::uint8_t(0x7E)), std::nullopt}
    };
    auto mixedResult = gg::search::detail::beginPatternWithBackend(gg::search::SearchSpace::fromRegions({area}),
            mixed, gg::Alignment::Natural, limits, backend);
    require(mixedResult && mixedResult.value().summary().currentCount == 1, "mixed-width wildcard group");
    require(mixedResult.value().page(0, 1).value().hits.front().address == area.start + 64,
            "mixed pattern address");

    const std::size_t readsBeforeInvalid = backend.readCalls;
    gg::search::Pattern invalid = numeric;
    invalid.tokens.front().byteOffset = 4;
    auto badStart = gg::search::detail::beginPatternWithBackend(gg::search::SearchSpace::fromRegions({area}),
            invalid, gg::Alignment::Natural, limits, backend);
    require(!badStart && badStart.error().code == gg::search::Code::InvalidQuery, "pattern must start at zero");
    invalid = numeric;
    invalid.tokens[1].byteOffset = 2;
    auto overlap = gg::search::detail::beginPatternWithBackend(gg::search::SearchSpace::fromRegions({area}),
            invalid, gg::Alignment::Natural, limits, backend);
    require(!overlap && overlap.error().code == gg::search::Code::InvalidQuery, "overlapping pattern tokens rejected");
    invalid = numeric;
    invalid.spanBytes = 8;
    auto outside = gg::search::detail::beginPatternWithBackend(gg::search::SearchSpace::fromRegions({area}),
            invalid, gg::Alignment::Natural, limits, backend);
    require(!outside && outside.error().code == gg::search::Code::InvalidQuery, "token outside span rejected");
    invalid = numeric;
    invalid.tokens[0].first = gg::search::Value(std::uint16_t(1));
    auto incompatible = gg::search::detail::beginPatternWithBackend(gg::search::SearchSpace::fromRegions({area}),
            invalid, gg::Alignment::Natural, limits, backend);
    require(!incompatible && incompatible.error().code == gg::search::Code::InvalidQuery, "pattern token type enforced");
    invalid = gg::search::Pattern{};
    require(!gg::search::detail::beginPatternWithBackend(gg::search::SearchSpace::fromRegions({area}),
            invalid, gg::Alignment::Natural, limits, backend), "empty pattern rejected");
    invalid = numeric;
    invalid.tokens.assign(65, numeric.tokens.front());
    require(!gg::search::detail::beginPatternWithBackend(gg::search::SearchSpace::fromRegions({area}),
            invalid, gg::Alignment::Natural, limits, backend), "too many pattern tokens rejected");
    require(backend.readCalls == readsBeforeInvalid, "invalid patterns never touch memory");

    backend.put(0, 128, std::uint8_t(0xDE));
    backend.put(0, 129, std::uint8_t(0xAD));
    backend.put(0, 130, std::uint8_t(0xBE));
    backend.put(0, 131, std::uint8_t(0xEF));
    gg::search::BytePattern bytes;
    bytes.bytes = {0xDE, 0xAD, 0x0E, 0xEF};
    bytes.mask = {0xFF, 0xFF, 0x0F, 0xFF};
    auto bytesResult = gg::search::detail::beginBytesWithBackend(gg::search::SearchSpace::fromRegions({area}),
            bytes, gg::Alignment::Byte, limits, backend);
    require(bytesResult && bytesResult.value().summary().currentCount == 1, "masked bytes count");
    const auto byteHit = bytesResult.value().page(0, 1).value().hits.front();
    require(byteHit.address == area.start + 128 && byteHit.type == gg::search::ValueType::U8
            && byteHit.value == gg::search::Value(std::uint8_t(0xDE)), "masked bytes hit");
    gg::search::BytePattern badMask = bytes;
    badMask.mask.pop_back();
    require(!gg::search::detail::beginBytesWithBackend(gg::search::SearchSpace::fromRegions({area}),
            badMask, gg::Alignment::Byte, limits, backend), "mask length enforced");
    gg::search::BytePattern empty;
    require(!gg::search::detail::beginBytesWithBackend(gg::search::SearchSpace::fromRegions({area}),
            empty, gg::Alignment::Byte, limits, backend), "empty byte pattern rejected");

    TestBackend large;
    const std::size_t size = gg::search::kScanChunkBytes + 64;
    gg::search::Region& big = large.add(size);
    const std::size_t boundary = gg::search::kScanChunkBytes - 4;
    large.put(0, boundary, 1121u);
    large.put(0, boundary + 4, 555u);
    large.put(0, boundary + 8, 79u);
    gg::Limits largeLimits{32, size, std::chrono::milliseconds(5000)};
    auto crossed = gg::search::detail::beginPatternWithBackend(gg::search::SearchSpace::fromRegions({big}),
            numeric, gg::Alignment::Natural, largeLimits, large);
    require(crossed && crossed.value().summary().currentCount == 1, "pattern crossing chunk boundary");
    require(crossed.value().page(0, 1).value().hits.front().address == big.start + boundary,
            "cross-chunk pattern address");

    TestBackend byteStride;
    gg::search::Region& bytesArea = byteStride.add(256);
    const std::array<std::uint8_t, 4> rawBytes{0x12, 0x34, 0x56, 0x78};
    for (std::size_t i = 0; i < rawBytes.size(); ++i) {
        byteStride.put(0, 129 + i, rawBytes[i]);
        byteStride.put(0, 134 + i, rawBytes[i]);
    }
    gg::search::BytePattern exactBytes{std::vector<std::uint8_t>(rawBytes.begin(), rawBytes.end()),
                               std::vector<std::uint8_t>(4, 0xFF)};
    auto allBytePositions = gg::search::detail::beginBytesWithBackend(gg::search::SearchSpace::fromRegions({bytesArea}),
            exactBytes, gg::Alignment::Byte, limits, byteStride);
    require(allBytePositions && allBytePositions.value().summary().currentCount == 2,
            "Byte alignment sees both byte windows");
    auto evenBytes = gg::search::detail::beginBytesWithBackend(gg::search::SearchSpace::fromRegions({bytesArea}),
            exactBytes, gg::Alignment::Stride, 2, limits, byteStride);
    require(evenBytes && evenBytes.value().summary().currentCount == 1, "byte pattern stride is honored");
    require(evenBytes.value().page(0, 1).value().hits.front().address == bytesArea.start + 134,
            "byte pattern stride address");
    auto zeroByteStride = gg::search::detail::beginBytesWithBackend(gg::search::SearchSpace::fromRegions({bytesArea}),
            exactBytes, gg::Alignment::Stride, 0, limits, byteStride);
    require(!zeroByteStride && zeroByteStride.error().code == gg::search::Code::InvalidQuery,
            "zero byte-pattern stride rejected");

    TestBackend patternStride;
    gg::search::Region& strideArea = patternStride.add(128);
    patternStride.put(0, 4, 1121u);
    patternStride.put(0, 8, 555u);
    patternStride.put(0, 12, 79u);
    auto alignedPattern = gg::search::detail::beginPatternWithBackend(gg::search::SearchSpace::fromRegions({strideArea}),
            numeric, gg::Alignment::Natural, limits, patternStride);
    require(alignedPattern && alignedPattern.value().summary().currentCount == 1, "natural pattern ignores stride offset");
    auto stridedPattern = gg::search::detail::beginPatternWithBackend(gg::search::SearchSpace::fromRegions({strideArea}),
            numeric, gg::Alignment::Stride, 8, limits, patternStride);
    require(stridedPattern && stridedPattern.value().summary().currentCount == 0, "typed pattern stride is honored");
    patternStride.put(0, 16, 1121u);
    patternStride.put(0, 20, 555u);
    patternStride.put(0, 24, 79u);
    auto stridedPatternHit = gg::search::detail::beginPatternWithBackend(gg::search::SearchSpace::fromRegions({strideArea}),
            numeric, gg::Alignment::Stride, 8, limits, patternStride);
    require(stridedPatternHit && stridedPatternHit.value().summary().currentCount == 1
            && stridedPatternHit.value().page(0, 1).value().hits.front().address == strideArea.start + 16,
            "strided typed pattern finds the matching stride address");
    auto zeroPatternStride = gg::search::detail::beginPatternWithBackend(gg::search::SearchSpace::fromRegions({strideArea}),
            numeric, gg::Alignment::Stride, 0, limits, patternStride);
    require(!zeroPatternStride && zeroPatternStride.error().code == gg::search::Code::InvalidQuery,
            "zero typed-pattern stride rejected");
}

void testGgGroupSearch() {
    namespace gs = gg::search;
    using gs::ValueType;
    using gs::Compare;

    // ---- GG text parser: syntax, types, ranges, hex forms and errors. ----
    auto simple = gs::parseGroup("80;120:8");
    require(simple && simple.value().groupSize == 8 && !simple.value().ordered
            && simple.value().tokens.size() == 2
            && simple.value().tokens[0].type == ValueType::U32
            && simple.value().tokens[1].type == ValueType::U32
            && same(simple.value().tokens[0].first, std::uint32_t(80))
            && same(simple.value().tokens[1].first, std::uint32_t(120)),
            "GG group parser unordered defaults");
    auto typed = gs::parseGroup("1121D;555w::17", ValueType::F64);
    require(typed && typed.value().ordered && typed.value().groupSize == 17
            && typed.value().tokens[0].type == ValueType::U32
            && typed.value().tokens[1].type == ValueType::U16
            && same(typed.value().tokens[0].first, std::uint32_t(1121))
            && same(typed.value().tokens[1].first, std::uint16_t(555)),
            "GG group parser mixed value suffix types");
    auto ranges = gs::parseGroup("10~25;20~30::12", ValueType::U32);
    require(ranges && ranges.value().tokens[0].compare == Compare::InRange
            && ranges.value().tokens[1].compare == Compare::InRange
            && same(ranges.value().tokens[0].first, std::uint32_t(10))
            && same(*ranges.value().tokens[0].second, std::uint32_t(25)),
            "GG group parser inclusive ranges");
    auto outside = gs::parseGroup("5~~15;20~~30:12", ValueType::U32);
    require(outside && outside.value().tokens[0].compare == Compare::OutOfRange
            && outside.value().tokens[1].compare == Compare::OutOfRange,
            "GG group parser outside ranges");
    auto any = gs::parseGroup("7;0~~0;2::12", ValueType::U32);
    require(any && any.value().tokens.size() == 3 && any.value().tokens[1].any
            && !any.value().tokens[0].any && !any.value().tokens[2].any,
            "GG group parser any wildcard");
    auto hexH = gs::parseGroup("11223344h;55667788h:8", ValueType::U32);
    require(hexH && same(hexH.value().tokens[0].first, std::uint32_t(0x11223344u))
            && same(hexH.value().tokens[1].first, std::uint32_t(0x55667788u)),
            "GG group parser h hex");
    auto hexR = gs::parseGroup("44332211r;88776655r:8", ValueType::U32);
    require(hexR && same(hexR.value().tokens[0].first, std::uint32_t(0x11223344u))
            && same(hexR.value().tokens[1].first, std::uint32_t(0x55667788u)),
            "GG group parser r reversed hex");
    auto floats = gs::parseGroup("1.5F;2F:8", ValueType::U32);
    require(floats && floats.value().tokens[0].type == ValueType::F32
            && floats.value().tokens[1].type == ValueType::F32
            && same(floats.value().tokens[0].first, 1.5f)
            && same(floats.value().tokens[1].first, 2.0f),
            "GG group parser F suffix resolves float values");
    auto floatExponent = gs::parseGroup("1e3;2e3:8", ValueType::F32);
    require(floatExponent && same(floatExponent.value().tokens[0].first, 1000.0f)
            && same(floatExponent.value().tokens[1].first, 2000.0f),
            "GG group parser float exponent with default FP type");
    auto floatRange = gs::parseGroup("1.0~2.0;3.0:8", ValueType::F32);
    require(floatRange && floatRange.value().tokens[0].compare == Compare::InRange
            && same(floatRange.value().tokens[1].first, 3.0f),
            "GG group parser float range");
    auto fallback = gs::parseGroup("80;120A:8", ValueType::U32);
    require(fallback && fallback.value().tokens[1].type == ValueType::U32,
            "GG group parser A uses the concrete default type");
    auto defaultSize = gs::parseGroup("80;120::");
    require(defaultSize && defaultSize.value().ordered && defaultSize.value().groupSize == 512,
            "GG group parser default ordered group size");
    auto hexSize = gs::parseGroup("80;120:0x8");
    require(hexSize && hexSize.value().groupSize == 8, "GG group parser hex group size");
    require(!gs::parseGroup(""), "GG group rejects empty text");
    require(!gs::parseGroup("80"), "GG group needs two values");
    require(!gs::parseGroup("80;120:1"), "GG group rejects size 1");
    require(!gs::parseGroup("80;120:65537"), "GG group rejects size above 65536");
    require(!gs::parseGroup("80;120::8:9"), "GG group rejects extra ordered colon");
    require(!gs::parseGroup("80;120~:8"), "GG group rejects missing range bound");
    require(!gs::parseGroup("80~~120~130;1:8"), "GG group rejects mixed range operators");
    require(!gs::parseGroup("80D~20W;1:8"), "GG group rejects mismatched bound types");
    require(!gs::parseGroup("80X;120:8"), "GG group rejects XOR type");
    require(!gs::parseGroup("80;120:abc"), "GG group rejects non-numeric size");
    std::string tooMany;
    for (int i = 0; i < 65; ++i) tooMany += (i ? ";" : "") + std::string("1");
    require(!gs::parseGroup(tooMany, ValueType::U32), "GG group rejects more than 64 values");

    // ---- Results mirror GG 101.1: every token occurrence in each matching
    // window is reported (union of addresses, ascending), not just one anchor.
    TestBackend p1;
    gs::Region& a1 = p1.add(0x100);
    const std::uint32_t layout[] = {120, 4, 80, 120, 120, 34, 120, 120, 80};
    for (std::size_t index = 0; index < 9; ++index)
        p1.put(0, index * 4, layout[index]);
    gs::Limits limits{256, 1024 * 1024, std::chrono::milliseconds(5000)};
    auto addresses = [](const gs::Session& session) {
        std::vector<std::uintptr_t> out;
        auto snapshot = session.snapshot();
        if (!snapshot) throw std::runtime_error("group snapshot failed");
        for (const auto& hit : snapshot.value().hits) out.push_back(hit.address);
        return out;
    };
    auto run = [&](TestBackend& backend, gs::Region& area, const char* text,
                   gs::Alignment alignment = gs::Alignment::Natural,
                   gs::Limits use = gs::Limits{256, 1024 * 1024, std::chrono::milliseconds(5000)},
                   std::uint32_t stride = 1) {
        auto parsedGroup = gs::parseGroup(text, ValueType::U32);
        if (!parsedGroup) throw std::runtime_error("test group did not parse");
        return gs::detail::beginGroupWithBackend(
                gs::SearchSpace::fromRegions({area}), parsedGroup.value(), alignment,
                stride, use, backend);
    };

    auto size4 = run(p1, a1, "80;120:4");
    require(size4 && size4.value().summary().currentCount == 0,
            "GG group size is exclusive: adjacent DWORD gap 4 needs size 5");
    auto size5 = run(p1, a1, "80;120:5");
    require(size5 && size5.value().summary().currentCount == 4,
            "GG group size 5 includes adjacent DWORDs");
    require(addresses(size5.value()) == std::vector<std::uintptr_t>{
            a1.start + 8, a1.start + 12, a1.start + 28, a1.start + 32},
            "GG group emits all matching member addresses for size 5");
    auto size8 = run(p1, a1, "80;120:8");
    require(size8 && size8.value().summary().currentCount == 4,
            "GG group size 8 still finds only the adjacent pairs");
    auto size9 = run(p1, a1, "80;120:9");
    require(size9 && size9.value().summary().currentCount == 7,
            "GG group size 9 adds distance-8 pairs");
    require(addresses(size9.value()) == std::vector<std::uintptr_t>{
            a1.start, a1.start + 8, a1.start + 12, a1.start + 16,
            a1.start + 24, a1.start + 28, a1.start + 32},
            "GG group size 9 emits the union of all matching member addresses");
    auto sizeDefault = run(p1, a1, "80;120");
    require(sizeDefault && sizeDefault.value().summary().currentCount == 7,
            "GG group default size is 512");
    auto ordered = run(p1, a1, "80;120::8");
    require(ordered && ordered.value().summary().currentCount == 2,
            "GG ordered group only accepts the query order");
    require(addresses(ordered.value()) == std::vector<std::uintptr_t>{
            a1.start + 8, a1.start + 12}, "GG ordered group emits both members");
    auto orderedReverse = run(p1, a1, "120;80::8");
    require(orderedReverse && addresses(orderedReverse.value()) == std::vector<std::uintptr_t>{
            a1.start + 28, a1.start + 32}, "GG ordered reverse group");
    auto ordered12 = run(p1, a1, "80;120::12");
    require(ordered12 && addresses(ordered12.value()) == std::vector<std::uintptr_t>{
            a1.start + 8, a1.start + 12, a1.start + 16},
            "GG ordered group uses the same address span rule");
    auto snapshot9 = size9.value().snapshot();
    require(snapshot9, "GG group snapshot");
    for (const auto& hit : snapshot9.value().hits) {
        require(hit.type == ValueType::U32, "GG group hit type is the matched token type");
        if (hit.address == a1.start + 8 || hit.address == a1.start + 32)
            require(same(hit.value, std::uint32_t(80)), "GG group 80 hit value");
        else
            require(same(hit.value, std::uint32_t(120)), "GG group 120 hit value");
    }
    require(snapshot9.value().summary.completeness == gs::Completeness::Complete
            && snapshot9.value().summary.moreMatches == gs::MoreMatches::No,
            "GG group complete summary");

    // ---- Adjacent-gap boundary, duplicate values need distinct addresses,
    // and ordered windows may contain gaps. ----
    TestBackend gap;
    gs::Region& ag = gap.add(0x40);
    gap.put(0, 0, 80u);
    gap.put(0, 8, 120u);
    auto gap8 = run(gap, ag, "80;120:8");
    require(gap8 && gap8.value().summary().currentCount == 0, "GG group gap needs size > 8");
    auto gap9 = run(gap, ag, "80;120:9");
    require(gap9 && addresses(gap9.value()) == std::vector<std::uintptr_t>{
            ag.start, ag.start + 8}, "GG group gap 8 matches at size 9");
    auto gapOrdered = run(gap, ag, "80;120::9");
    require(gapOrdered && gapOrdered.value().summary().currentCount == 2,
            "GG ordered group allows gaps inside its address span");

    TestBackend duplicate;
    gs::Region& adup = duplicate.add(0x40);
    duplicate.put(0, 0, 80u);
    duplicate.put(0, 4, 80u);
    auto dup = run(duplicate, adup, "80;80:8");
    require(dup && addresses(dup.value()) == std::vector<std::uintptr_t>{
            adup.start, adup.start + 4}, "GG duplicate tokens need distinct occurrences");
    TestBackend single80;
    gs::Region& asingle = single80.add(0x40);
    single80.put(0, 0, 80u);
    auto dupOne = run(single80, asingle, "80;80:8");
    require(dupOne && dupOne.value().summary().currentCount == 0,
            "GG duplicate tokens cannot reuse one occurrence");

    // ---- Mixed-width typed tokens, range conditions, and any-value slots. ----
    TestBackend mixed;
    gs::Region& am = mixed.add(0x40);
    mixed.put(0, 0, 1121u);
    mixed.put(0, 16, std::uint16_t(555));
    auto mix16 = run(mixed, am, "1121D;555W:16");
    require(mix16 && mix16.value().summary().currentCount == 0,
            "GG group mixed-width span is exclusive");
    auto mix17 = run(mixed, am, "1121D;555W:17");
    require(mix17 && mix17.value().summary().currentCount == 2,
            "GG group mixed-width typed values match");
    auto mixSnap = mix17.value().snapshot();
    require(mixSnap && mixSnap.value().hits[0].type == ValueType::U32
            && mixSnap.value().hits[1].type == ValueType::U16
            && same(mixSnap.value().hits[0].value, std::uint32_t(1121))
            && same(mixSnap.value().hits[1].value, std::uint16_t(555)),
            "GG mixed group records each member type and value");
    auto mixOrdered = run(mixed, am, "1121D;555W::17");
    require(mixOrdered && mixOrdered.value().summary().currentCount == 2,
            "GG ordered mixed-width group");
    auto mixOrderedBad = run(mixed, am, "555W;1121D::17");
    require(mixOrderedBad && mixOrderedBad.value().summary().currentCount == 0,
            "GG ordered mixed-width group rejects reverse order");

    TestBackend rangeBackend;
    gs::Region& ar = rangeBackend.add(0x40);
    rangeBackend.put(0, 0, 10u);
    rangeBackend.put(0, 4, 20u);
    rangeBackend.put(0, 8, 30u);
    auto rangesOk = run(rangeBackend, ar, "10~25;20~30::12");
    require(rangesOk && rangesOk.value().summary().currentCount == 3,
            "GG range tokens match inclusive bounds");
    auto outsideOnly = run(rangeBackend, ar, "5~~15;20~~30::12");
    require(outsideOnly, "GG outside-range group runs");

    TestBackend wildcard;
    gs::Region& aw = wildcard.add(0x40);
    wildcard.put(0, 0, 7u);
    wildcard.put(0, 4, 1u);
    wildcard.put(0, 8, 2u);
    auto anyOk = run(wildcard, aw, "7;0~~0;2::12");
    require(anyOk && anyOk.value().summary().currentCount == 3,
            "GG 0~~0 any slot matches a value of the slot type");
    auto anyValues = anyOk.value().snapshot();
    require(anyValues && same(anyValues.value().hits[1].value, std::uint32_t(1)),
            "GG any slot records the observed value");
    auto anyUnordered = run(wildcard, aw, "7;0~~0;2:12");
    require(anyUnordered && anyUnordered.value().summary().currentCount == 3,
            "GG any slot also works in an unordered group");

    // ---- Alignment is per matched value address. ----
    TestBackend aligned;
    gs::Region& aa = aligned.add(0x400);
    std::memset(aligned.area(0).storage.get() + 0x201, 0, 8);
    aligned.area(0).storage[0x201] = 0x44;
    aligned.area(0).storage[0x202] = 0x33;
    aligned.area(0).storage[0x203] = 0x22;
    aligned.area(0).storage[0x204] = 0x11;
    aligned.area(0).storage[0x205] = 0x88;
    aligned.area(0).storage[0x206] = 0x77;
    aligned.area(0).storage[0x207] = 0x66;
    aligned.area(0).storage[0x208] = 0x55;
    auto unalignedNatural = run(aligned, aa, "287454020;1432778632:6");
    require(unalignedNatural && unalignedNatural.value().summary().currentCount == 0,
            "GG group Natural alignment rejects unaligned DWORDs");
    auto unalignedByte = run(aligned, aa, "287454020;1432778632:6", gs::Alignment::Byte);
    require(unalignedByte && addresses(unalignedByte.value()) == std::vector<std::uintptr_t>{
            aa.start + 0x201, aa.start + 0x205}, "GG group Byte alignment finds unaligned DWORDs");

    // A group window that crosses the internal 64 KiB read-boundary must not
    // lose either member or report it twice.
    TestBackend crossing;
    gs::Region& ac = crossing.add(gs::kScanChunkBytes + 0x20);
    crossing.put(0, gs::kScanChunkBytes - 4, 80u);
    crossing.put(0, gs::kScanChunkBytes, 120u);
    auto crossGroup = run(crossing, ac, "80;120:9");
    require(crossGroup && addresses(crossGroup.value()) == std::vector<std::uintptr_t>{
            ac.start + gs::kScanChunkBytes - 4, ac.start + gs::kScanChunkBytes},
            "GG group crossing the read chunk boundary");
    require(crossGroup.value().summary().completeness == gs::Completeness::Complete,
            "GG group crossing chunk boundary stays complete");

    // ---- Limits and unsupported post-refine operations on heterogeneous hits. ----
    gs::Limits tiny{2, 1024 * 1024, std::chrono::milliseconds(5000)};
    auto limited = run(p1, a1, "80;120:9", gs::Alignment::Natural, tiny);
    require(limited && limited.value().summary().currentCount == 2
            && limited.value().summary().completeness == gs::Completeness::Partial
            && limited.value().summary().moreMatches == gs::MoreMatches::Yes
            && limited.value().summary().stopReason == gs::StopReason::HitLimit,
            "GG group hit limit becomes Partial with more matches");
    gs::Condition someValue{gs::Compare::Eq, gs::Value(std::uint32_t(80)), std::nullopt};
    auto refineGroup = limited.value().refine(someValue, gs::RefinePolicy::AllowPartialReadOnly);
    require(!refineGroup && refineGroup.error().code == gs::Code::InvalidQuery,
            "GG mixed group session rejects homogeneous refine");
    gs::ViewFilter typeFilter;
    typeFilter.type = ValueType::U32;
    auto viewGroup = limited.value().view(typeFilter, 0, 10);
    require(!viewGroup && viewGroup.error().code == gs::Code::InvalidQuery,
            "GG group session rejects homogeneous type view filter");
    require(limited.value().page(0, 10), "GG group page still works");

    const std::size_t readsBeforeInvalid = p1.readCalls;
    auto badGroup = gs::parseGroup("80;120:8");
    require(badGroup, "GG group valid for invalid-case copy");
    badGroup.value().groupSize = 1;
    auto invalidGroup = gs::detail::beginGroupWithBackend(
            gs::SearchSpace::fromRegions({a1}), badGroup.value(), gs::Alignment::Natural, limits, p1);
    require(!invalidGroup && invalidGroup.error().code == gs::Code::InvalidQuery
            && p1.readCalls == readsBeforeInvalid,
            "invalid GG group is rejected before touching memory");
}

void testChangeEdgeSemantics() {
    TestBackend unsignedWrap;
    gg::search::Region& u = unsignedWrap.add(8);
    unsignedWrap.put(0, 0, std::numeric_limits<std::uint32_t>::max());
    auto wrapResult = begin(unsignedWrap, {u}, spec(gg::search::ValueType::U32, eq(std::numeric_limits<std::uint32_t>::max())));
    require(wrapResult, "wrap edge begin");
    auto wrap = std::move(wrapResult).value();
    unsignedWrap.put(0, 0, 0u);
    auto notGained = wrap.refine(gg::search::ChangeCondition{gg::search::ChangeKind::Increased, std::nullopt, std::nullopt});
    require(notGained && notGained.value().currentCount == 0, "unsigned wrap is not an increase");
    unsignedWrap.put(0, 0, std::numeric_limits<std::uint32_t>::max());
    auto wrapAgain = begin(unsignedWrap, {u}, spec(gg::search::ValueType::U32, eq(std::numeric_limits<std::uint32_t>::max())));
    require(wrapAgain, "wrap second begin");
    auto wrapSecond = std::move(wrapAgain).value();
    unsignedWrap.put(0, 0, 0u);
    auto lost = wrapSecond.refine(gg::search::ChangeCondition{gg::search::ChangeKind::Decreased, std::nullopt, std::nullopt});
    require(lost && lost.value().currentCount == 1, "unsigned wrap compares declared order");

    TestBackend signedBytes;
    gg::search::Region& s = signedBytes.add(8);
    signedBytes.put(0, 0, std::int8_t(-1));
    auto signedResult = begin(signedBytes, {s}, spec(gg::search::ValueType::I8, eq(std::int8_t(-1))));
    require(signedResult, "signed edge begin");
    auto signedSession = std::move(signedResult).value();
    signedBytes.put(0, 0, std::int8_t(0));
    auto signedIncrease = signedSession.refine(gg::search::ChangeCondition{gg::search::ChangeKind::Increased, std::nullopt, std::nullopt});
    require(signedIncrease && signedIncrease.value().currentCount == 1, "signed -1 to 0 is increase");

    TestBackend nanBackend;
    gg::search::Region& nanArea = nanBackend.add(16);
    const float nan = std::numeric_limits<float>::quiet_NaN();
    nanBackend.put(0, 0, nan);
    auto nanOpen = [&]() {
        auto result = begin(nanBackend, {nanArea}, spec(gg::search::ValueType::F32,
                gg::search::Condition{gg::search::Compare::BitEqual, gg::search::Value(nan), std::nullopt}));
        require(result, "NaN baseline begin");
        return std::move(result).value();
    };
    auto nanSame = nanOpen();
    auto notUnchanged = nanSame.refine(gg::search::ChangeCondition{gg::search::ChangeKind::Unchanged, std::nullopt, std::nullopt});
    require(notUnchanged && notUnchanged.value().currentCount == 0, "NaN is never unchanged under IEEE Eq");
    auto nanChanged = nanOpen();
    auto changedNan = nanChanged.refine(gg::search::ChangeCondition{gg::search::ChangeKind::Changed, std::nullopt, std::nullopt});
    require(changedNan && changedNan.value().currentCount == 1, "NaN is changed under IEEE Ne");
    auto nanOrdered = nanOpen();
    auto nanIncrease = nanOrdered.refine(gg::search::ChangeCondition{gg::search::ChangeKind::Increased, std::nullopt, std::nullopt});
    require(nanIncrease && nanIncrease.value().currentCount == 0, "NaN has no increase order");

    TestBackend outside;
    gg::search::Region& o = outside.add(8);
    outside.put(0, 0, 1.0f);
    auto floatResult = begin(outside, {o}, spec(gg::search::ValueType::F32, eq(1.0f)));
    require(floatResult, "float delta begin");
    auto floatSession = std::move(floatResult).value();
    outside.put(0, 0, 1.25f);
    auto insideFloat = floatSession.refine(gg::search::ChangeCondition{
            gg::search::ChangeKind::DeltaInRange, gg::search::Value(0.2f), gg::search::Value(0.3f)});
    require(insideFloat && insideFloat.value().currentCount == 1, "float delta range");
    outside.put(0, 0, 1.0f);
    auto floatOutsideResult = begin(outside, {o}, spec(gg::search::ValueType::F32, eq(1.0f)));
    require(floatOutsideResult, "float outside begin");
    auto floatOutsideSession = std::move(floatOutsideResult).value();
    outside.put(0, 0, 1.25f);
    auto outsideFloat = floatOutsideSession.refine(gg::search::ChangeCondition{
            gg::search::ChangeKind::DeltaOutsideRange, gg::search::Value(-0.1f), gg::search::Value(0.1f)});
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
        testGgGroupSearch();
        std::cout << "gg group search: PASS\n";
        testChangeEdgeSemantics();
        std::cout << "change edges: PASS\n";
        std::cout << "SEARCH CORE TESTS PASS\n";
        return 0;
    } catch (const std::exception& error) {
        std::cerr << error.what() << "\n";
        return 1;
    }
}
