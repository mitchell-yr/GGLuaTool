#ifndef GGTOOL_GGLUA_RUNTIME_H
#define GGTOOL_GGLUA_RUNTIME_H

// Compatibility runtime for generated GGLua -> C++ modules.
//
// The converter does not translate Lua statements one by one into raw search
// calls.  It emits calls to this small stateful runtime, which reproduces the
// GameGuardian "current results" model on top of ggtool's search core:
//   * searchNumber starts a new search when there are no candidates and
//     refines the current candidates when the result set is non-empty;
//   * getResults materialises a prefix of candidates and marks it as loaded;
//   * editAll edits exactly that loaded subset;
//   * clearResults drops both the candidates and the loaded subset.
//
// This header is C++17, header-only and does not interpret Lua.

#include "ggsearch.h"

#include <cmath>
#include <cstddef>
#include <cstdint>
#include <cstring>
#include <limits>
#include <optional>
#include <string>
#include <utility>
#include <vector>

namespace ggtool {
namespace script {
namespace runtime {

using search::Code;
using search::Error;
using search::Value;
using search::ValueType;

// GameGuardian 101.1 numeric constants (Script.java -> a(LuaTable,...)).
inline constexpr std::uint32_t kTypeByte = 1;
inline constexpr std::uint32_t kTypeWord = 2;
inline constexpr std::uint32_t kTypeDword = 4;
inline constexpr std::uint32_t kTypeXor = 8;
inline constexpr std::uint32_t kTypeFloat = 16;
inline constexpr std::uint32_t kTypeQword = 32;
inline constexpr std::uint32_t kTypeDouble = 64;
inline constexpr std::uint32_t kTypeAuto = 127;
inline constexpr std::uint32_t kSignEqual = 536870912u;

inline constexpr std::int64_t kRegionCHeap = 1;
inline constexpr std::int64_t kRegionJavaHeap = 2;
inline constexpr std::int64_t kRegionCAlloc = 4;
inline constexpr std::int64_t kRegionCData = 8;
inline constexpr std::int64_t kRegionCBss = 16;
inline constexpr std::int64_t kRegionAnonymous = 32;
inline constexpr std::int64_t kRegionStack = 64;
inline constexpr std::int64_t kRegionCodeApp = 16384;
inline constexpr std::int64_t kRegionCodeSys = 32768;
inline constexpr std::int64_t kRegionJava = 65536;
inline constexpr std::int64_t kRegionBad = 131072;
inline constexpr std::int64_t kRegionPpspp = 262144;
inline constexpr std::int64_t kRegionAshmem = 524288;
inline constexpr std::int64_t kRegionVideo = 1048576;
inline constexpr std::int64_t kRegionOther = -2080896;

/** One row returned by getResults, matching the fields used by GGLua scripts. */
struct ResultRow {
    double address = 0.0;  // Lua numbers are doubles; addresses are < 2^53 here
    double value = 0.0;
    double flags = 0.0;
};

using ResultList = std::vector<ResultRow>;

/** One address entry passed to setValues.  Numeric-only subset used by v1. */
struct WriteEntry {
    double address = 0.0;
    double flags = 0.0;
    double value = 0.0;
};

namespace detail {

inline Error runtimeError(Code code, std::string message) {
    return search::makeError(code, std::move(message));
}

inline bool ggTypeToValueType(std::uint32_t flags, ValueType& type) {
    switch (flags & 0x7fu) {
        case kTypeByte: type = ValueType::U8; return true;
        case kTypeWord: type = ValueType::U16; return true;
        case kTypeDword: type = ValueType::U32; return true;
        case kTypeQword: type = ValueType::U64; return true;
        case kTypeFloat: type = ValueType::F32; return true;
        case kTypeDouble: type = ValueType::F64; return true;
        case kTypeXor:
        case kTypeAuto:
        default:
            return false;
    }
}

inline bool valueTypeToGgType(ValueType type, std::uint32_t& flags) {
    switch (type) {
        case ValueType::I8: case ValueType::U8: flags = kTypeByte; return true;
        case ValueType::I16: case ValueType::U16: flags = kTypeWord; return true;
        case ValueType::I32: case ValueType::U32: flags = kTypeDword; return true;
        case ValueType::I64: case ValueType::U64: flags = kTypeQword; return true;
        case ValueType::F32: flags = kTypeFloat; return true;
        case ValueType::F64: flags = kTypeDouble; return true;
    }
    return false;
}

inline double valueToNumber(ValueType type, const Value& value) {
    switch (type) {
        case ValueType::I8: return static_cast<double>(std::get<std::int8_t>(value));
        case ValueType::U8: return static_cast<double>(std::get<std::uint8_t>(value));
        case ValueType::I16: return static_cast<double>(std::get<std::int16_t>(value));
        case ValueType::U16: return static_cast<double>(std::get<std::uint16_t>(value));
        case ValueType::I32: return static_cast<double>(std::get<std::int32_t>(value));
        case ValueType::U32: return static_cast<double>(std::get<std::uint32_t>(value));
        case ValueType::I64: return static_cast<double>(std::get<std::int64_t>(value));
        case ValueType::U64: return static_cast<double>(std::get<std::uint64_t>(value));
        case ValueType::F32: return static_cast<double>(std::get<float>(value));
        case ValueType::F64: return std::get<double>(value);
    }
    return 0.0;
}

template<class T>
inline bool writeTyped(::ggtool::script::detail::Backend& memory, std::uintptr_t address,
                       const T& next, std::string& error) {
    if (!memory.write(address, &next, sizeof(T), error)) return false;
    T after{};
    error.clear();
    if (!memory.read(address, &after, sizeof(T), error)) return false;
    if (!search::detail::bitsEqual(after, next)) {
        error = "read-back mismatch";
        return false;
    }
    return true;
}

template<class T>
inline bool writeValueIf(std::uintptr_t address, const Value& value,
                         ::ggtool::script::detail::Backend& memory, std::string& error) {
    const T* typed = std::get_if<T>(&value);
    if (!typed) {
        error = "typed value does not match the write type";
        return false;
    }
    return writeTyped<T>(memory, address, *typed, error);
}

inline bool writeValueAt(std::uintptr_t address, ValueType type, const Value& value,
                         ::ggtool::script::detail::Backend& memory, std::string& error) {
    switch (type) {
        case ValueType::I8: return writeValueIf<std::int8_t>(address, value, memory, error);
        case ValueType::U8: return writeValueIf<std::uint8_t>(address, value, memory, error);
        case ValueType::I16: return writeValueIf<std::int16_t>(address, value, memory, error);
        case ValueType::U16: return writeValueIf<std::uint16_t>(address, value, memory, error);
        case ValueType::I32: return writeValueIf<std::int32_t>(address, value, memory, error);
        case ValueType::U32: return writeValueIf<std::uint32_t>(address, value, memory, error);
        case ValueType::I64: return writeValueIf<std::int64_t>(address, value, memory, error);
        case ValueType::U64: return writeValueIf<std::uint64_t>(address, value, memory, error);
        case ValueType::F32: return writeValueIf<float>(address, value, memory, error);
        case ValueType::F64: return writeValueIf<double>(address, value, memory, error);
    }
    error = "unsupported value type";
    return false;
}

inline bool readValueAt(std::uintptr_t address, ValueType type, Value& value,
                        ::ggtool::script::detail::Backend& memory, std::string& error) {
    unsigned char bytes[8] = {};
    const std::size_t width = search::detail::typeSize(type);
    error.clear();
    if (!memory.read(address, bytes, width, error)) return false;
    value = search::detail::decodeValue(type, bytes);
    return true;
}

inline ResultValue<Value> numberToValue(ValueType type, double number) {
    if (!std::isfinite(number))
        return runtimeError(Code::InvalidQuery, "setValues numeric value must be finite");
    const long double value = number;
    switch (type) {
        case ValueType::I8:
            if (value < -128.0L || value > 127.0L)
                return runtimeError(Code::InvalidQuery, "value out of range for U8/I8");
            return Value(static_cast<std::int8_t>(value));
        case ValueType::U8: {
            long double bits = value;
            if (bits < 0.0L && bits >= -128.0L) bits += 256.0L;
            if (bits < 0.0L || bits > 255.0L || std::floor(bits) != bits)
                return runtimeError(Code::InvalidQuery, "value out of range for U8");
            return Value(static_cast<std::uint8_t>(bits));
        }
        case ValueType::I16:
            if (value < -32768.0L || value > 32767.0L)
                return runtimeError(Code::InvalidQuery, "value out of range for I16");
            return Value(static_cast<std::int16_t>(value));
        case ValueType::U16: {
            long double bits = value;
            if (bits < 0.0L && bits >= -32768.0L) bits += 65536.0L;
            if (bits < 0.0L || bits > 65535.0L || std::floor(bits) != bits)
                return runtimeError(Code::InvalidQuery, "value out of range for U16");
            return Value(static_cast<std::uint16_t>(bits));
        }
        case ValueType::I32:
            if (value < -2147483648.0L || value > 2147483647.0L)
                return runtimeError(Code::InvalidQuery, "value out of range for I32");
            return Value(static_cast<std::int32_t>(value));
        case ValueType::U32: {
            long double bits = value;
            if (bits < 0.0L && bits >= -2147483648.0L) bits += 4294967296.0L;
            if (bits < 0.0L || bits > 4294967295.0L || std::floor(bits) != bits)
                return runtimeError(Code::InvalidQuery, "value out of range for U32");
            return Value(static_cast<std::uint32_t>(bits));
        }
        case ValueType::I64:
            if (value < -9223372036854775808.0L || value > 9223372036854775807.0L)
                return runtimeError(Code::InvalidQuery, "value out of range for I64");
            return Value(static_cast<std::int64_t>(value));
        case ValueType::U64:
            if (value < 0.0L || value > 18446744073709551615.0L)
                return runtimeError(Code::InvalidQuery, "value out of range for U64");
            return Value(static_cast<std::uint64_t>(value));
        case ValueType::F32: {
            const float result = static_cast<float>(number);
            if (!std::isfinite(result))
                return runtimeError(Code::InvalidQuery, "float setValues value is not finite");
            return Value(result);
        }
        case ValueType::F64:
            return Value(number);
    }
    return runtimeError(Code::InvalidQuery, "unsupported value type");
}

inline const char* searchStopName(search::StopReason reason) {
    switch (reason) {
        case search::StopReason::Complete: return "Complete";
        case search::StopReason::HitLimit: return "HitLimit";
        case search::StopReason::ByteLimit: return "ByteLimit";
        case search::StopReason::Deadline: return "Deadline";
        case search::StopReason::Cancelled: return "Cancelled";
        case search::StopReason::ReadError: return "ReadError";
    }
    return "Unknown";
}

inline std::string describeSearchPartial(const search::SearchSummary& summary) {
    std::string text = "GG search was partial (stop=";
    text += searchStopName(summary.stopReason);
    text += ", candidates=" + std::to_string(summary.currentCount);
    text += ", scanned=" + std::to_string(summary.regionsScanned) + "/"
            + std::to_string(summary.regionsSelected) + " regions";
    text += ", read=" + std::to_string(summary.bytesRead) + " bytes";
    text += ", readErrors=" + std::to_string(summary.readErrors);
    text += ", elapsed=" + std::to_string(summary.elapsedMicros / 1000) + " ms)";
    return text;
}

inline bool numberToAddress(double number, std::uintptr_t& address, std::string& error) {
    if (!std::isfinite(number) || number < 0.0
            || number > 9007199254740992.0 || std::floor(number) != number) {
        error = "address must be a non-negative integer below 2^53";
        return false;
    }
    address = static_cast<std::uintptr_t>(number);
    return true;
}

inline bool numberToFlags(double number, std::uint32_t& flags, std::string& error) {
    if (!std::isfinite(number) || number < 0.0 || number > 4294967295.0
            || std::floor(number) != number) {
        error = "flags must be a non-negative 32-bit integer";
        return false;
    }
    flags = static_cast<std::uint32_t>(number);
    return true;
}

inline ResultValue<search::GroupToken> parseScalar(std::string_view text, ValueType type) {
    // Reuse the verified GG text parser by asking for two identical values.
    // Only the first parsed token is consumed.
    std::string combined;
    combined.reserve(text.size() * 2 + 4);
    combined.append(text.data(), text.size());
    combined.push_back(';');
    combined.append(text.data(), text.size());
    combined.append(":2");
    auto parsed = search::parseGroup(combined, type);
    if (!parsed) return parsed.error();
    return parsed.value().tokens.front();
}

inline ResultValue<search::RegionMask> mapGgRanges(std::int64_t rawMask) {
    const std::uint32_t bits = static_cast<std::uint32_t>(rawMask);
    if (bits == 0)
        return runtimeError(Code::InvalidQuery, "GG range mask must not be empty");
    search::RegionMask mapped = 0;
    if (bits & static_cast<std::uint32_t>(kRegionCHeap)) mapped |= search::kRegionAnonymous;
    if (bits & static_cast<std::uint32_t>(kRegionJavaHeap))
        mapped |= search::kRegionAnonymous | search::kRegionAshmem;
    if (bits & (static_cast<std::uint32_t>(kRegionCAlloc)
            | static_cast<std::uint32_t>(kRegionCData)
            | static_cast<std::uint32_t>(kRegionCBss)))
        mapped |= search::kRegionAnonymous;
    if (bits & static_cast<std::uint32_t>(kRegionAnonymous)) mapped |= search::kRegionAnonymous;
    if (bits & static_cast<std::uint32_t>(kRegionStack)) mapped |= search::kRegionStack;
    if (bits & (static_cast<std::uint32_t>(kRegionCodeApp)
            | static_cast<std::uint32_t>(kRegionCodeSys)))
        mapped |= search::kRegionExecutable | search::kRegionModule;
    if (bits & static_cast<std::uint32_t>(kRegionJava))
        mapped |= search::kRegionAnonymous | search::kRegionAshmem;
    if (bits & static_cast<std::uint32_t>(kRegionAshmem)) mapped |= search::kRegionAshmem;
    // These GG categories have no exact GGTool counterpart.  Keep them in
    // Other/Anonymous rather than silently widening to every readable mapping.
    if (bits & (static_cast<std::uint32_t>(kRegionBad)
            | static_cast<std::uint32_t>(kRegionPpspp)
            | static_cast<std::uint32_t>(kRegionVideo)
            | static_cast<std::uint32_t>(kRegionOther)))
        mapped |= search::kRegionOther;
    if (mapped == 0)
        return runtimeError(Code::InvalidQuery,
                "this GG range mask has no supported memory category");
    return mapped;
}

// Thread stacks and ART's thread-local bookkeeping are writable anonymous
// mappings, but on Android 10 reading some of them through /proc/self/mem can
// return EIO while the owning thread exits or the mapping is replaced.  The
// search core correctly reports any such read as Partial; GameGuardian-style
// value searches should not turn these unrelated runtime internals into a
// failed search.  Skip named thread/ART bookkeeping mappings and the small
// guard-page-bracketed, unnamed pthread stacks.  Ordinary anonymous fixtures
// and heaps (including the runtime's own large mapping in this project's
// device test) are not adjacent to guard pages and are kept.
inline bool isTransientRuntimeMapping(const std::vector<search::Region>& maps,
                                      std::size_t index) {
    const search::Region& region = maps[index];
    if (region.path.find("thread") != std::string::npos
            || region.path.find("indirect ref table") != std::string::npos)
        return true;
    if (!region.path.empty()) return false;
    bool guardBefore = false, guardAfter = false;
    for (std::size_t i = 0; i < maps.size(); ++i) {
        if (maps[i].end == region.start && !search::detail::isReadable(maps[i]))
            guardBefore = true;
        if (maps[i].start == region.end && !search::detail::isReadable(maps[i]))
            guardAfter = true;
    }
    return guardBefore && guardAfter;
}

// Hit::value carries the plaintext value.  These vectors live in the same
// process that a later full-memory search will read, so clear and overwrite
// their storage before starting another scan.  Page temporaries and the
// session's own hit vector are handled by the search header.
inline void wipeRuntimeHits(std::vector<search::Hit>& hits) noexcept {
    if (!hits.empty())
        std::memset(static_cast<void*>(hits.data()), 0, hits.capacity() * sizeof(search::Hit));
    hits.clear();
}

} // namespace detail

/**
 * Stateful GGLua result set for one module invocation.
 *
 * The default constructor is for generated Android modules.  Tests and host
 * tools can inject the two backends through the explicit constructor.
 */
class Context {
    ::ggtool::script::detail::Backend* memory_ = nullptr;
    search::detail::Backend* searchBackend_ = nullptr;
    // GameGuardian's default selected ranges are C/C++ heap through Anonymous
    // (bits 1..32, including JAVA_HEAP).  On Android those are writable regions;
    // selecting every readable mapping would also read multi-GiB read-only
    // pseudo mappings such as the CFI shadow.
    search::RegionMask rangeMask_ = search::kRegionAnonymous | search::kRegionAshmem;
    std::int64_t ggRangeMask_ = kRegionCHeap | kRegionJavaHeap
            | kRegionCAlloc | kRegionCData | kRegionCBss | kRegionAnonymous;
    bool writableOnly_ = true;
    std::vector<search::Hit> candidates_;
    std::vector<search::Hit> loaded_;
    bool loadedValid_ = false;
    std::string message_;

    ResultValue<search::SearchSpace> makeSpace(std::int64_t memoryFrom,
                                               std::int64_t memoryTo) {
        if (!searchBackend_)
            return detail::runtimeError(Code::ReaderUnavailable, "search backend is unavailable");
        std::vector<search::Region> maps;
        std::string error;
        if (!searchBackend_->snapshot(maps, error))
            return detail::runtimeError(Code::SearchIoFailed,
                    error.empty() ? "cannot read memory maps" : error);
        std::vector<search::Region> selected;
        const std::uint64_t from = memoryFrom > 0 ? static_cast<std::uint64_t>(memoryFrom) : 0;
        const std::uint64_t to = memoryTo >= 0 ? static_cast<std::uint64_t>(memoryTo)
                                               : std::numeric_limits<std::uint64_t>::max();
        for (std::size_t index = 0; index < maps.size(); ++index) {
            const search::Region& region = maps[index];
            if (!search::detail::isReadable(region)) continue;
            if (!search::detail::regionMatchesMask(region, rangeMask_)) continue;
            if (writableOnly_ && !search::detail::isWritable(region)) continue;
            if (detail::isTransientRuntimeMapping(maps, index)) continue;
            search::Region chosen = region;
            if (from > chosen.start) chosen.start = static_cast<std::uintptr_t>(from);
            if (to != std::numeric_limits<std::uint64_t>::max()
                    && to < chosen.end) chosen.end = static_cast<std::uintptr_t>(to + 1);
            if (chosen.end <= chosen.start) continue;
            chosen.fileOffset += chosen.start - region.start;
            selected.push_back(std::move(chosen));
        }
        if (selected.empty())
            return detail::runtimeError(Code::InvalidScope,
                    "no readable memory matches the selected GG ranges");
        return search::SearchSpace::fromRegions(std::move(selected));
    }

    Result startSearch(const std::string& text, std::uint32_t type,
                       std::int64_t memoryFrom, std::int64_t memoryTo, std::int64_t limit) {
        if (!memory_ || !searchBackend_)
            return detail::runtimeError(Code::ReaderUnavailable, "runtime backends are unavailable");
        ValueType valueType{};
        if (!detail::ggTypeToValueType(type, valueType))
            return detail::runtimeError(Code::InvalidQuery,
                    "unsupported GG value type (only BYTE/WORD/DWORD/QWORD/FLOAT/DOUBLE are supported)");
        if (limit < 0 || limit > static_cast<std::int64_t>(search::kHardMaxHits))
            return detail::runtimeError(Code::InvalidQuery, "gg.searchNumber limit is out of range");
        detail::wipeRuntimeHits(candidates_);
        detail::wipeRuntimeHits(loaded_);
        loadedValid_ = false;
        auto spaceResult = makeSpace(memoryFrom, memoryTo);
        if (!spaceResult) return spaceResult.error();
        search::Limits limits;
        limits.maxHits = limit > 0 ? static_cast<std::size_t>(limit) : search::kHardMaxHits;
        limits.maxBytes = search::kHardMaxBytes;
        limits.deadline = std::chrono::milliseconds(search::kHardMaxDeadlineMs);
        std::optional<search::Session> session;
        if (text.find(';') != std::string::npos) {
            auto group = search::parseGroup(text, valueType);
            if (!group) return group.error();
            // The parsed token vector lives on this process's heap and contains
            // the plaintext query values.  Exclude its whole storage from the
            // scan: otherwise the parser's own objects can satisfy the group
            // and drag their neighbouring heap words into the results.
            const std::uintptr_t tokenBegin =
                    reinterpret_cast<std::uintptr_t>(group.value().tokens.data());
            const std::uintptr_t tokenEnd =
                    tokenBegin + group.value().tokens.size() * sizeof(search::GroupToken);
            spaceResult.value().excludeRange(tokenBegin, tokenEnd);
            auto opened = search::detail::beginGroupWithBackend(std::move(spaceResult).value(),
                    group.value(), search::Alignment::Natural, limits, *searchBackend_);
            if (!opened) return opened.error();
            session.emplace(std::move(opened).value());
        } else {
            auto token = detail::parseScalar(text, valueType);
            if (!token) return token.error();
            if (token.value().any)
                return detail::runtimeError(Code::InvalidQuery,
                        "single-value search cannot use the 0~~0 any wildcard");
            search::SearchSpec spec;
            spec.type = valueType;
            spec.condition = search::Condition{token.value().compare, token.value().first,
                                              token.value().second};
            spec.alignment = search::Alignment::Natural;
            spec.limits = limits;
            auto opened = search::detail::beginWithBackend(std::move(spaceResult).value(),
                    spec, *searchBackend_);
            if (!opened) return opened.error();
            session.emplace(std::move(opened).value());
        }
        const search::SearchSummary summary = session->summary();
        if (summary.completeness != search::Completeness::Complete
                || summary.moreMatches != search::MoreMatches::No
                || summary.stopReason != search::StopReason::Complete)
            return detail::runtimeError(Code::PartialSession,
                    detail::describeSearchPartial(summary));
        auto page = session->page(0, summary.currentCount);
        if (!page) return page.error();
        detail::wipeRuntimeHits(candidates_);
        candidates_.reserve(page.value().hits.size());
        for (const auto& hit : page.value().hits) candidates_.push_back(hit);
        detail::wipeRuntimeHits(loaded_);
        detail::wipeRuntimeHits(page.value().hits);
        session->clear();
        loadedValid_ = false;
        return script::ok("search complete");
    }

    Result refineInternal(const std::string& text, std::uint32_t type) {
        ValueType valueType{};
        if (!detail::ggTypeToValueType(type, valueType))
            return detail::runtimeError(Code::InvalidQuery,
                    "unsupported GG value type for refine");
        if (text.find(';') != std::string::npos)
            return detail::runtimeError(Code::InvalidQuery,
                    "refining an existing result set with group text is not supported");
        auto token = detail::parseScalar(text, valueType);
        if (!token) return token.error();
        std::vector<search::Hit> kept;
        kept.reserve(candidates_.size());
        for (const auto& old : candidates_) {
            Value current{};
            std::string error;
            if (!detail::readValueAt(old.address, valueType, current, *memory_, error))
                continue;
            bool matched = token.value().any;
            if (!matched) {
                search::Condition condition{token.value().compare, token.value().first,
                                            token.value().second};
                matched = search::detail::evaluateKnown(valueType, current, condition);
            }
            if (!matched) continue;
            search::Hit hit = old;
            hit.type = valueType;
            hit.value = current;
            kept.push_back(std::move(hit));
        }
        candidates_.swap(kept);
        detail::wipeRuntimeHits(kept);
        detail::wipeRuntimeHits(loaded_);
        loadedValid_ = false;
        return script::ok("refine complete");
    }

    void updateCandidate(std::uintptr_t address, ValueType type, const Value& value) {
        for (auto& hit : candidates_) {
            if (hit.address == address) {
                hit.type = type;
                hit.value = value;
            }
        }
    }

public:
    Context() {
#ifdef __ANDROID__
        memory_ = &::ggtool::script::detail::processBackend();
        searchBackend_ = &search::detail::defaultBackend();
#endif
    }

    Context(::ggtool::script::detail::Backend& memory, search::detail::Backend& searchBackend)
            : memory_(&memory), searchBackend_(&searchBackend) {}

    Result clearResults() {
        detail::wipeRuntimeHits(candidates_);
        detail::wipeRuntimeHits(loaded_);
        loadedValid_ = false;
        return script::ok("results cleared");
    }

    Result searchNumber(const std::string& text, std::uint32_t type = kTypeAuto,
                        bool encrypted = false, std::uint32_t sign = kSignEqual,
                        std::int64_t memoryFrom = 0, std::int64_t memoryTo = -1,
                        std::int64_t limit = 0) {
        if (encrypted)
            return detail::runtimeError(Code::InvalidQuery,
                    "encrypted GG searches are not supported by the C++ runtime");
        if (sign != kSignEqual)
            return detail::runtimeError(Code::InvalidQuery,
                    "only gg.SIGN_EQUAL is supported for searchNumber/refineNumber");
        if (!candidates_.empty()) return refineInternal(text, type);
        return startSearch(text, type, memoryFrom, memoryTo, limit);
    }

    Result refineNumber(const std::string& text, std::uint32_t type = kTypeAuto,
                        bool encrypted = false, std::uint32_t sign = kSignEqual,
                        std::int64_t memoryFrom = 0, std::int64_t memoryTo = -1,
                        std::int64_t limit = 0) {
        (void)memoryFrom; (void)memoryTo; (void)limit;
        if (encrypted)
            return detail::runtimeError(Code::InvalidQuery,
                    "encrypted GG searches are not supported by the C++ runtime");
        if (sign != kSignEqual)
            return detail::runtimeError(Code::InvalidQuery,
                    "only gg.SIGN_EQUAL is supported for searchNumber/refineNumber");
        if (candidates_.empty()) return script::ok("no results to refine");
        return refineInternal(text, type);
    }

    ResultValue<ResultList> getResults(std::int64_t maxCount = 0, std::int64_t skip = 0) {
        if (maxCount < 0 || skip < 0)
            return detail::runtimeError(Code::InvalidQuery, "getResults count/skip is negative");
        const std::size_t total = candidates_.size();
        const std::size_t begin = std::min<std::size_t>(
                total, static_cast<std::size_t>(skip));
        const std::size_t available = total - begin;
        const std::size_t count = maxCount == 0 ? available
                : std::min<std::size_t>(available, static_cast<std::size_t>(maxCount));
        ResultList rows;
        rows.reserve(count);
        detail::wipeRuntimeHits(loaded_);
        loaded_.reserve(count);
        for (std::size_t index = 0; index < count; ++index) {
            const search::Hit& hit = candidates_[begin + index];
            ResultRow row;
            row.address = static_cast<double>(reinterpret_cast<std::uintptr_t>(hit.address));
            row.value = detail::valueToNumber(hit.type, hit.value);
            std::uint32_t flags = 0;
            detail::valueTypeToGgType(hit.type, flags);
            row.flags = static_cast<double>(flags);
            rows.push_back(row);
            loaded_.push_back(hit);
        }
        loadedValid_ = true;
        return rows;
    }

    std::int64_t getResultsCount() const {
        return static_cast<std::int64_t>(candidates_.size());
    }

    ResultValue<std::int64_t> editAll(const std::string& valueText, std::uint32_t type) {
        if (!memory_)
            return detail::runtimeError(Code::ReaderUnavailable, "memory backend is unavailable");
        if (!loadedValid_)
            return detail::runtimeError(Code::InvalidQuery,
                    "You must call gg.getResults before calling gg.editAll");
        ValueType valueType{};
        if (!detail::ggTypeToValueType(type, valueType))
            return detail::runtimeError(Code::InvalidQuery, "unsupported GG editAll value type");
        auto token = detail::parseScalar(valueText, valueType);
        if (!token) return token.error();
        if (token.value().any || token.value().compare != search::Compare::Eq)
            return detail::runtimeError(Code::InvalidQuery,
                    "gg.editAll value must be one scalar literal");
        const Value next = token.value().first;
        std::int64_t count = 0;
        for (auto& hit : loaded_) {
            std::string error;
            if (!detail::writeValueAt(hit.address, valueType, next, *memory_, error))
                return detail::runtimeError(Code::WriteFailed,
                        "editAll failed: " + error);
            hit.type = valueType;
            hit.value = next;
            updateCandidate(hit.address, valueType, next);
            ++count;
        }
        return count;
    }

    ResultValue<std::int64_t> setValues(const std::vector<WriteEntry>& entries) {
        if (!memory_)
            return detail::runtimeError(Code::ReaderUnavailable, "memory backend is unavailable");
        std::int64_t count = 0;
        for (const WriteEntry& entry : entries) {
            std::uintptr_t address = 0;
            std::uint32_t flags = 0;
            std::string error;
            if (!detail::numberToAddress(entry.address, address, error))
                return detail::runtimeError(Code::InvalidQuery, "setValues " + error);
            if (!detail::numberToFlags(entry.flags, flags, error))
                return detail::runtimeError(Code::InvalidQuery, "setValues " + error);
            ValueType type{};
            if (!detail::ggTypeToValueType(flags, type))
                return detail::runtimeError(Code::InvalidQuery,
                        "setValues unsupported GG value type");
            auto value = detail::numberToValue(type, entry.value);
            if (!value) return value.error();
            if (!detail::writeValueAt(address, type, value.value(), *memory_, error))
                return detail::runtimeError(Code::WriteFailed,
                        "setValues write failed: " + error);
            updateCandidate(address, type, value.value());
            ++count;
        }
        return count;
    }

    Result setRanges(std::int64_t mask) {
        auto mapped = detail::mapGgRanges(mask);
        if (!mapped) return mapped.error();
        rangeMask_ = mapped.value();
        ggRangeMask_ = mask;
        const std::uint32_t bits = static_cast<std::uint32_t>(mask);
        const std::uint32_t mayBeReadOnly = static_cast<std::uint32_t>(
                kRegionCodeApp | kRegionCodeSys | kRegionBad
                | kRegionPpspp | kRegionVideo | kRegionOther);
        // Heap/Anonymous/Stack/Ashmem entries in GG are writable regions.  If
        // the caller explicitly also asks for code or unknown/other regions,
        // keep their read-only pages too instead of dropping them globally.
        writableOnly_ = (bits & mayBeReadOnly) == 0;
        return script::ok("ranges set");
    }

    void notice(const std::string& text) {
        if (!message_.empty()) message_.push_back('\n');
        message_ += text;
    }

    const std::string& message() const { return message_; }
};

} // namespace runtime
} // namespace script
} // namespace ggtool

#endif // GGTOOL_GGLUA_RUNTIME_H
