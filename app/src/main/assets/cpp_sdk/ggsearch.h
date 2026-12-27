#ifndef GGTOOL_GGSEARCH_H
#define GGTOOL_GGSEARCH_H

// GGTool C++ search API, version 1.
//
// This is an in-process, read-only search engine. It never opens or changes
// another process. The public session owns its candidate set; there is no
// global "current results" state. Android uses a checked block reader instead
// of dereferencing addresses copied from /proc/self/maps.
//
// The header is C++17 and mirrors the interfaces used by the workbench.

#include "ggtool.h"

#include <algorithm>
#include <atomic>
#include <cctype>
#include <cerrno>
#include <chrono>
#include <cmath>
#include <cstdint>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <initializer_list>
#include <limits>
#include <memory>
#include <optional>
#include <sstream>
#include <string>
#include <string_view>
#include <type_traits>
#include <unordered_map>
#include <unordered_set>
#include <utility>
#include <variant>
#include <vector>

#ifdef __ANDROID__
#include <fcntl.h>
#include <sys/mman.h>
#include <unistd.h>
#endif

namespace ggtool {
namespace search {

inline constexpr int kSearchApiVersion = 1;

template<class T>
using ResultValue = script::ResultValue<T>;
using Error = script::Error;
using Code = script::Code;

inline Error makeError(Code code, std::string message) {
    return script::fail(code, std::move(message));
}

enum class ValueType : std::uint8_t { I8, U8, I16, U16, I32, U32, I64, U64, F32, F64 };
enum class Compare : std::uint8_t {
    Eq, Ne, Lt, Le, Gt, Ge, InRange, OutOfRange, BitEqual, BitNotEqual
};
enum class ChangeKind : std::uint8_t {
    Unchanged, Changed, Increased, Decreased, DeltaInRange, DeltaOutsideRange
};
using Alignment = script::Alignment;
enum class StopReason : std::uint8_t {
    Complete, HitLimit, ByteLimit, Deadline, Cancelled, ReadError
};
enum class Completeness : std::uint8_t { Complete, Partial };
enum class MoreMatches : std::uint8_t { No, Yes, Unknown };
enum class RefinePolicy : std::uint8_t { CompleteOnly, AllowPartialReadOnly };

using Value = std::variant<std::int8_t, std::uint8_t, std::int16_t, std::uint16_t,
                           std::int32_t, std::uint32_t, std::int64_t, std::uint64_t,
                           float, double>;

struct AddressRange {
    std::uintptr_t begin = 0;
    std::uintptr_t end = 0;
};

enum class RegionKind : std::uint8_t {
    ModuleImage, Anonymous, Stack, Ashmem, Readable, Writable, Executable, Other
};

using RegionMask = std::uint32_t;
inline constexpr RegionMask kRegionModule = 1u << 0;
inline constexpr RegionMask kRegionAnonymous = 1u << 1;
inline constexpr RegionMask kRegionStack = 1u << 2;
inline constexpr RegionMask kRegionAshmem = 1u << 3;
inline constexpr RegionMask kRegionReadable = 1u << 4;
inline constexpr RegionMask kRegionWritable = 1u << 5;
inline constexpr RegionMask kRegionExecutable = 1u << 6;
inline constexpr RegionMask kRegionOther = 1u << 7;
inline constexpr RegionMask kRegionAll =
        kRegionModule | kRegionAnonymous | kRegionStack | kRegionAshmem |
        kRegionReadable | kRegionWritable | kRegionExecutable | kRegionOther;

struct Region {
    std::uintptr_t start = 0;
    std::uintptr_t end = 0;
    std::uintptr_t fileOffset = 0;
    std::string permissions;
    std::string path;
    std::uint64_t inode = 0;
    RegionKind kind = RegionKind::Other;
    std::uint32_t id = 0;
};

struct Condition {
    Compare compare = Compare::Eq;
    Value first{};
    std::optional<Value> second;
};

struct ChangeCondition {
    ChangeKind kind = ChangeKind::Changed;
    std::optional<Value> first;
    std::optional<Value> second;
};

using Limits = script::Limits;
using SearchOptions = script::SearchOptions;

inline constexpr std::size_t kDefaultMaxHits = 4096;
inline constexpr std::size_t kHardMaxHits = 65536;
inline constexpr std::uint64_t kDefaultMaxBytes = 256ull * 1024 * 1024;
inline constexpr std::uint64_t kHardMaxBytes = 2048ull * 1024 * 1024;
inline constexpr std::uint64_t kDefaultDeadlineMs = 3000;
inline constexpr std::uint64_t kHardMaxDeadlineMs = 60000;
inline constexpr std::size_t kScanChunkBytes = 64 * 1024;
inline constexpr std::size_t kMaxPageSize = 65536;
inline constexpr std::size_t kMaxPatternTokens = 64;
inline constexpr std::size_t kMaxPatternBytes = 65536;
inline constexpr std::uint32_t kDefaultGroupSize = 512;

struct SearchSpec : SearchOptions {
    ValueType type = ValueType::U32;
    Condition condition;
};

struct SearchSummary {
    StopReason stopReason = StopReason::Complete;
    Completeness completeness = Completeness::Complete;
    MoreMatches moreMatches = MoreMatches::No;
    std::size_t currentCount = 0;
    std::size_t regionsSelected = 0;
    std::size_t regionsScanned = 0;
    std::size_t regionsSkipped = 0;
    std::uint64_t bytesRead = 0;
    std::size_t readErrors = 0;
    std::size_t removedUnreadable = 0;
    std::size_t removedMismatch = 0;
    std::uint64_t elapsedMicros = 0;
    std::uint32_t generation = 0;
};

struct Hit {
    std::uintptr_t address = 0;
    ValueType type = ValueType::U32;
    Value value{};
    std::optional<Value> previousValue;
    std::uint32_t regionId = 0;
    std::uint64_t serial = 0;
};

namespace detail {
inline void wipeHitVector(std::vector<Hit>& hits) noexcept {
    if (!hits.empty()) std::memset(static_cast<void*>(hits.data()), 0, hits.capacity() * sizeof(Hit));
    hits.clear();
}

}  // namespace detail

struct ViewFilter {
    std::optional<std::uintptr_t> addressMin;
    std::optional<std::uintptr_t> addressMax;
    std::optional<Value> valueMin;
    std::optional<Value> valueMax;
    std::optional<ValueType> type;
};

struct Page {
    std::uint32_t generation = 0;
    std::size_t offset = 0;
    std::size_t total = 0;
    std::vector<Hit> hits;
};

struct Snapshot {
    std::uint32_t generation = 0;
    SearchSummary summary;
    std::vector<Hit> hits;
};

struct PatternToken {
    std::uint32_t byteOffset = 0;
    ValueType type = ValueType::U32;
    Compare compare = Compare::Eq;
    Value first{};
    std::optional<Value> second;
};

struct Pattern {
    std::uint32_t spanBytes = 0;
    std::vector<PatternToken> tokens;
};

struct BytePattern {
    std::vector<std::uint8_t> bytes;
    std::vector<std::uint8_t> mask;
};

/**
 * One typed value condition of a GG-style group search (union search).
 *
 * groupSize is exclusive: all matched value start addresses must differ by
 * less than groupSize.  any=true matches every value of `type`; it is the
 * "0~~0" wildcard supported by GG in (especially ordered) group searches.
 */
struct GroupToken {
    ValueType type = ValueType::U32;
    Compare compare = Compare::Eq;
    Value first{};
    std::optional<Value> second;
    bool any = false;
};

struct GroupPattern {
    std::uint32_t groupSize = kDefaultGroupSize;
    bool ordered = false;
    std::vector<GroupToken> tokens;
};

class CancellationToken {
public:
    CancellationToken() : flag_(std::make_shared<std::atomic<bool>>(false)) {}
    void cancel() const noexcept { flag_->store(true, std::memory_order_release); }
    bool cancelled() const noexcept { return flag_->load(std::memory_order_acquire); }
private:
    std::shared_ptr<std::atomic<bool>> flag_;
};

namespace detail {

inline std::size_t typeSize(ValueType type) {
    switch (type) {
        case ValueType::I8: case ValueType::U8: return 1;
        case ValueType::I16: case ValueType::U16: return 2;
        case ValueType::I32: case ValueType::U32: case ValueType::F32: return 4;
        case ValueType::I64: case ValueType::U64: case ValueType::F64: return 8;
    }
    return 0;
}

inline bool isFloating(ValueType type) {
    return type == ValueType::F32 || type == ValueType::F64;
}

inline bool isSigned(ValueType type) {
    return type == ValueType::I8 || type == ValueType::I16 ||
           type == ValueType::I32 || type == ValueType::I64;
}

inline bool valueMatchesType(ValueType type, const Value& value) {
    return value.index() == static_cast<std::size_t>(type);
}

template<class T>
inline T loadLittleEndian(const unsigned char* bytes) {
    if constexpr (std::is_floating_point<T>::value) {
        using U = typename std::conditional<sizeof(T) == 4, std::uint32_t, std::uint64_t>::type;
        U bits = 0;
        for (std::size_t i = 0; i < sizeof(T); ++i)
            bits |= static_cast<U>(bytes[i]) << (8 * i);
        T result{};
        std::memcpy(&result, &bits, sizeof(T));
        return result;
    } else {
        using U = typename std::make_unsigned<T>::type;
        U bits = 0;
        for (std::size_t i = 0; i < sizeof(T); ++i)
            bits |= static_cast<U>(bytes[i]) << (8 * i);
        T result{};
        std::memcpy(&result, &bits, sizeof(T));
        return result;
    }
}

inline Value decodeValue(ValueType type, const unsigned char* bytes) {
    switch (type) {
        case ValueType::I8: return Value(loadLittleEndian<std::int8_t>(bytes));
        case ValueType::U8: return Value(loadLittleEndian<std::uint8_t>(bytes));
        case ValueType::I16: return Value(loadLittleEndian<std::int16_t>(bytes));
        case ValueType::U16: return Value(loadLittleEndian<std::uint16_t>(bytes));
        case ValueType::I32: return Value(loadLittleEndian<std::int32_t>(bytes));
        case ValueType::U32: return Value(loadLittleEndian<std::uint32_t>(bytes));
        case ValueType::I64: return Value(loadLittleEndian<std::int64_t>(bytes));
        case ValueType::U64: return Value(loadLittleEndian<std::uint64_t>(bytes));
        case ValueType::F32: return Value(loadLittleEndian<float>(bytes));
        case ValueType::F64: return Value(loadLittleEndian<double>(bytes));
    }
    return Value(std::int8_t(0));
}

// During a scan, hit values are kept obfuscated in Hit::serial.  A hit buffer
// is itself process memory: storing plaintext values there lets a long search
// find its own result pages again (especially with GG group searches).  The
// session restores the typed values after scanning, before it publishes hits.
inline constexpr std::uint64_t kScanValueMask = 0xa55a5ac33cc36969ull;

template<class T>
inline std::uint64_t scalarBits(T value) {
    std::uint64_t bits = 0;
    std::memcpy(&bits, &value, sizeof(T));
    return bits;
}

inline std::uint64_t scanValueBits(ValueType type, const Value& value) {
    switch (type) {
        case ValueType::I8: return scalarBits(std::get<std::int8_t>(value));
        case ValueType::U8: return scalarBits(std::get<std::uint8_t>(value));
        case ValueType::I16: return scalarBits(std::get<std::int16_t>(value));
        case ValueType::U16: return scalarBits(std::get<std::uint16_t>(value));
        case ValueType::I32: return scalarBits(std::get<std::int32_t>(value));
        case ValueType::U32: return scalarBits(std::get<std::uint32_t>(value));
        case ValueType::I64: return scalarBits(std::get<std::int64_t>(value));
        case ValueType::U64: return std::get<std::uint64_t>(value);
        case ValueType::F32: return scalarBits(std::get<float>(value));
        case ValueType::F64: return scalarBits(std::get<double>(value));
    }
    return 0;
}

inline Value scanValueFromBits(ValueType type, std::uint64_t bits) {
    unsigned char bytes[8] = {};
    for (std::size_t i = 0; i < typeSize(type); ++i)
        bytes[i] = static_cast<unsigned char>((bits >> (8 * i)) & 0xffu);
    return decodeValue(type, bytes);
}

// A deliberately non-matching placeholder while the scan is in progress.
// The real value is restored from Hit::serial after scanning has finished.
inline Value placeholderHitValue() {
    return Value(std::uint64_t(0x7ff8deadbeefcafeull));
}

inline void restoreScanValues(std::vector<Hit>& hits) {
    for (std::size_t index = 0; index < hits.size(); ++index) {
        Hit& hit = hits[index];
        hit.value = scanValueFromBits(hit.type, hit.serial ^ kScanValueMask);
        hit.serial = index;
    }
}

inline bool validType(ValueType type) {
    return static_cast<unsigned>(type) <= static_cast<unsigned>(ValueType::F64);
}

template<class T>
inline bool bitsEqual(const T& a, const T& b) {
    using U = typename std::conditional<sizeof(T) == 1, std::uint8_t,
              typename std::conditional<sizeof(T) == 2, std::uint16_t,
              typename std::conditional<sizeof(T) == 4, std::uint32_t, std::uint64_t>::type>::type>::type;
    U x = 0, y = 0;
    std::memcpy(&x, &a, sizeof(T));
    std::memcpy(&y, &b, sizeof(T));
    return x == y;
}

template<class T>
inline bool compareTyped(const T& current, const Condition& condition) {
    const T& first = std::get<T>(condition.first);
    if constexpr (std::is_floating_point<T>::value) {
        if (condition.compare == Compare::BitEqual || condition.compare == Compare::BitNotEqual) {
            const bool same = bitsEqual(current, first);
            return condition.compare == Compare::BitEqual ? same : !same;
        }
    }
    switch (condition.compare) {
        case Compare::Eq: return current == first;
        case Compare::Ne: return current != first;
        case Compare::Lt: return current < first;
        case Compare::Le: return current <= first;
        case Compare::Gt: return current > first;
        case Compare::Ge: return current >= first;
        case Compare::BitEqual: return current == first;
        case Compare::BitNotEqual: return current != first;
        case Compare::InRange:
        case Compare::OutOfRange: {
            const T second = std::get<T>(*condition.second);
            if constexpr (std::is_floating_point<T>::value) {
                if (std::isnan(current)) return false;
            }
            const bool inside = current >= first && current <= second;
            return condition.compare == Compare::InRange ? inside : !inside;
        }
    }
    return false;
}

inline bool evaluateKnown(ValueType type, const Value& current, const Condition& condition) {
    switch (type) {
        case ValueType::I8: return compareTyped<std::int8_t>(std::get<std::int8_t>(current), condition);
        case ValueType::U8: return compareTyped<std::uint8_t>(std::get<std::uint8_t>(current), condition);
        case ValueType::I16: return compareTyped<std::int16_t>(std::get<std::int16_t>(current), condition);
        case ValueType::U16: return compareTyped<std::uint16_t>(std::get<std::uint16_t>(current), condition);
        case ValueType::I32: return compareTyped<std::int32_t>(std::get<std::int32_t>(current), condition);
        case ValueType::U32: return compareTyped<std::uint32_t>(std::get<std::uint32_t>(current), condition);
        case ValueType::I64: return compareTyped<std::int64_t>(std::get<std::int64_t>(current), condition);
        case ValueType::U64: return compareTyped<std::uint64_t>(std::get<std::uint64_t>(current), condition);
        case ValueType::F32: return compareTyped<float>(std::get<float>(current), condition);
        case ValueType::F64: return compareTyped<double>(std::get<double>(current), condition);
    }
    return false;
}

template<class T>
inline bool boundedEqual(const T& a, const T& b) {
    if constexpr (std::is_floating_point<T>::value) {
        if (std::isnan(a) || std::isnan(b)) return false;
    }
    return a == b;
}

template<class T>
inline bool deltaTyped(const T& oldValue, const T& current,
                       const ChangeCondition& condition) {
    if constexpr (std::is_floating_point<T>::value) {
        const long double difference = static_cast<long double>(current)
                                     - static_cast<long double>(oldValue);
        if (std::isnan(static_cast<double>(difference))) return false;
        const long double low = static_cast<long double>(std::get<T>(*condition.first));
        const long double high = static_cast<long double>(std::get<T>(*condition.second));
        const bool inside = difference >= low && difference <= high;
        return condition.kind == ChangeKind::DeltaInRange ? inside : !inside;
    } else {
        const __int128 difference = static_cast<__int128>(current)
                                  - static_cast<__int128>(oldValue);
        const __int128 low = static_cast<__int128>(std::get<T>(*condition.first));
        const __int128 high = static_cast<__int128>(std::get<T>(*condition.second));
        const bool inside = difference >= low && difference <= high;
        return condition.kind == ChangeKind::DeltaInRange ? inside : !inside;
    }
}

template<class T>
inline bool changeTyped(const T& oldValue, const T& current,
                        const ChangeCondition& condition) {
    switch (condition.kind) {
        case ChangeKind::Unchanged: return boundedEqual(current, oldValue);
        case ChangeKind::Changed: return !boundedEqual(current, oldValue);
        case ChangeKind::Increased: return current > oldValue;
        case ChangeKind::Decreased: return current < oldValue;
        case ChangeKind::DeltaInRange:
        case ChangeKind::DeltaOutsideRange: return deltaTyped(oldValue, current, condition);
    }
    return false;
}

inline bool evaluateChange(ValueType type, const Value& oldValue, const Value& current,
                           const ChangeCondition& condition) {
    switch (type) {
        case ValueType::I8: return changeTyped<std::int8_t>(std::get<std::int8_t>(oldValue), std::get<std::int8_t>(current), condition);
        case ValueType::U8: return changeTyped<std::uint8_t>(std::get<std::uint8_t>(oldValue), std::get<std::uint8_t>(current), condition);
        case ValueType::I16: return changeTyped<std::int16_t>(std::get<std::int16_t>(oldValue), std::get<std::int16_t>(current), condition);
        case ValueType::U16: return changeTyped<std::uint16_t>(std::get<std::uint16_t>(oldValue), std::get<std::uint16_t>(current), condition);
        case ValueType::I32: return changeTyped<std::int32_t>(std::get<std::int32_t>(oldValue), std::get<std::int32_t>(current), condition);
        case ValueType::U32: return changeTyped<std::uint32_t>(std::get<std::uint32_t>(oldValue), std::get<std::uint32_t>(current), condition);
        case ValueType::I64: return changeTyped<std::int64_t>(std::get<std::int64_t>(oldValue), std::get<std::int64_t>(current), condition);
        case ValueType::U64: return changeTyped<std::uint64_t>(std::get<std::uint64_t>(oldValue), std::get<std::uint64_t>(current), condition);
        case ValueType::F32: return changeTyped<float>(std::get<float>(oldValue), std::get<float>(current), condition);
        case ValueType::F64: return changeTyped<double>(std::get<double>(oldValue), std::get<double>(current), condition);
    }
    return false;
}

template<class T>
inline bool orderedBounds(const T& low, const T& high, bool floating) {
    if (floating && (std::isnan(low) || std::isnan(high))) return false;
    return low <= high;
}

inline bool numericBounds(ValueType type, const Value& low, const Value& high) {
    switch (type) {
        case ValueType::I8: return orderedBounds(std::get<std::int8_t>(low), std::get<std::int8_t>(high), false);
        case ValueType::U8: return orderedBounds(std::get<std::uint8_t>(low), std::get<std::uint8_t>(high), false);
        case ValueType::I16: return orderedBounds(std::get<std::int16_t>(low), std::get<std::int16_t>(high), false);
        case ValueType::U16: return orderedBounds(std::get<std::uint16_t>(low), std::get<std::uint16_t>(high), false);
        case ValueType::I32: return orderedBounds(std::get<std::int32_t>(low), std::get<std::int32_t>(high), false);
        case ValueType::U32: return orderedBounds(std::get<std::uint32_t>(low), std::get<std::uint32_t>(high), false);
        case ValueType::I64: return orderedBounds(std::get<std::int64_t>(low), std::get<std::int64_t>(high), false);
        case ValueType::U64: return orderedBounds(std::get<std::uint64_t>(low), std::get<std::uint64_t>(high), false);
        case ValueType::F32: return orderedBounds(std::get<float>(low), std::get<float>(high), true);
        case ValueType::F64: return orderedBounds(std::get<double>(low), std::get<double>(high), true);
    }
    return false;
}

inline bool validateKnown(ValueType type, const Condition& condition) {
    if (!validType(type) || !valueMatchesType(type, condition.first))
        return false;
    switch (condition.compare) {
        case Compare::Eq: case Compare::Ne: case Compare::Lt: case Compare::Le:
        case Compare::Gt: case Compare::Ge: case Compare::BitEqual: case Compare::BitNotEqual:
            return !condition.second.has_value();
        case Compare::InRange: case Compare::OutOfRange:
            return condition.second.has_value()
                && valueMatchesType(type, *condition.second)
                && numericBounds(type, condition.first, *condition.second);
    }
    return false;
}

inline bool validateChange(ValueType type, const ChangeCondition& condition) {
    switch (condition.kind) {
        case ChangeKind::Unchanged: case ChangeKind::Changed:
        case ChangeKind::Increased: case ChangeKind::Decreased:
            return !condition.first.has_value() && !condition.second.has_value();
        case ChangeKind::DeltaInRange: case ChangeKind::DeltaOutsideRange:
            return condition.first.has_value() && condition.second.has_value()
                && valueMatchesType(type, *condition.first)
                && valueMatchesType(type, *condition.second)
                && numericBounds(type, *condition.first, *condition.second);
    }
    return false;
}

inline bool validatePattern(const Pattern& pattern) {
    if (pattern.spanBytes == 0 || pattern.spanBytes > kMaxPatternBytes
            || pattern.tokens.empty() || pattern.tokens.size() > kMaxPatternTokens)
        return false;
    if (pattern.tokens.front().byteOffset != 0) return false;
    std::size_t previousEnd = 0;
    for (std::size_t i = 0; i < pattern.tokens.size(); ++i) {
        const PatternToken& token = pattern.tokens[i];
        if (!validType(token.type)) return false;
        const std::size_t width = typeSize(token.type);
        if (i > 0 && token.byteOffset < previousEnd) return false;
        if (static_cast<std::size_t>(token.byteOffset) > pattern.spanBytes
                || width > static_cast<std::size_t>(pattern.spanBytes) - token.byteOffset)
            return false;
        if (!validateKnown(token.type,
                Condition{token.compare, token.first, token.second})) return false;
        previousEnd = static_cast<std::size_t>(token.byteOffset) + width;
        if (previousEnd > pattern.spanBytes) return false;
    }
    return true;
}

inline bool validateGroup(const GroupPattern& group) {
    if (group.groupSize < 2 || group.groupSize > kMaxPatternBytes) return false;
    if (group.tokens.size() < 2 || group.tokens.size() > kMaxPatternTokens) return false;
    for (const GroupToken& token : group.tokens) {
        if (!validType(token.type)) return false;
        if (token.any) continue;
        if (!validateKnown(token.type,
                Condition{token.compare, token.first, token.second})) return false;
    }
    return true;
}

inline std::string_view trimGroupText(std::string_view value) {
    while (!value.empty() && std::isspace(static_cast<unsigned char>(value.front())))
        value.remove_prefix(1);
    while (!value.empty() && std::isspace(static_cast<unsigned char>(value.back())))
        value.remove_suffix(1);
    return value;
}

inline int groupHexDigit(char value) {
    if (value >= '0' && value <= '9') return value - '0';
    if (value >= 'a' && value <= 'f') return value - 'a' + 10;
    if (value >= 'A' && value <= 'F') return value - 'A' + 10;
    return -1;
}

inline bool parseGroupUnsigned(std::string_view digits, unsigned base,
                               unsigned __int128& parsed) {
    parsed = 0;
    if (digits.empty()) return false;
    const unsigned __int128 limit = ~static_cast<unsigned __int128>(0);
    for (char value : digits) {
        const int digit = groupHexDigit(value);
        if (digit < 0 || static_cast<unsigned>(digit) >= base) return false;
        if (parsed > (limit - static_cast<unsigned>(digit)) / base) return false;
        parsed = parsed * base + static_cast<unsigned>(digit);
    }
    return true;
}

inline bool groupTypeForLetter(char value, ValueType fallback, ValueType& type) {
    switch (std::toupper(static_cast<unsigned char>(value))) {
        case 'B': type = ValueType::U8; return true;
        case 'W': type = ValueType::U16; return true;
        case 'D': type = ValueType::U32; return true;
        case 'Q': type = ValueType::U64; return true;
        case 'F': type = ValueType::F32; return true;
        case 'E': type = ValueType::F64; return true;
        case 'A': type = fallback; return true;
        default: return false;
    }
}

inline bool isGroupTypeLetter(char value) {
    switch (std::toupper(static_cast<unsigned char>(value))) {
        case 'B': case 'W': case 'D': case 'Q': case 'F': case 'E':
        case 'X': case 'A':
            return true;
        default:
            return false;
    }
}

/**
 * Split an optional GG type suffix (B/W/D/Q/F/E/A) from a literal and then
 * the optional hex notation suffix (h/r).  "0x..." is a plain hex integer and
 * never owns a type suffix.
 */
inline bool splitGroupLiteral(std::string_view text, ValueType fallback,
                              std::string_view& number, ValueType& type,
                              bool& explicitType, std::string& error) {
    number = text;
    type = fallback;
    explicitType = false;
    if (number.empty()) {
        error = "empty group value";
        return false;
    }
    const bool prefixed = number.size() > 1 && number[0] == '0'
            && (number[1] == 'x' || number[1] == 'X');
    if (!prefixed && isGroupTypeLetter(number.back())) {
        const char suffix = number.back();
        if (suffix == 'X' || suffix == 'x') {
            error = "GG XOR value type is not available in C++ group search";
            return false;
        }
        if (!groupTypeForLetter(suffix, fallback, type)) {
            error = "unknown GG group value type suffix";
            return false;
        }
        explicitType = suffix != 'A' && suffix != 'a';
        number.remove_suffix(1);
    }
    if (number.empty()) {
        error = "group value is missing before its type suffix";
        return false;
    }
    return true;
}

inline Value groupIntegerValue(ValueType type, unsigned __int128 bits) {
    switch (type) {
        case ValueType::I8: return Value(static_cast<std::int8_t>(static_cast<std::uint8_t>(bits)));
        case ValueType::U8: return Value(static_cast<std::uint8_t>(bits));
        case ValueType::I16: return Value(static_cast<std::int16_t>(static_cast<std::uint16_t>(bits)));
        case ValueType::U16: return Value(static_cast<std::uint16_t>(bits));
        case ValueType::I32: return Value(static_cast<std::int32_t>(static_cast<std::uint32_t>(bits)));
        case ValueType::U32: return Value(static_cast<std::uint32_t>(bits));
        case ValueType::I64: return Value(static_cast<std::int64_t>(static_cast<std::uint64_t>(bits)));
        case ValueType::U64: return Value(static_cast<std::uint64_t>(bits));
        case ValueType::F32: case ValueType::F64: break;
    }
    return Value(static_cast<std::int8_t>(0));
}

inline bool groupValueIsZero(const Value& value) {
    return std::visit([](const auto& item) -> bool {
        using T = typename std::decay<decltype(item)>::type;
        if constexpr (std::is_arithmetic<T>::value) return item == T(0);
        return false;
    }, value);
}

/** Parse B/W/Q/D integer literals (GG's usual signed/unsigned bit range). */
inline bool parseGroupInteger(std::string_view number, ValueType type, Value& value,
                              std::string& error) {
    std::string_view digits = trimGroupText(number);
    bool negative = false;
    if (!digits.empty() && (digits.front() == '+' || digits.front() == '-')) {
        negative = digits.front() == '-';
        digits.remove_prefix(1);
    }
    if (digits.empty()) {
        error = "empty integer literal";
        return false;
    }
    bool hex = false;
    bool reverseBytes = false;
    if (digits.size() > 1 && (digits.back() == 'h' || digits.back() == 'H')) {
        hex = true;
        digits.remove_suffix(1);
    } else if (digits.size() > 1 && (digits.back() == 'r' || digits.back() == 'R')) {
        hex = true;
        reverseBytes = true;
        digits.remove_suffix(1);
    } else if (digits.size() > 2 && digits[0] == '0'
            && (digits[1] == 'x' || digits[1] == 'X')) {
        hex = true;
        digits.remove_prefix(2);
    }
    if (digits.empty()) {
        error = "integer literal has no digits";
        return false;
    }
    const unsigned bits = static_cast<unsigned>(typeSize(type)) * 8u;
    if (bits != 8u && bits != 16u && bits != 32u && bits != 64u) {
        error = "integer literal used with a floating-point group type";
        return false;
    }
    const unsigned __int128 modulus = static_cast<unsigned __int128>(1) << bits;
    const unsigned __int128 mask = modulus - 1;
    unsigned __int128 parsed = 0;
    if (reverseBytes) {
        if (!hex || negative || (digits.size() & 1u) != 0) {
            error = "GG r-hex needs an even number of hex digits without a sign";
            return false;
        }
        for (std::size_t index = 0; index < digits.size(); index += 2) {
            const int high = groupHexDigit(digits[index]);
            const int low = groupHexDigit(digits[index + 1]);
            if (high < 0 || low < 0) {
                error = "invalid hex digit in r-hex literal";
                return false;
            }
            parsed |= static_cast<unsigned __int128>(high * 16 + low) << (8 * (index / 2));
            if (parsed > mask) {
                error = "hex literal is wider than the selected group value type";
                return false;
            }
        }
    } else if (!parseGroupUnsigned(digits, hex ? 16u : 10u, parsed)) {
        error = "invalid group integer literal";
        return false;
    }
    if (negative) {
        const unsigned __int128 widthLimit = static_cast<unsigned __int128>(1) << (bits - 1);
        if (parsed > widthLimit) {
            error = "negative group literal is outside the selected type width";
            return false;
        }
        parsed = (modulus - parsed) & mask;
    } else if (parsed > mask) {
        error = "group literal is outside the selected type width";
        return false;
    }
    value = groupIntegerValue(type, parsed & mask);
    return true;
}

/** Parse F (float) and E (double) literals, including GG's h/r bit-pattern form. */
inline bool parseGroupFloating(std::string_view number, ValueType type, Value& value,
                               std::string& error) {
    std::string text(trimGroupText(number));
    if (text.empty()) {
        error = "empty floating-point literal";
        return false;
    }
    bool hexBits = false;
    bool reverseBytes = false;
    if (text.size() > 1 && (text.back() == 'h' || text.back() == 'H')) {
        hexBits = true;
        text.pop_back();
    } else if (text.size() > 1 && (text.back() == 'r' || text.back() == 'R')) {
        hexBits = true;
        reverseBytes = true;
        text.pop_back();
    }
    if (hexBits) {
        unsigned __int128 parsed = 0;
        if (!parseGroupUnsigned(text, 16u, parsed)) {
            error = "invalid floating-point hex bit pattern";
            return false;
        }
        const unsigned bits = type == ValueType::F32 ? 32u : 64u;
        if (reverseBytes) {
            unsigned __int128 reversed = 0;
            for (unsigned index = 0; index < bits / 8u; ++index) {
                const unsigned shift = (bits / 8u - 1u - index) * 8u;
                reversed |= ((parsed >> shift) & 0xffu) << (index * 8u);
            }
            parsed = reversed;
        }
        if (type == ValueType::F32) {
            if (parsed > 0xffffffffu) {
                error = "float hex literal is wider than 32 bits";
                return false;
            }
            const std::uint32_t bitsValue = static_cast<std::uint32_t>(parsed);
            float result = 0.0f;
            std::memcpy(&result, &bitsValue, sizeof(result));
            value = Value(result);
        } else {
            const std::uint64_t bitsValue = static_cast<std::uint64_t>(parsed);
            double result = 0.0;
            std::memcpy(&result, &bitsValue, sizeof(result));
            value = Value(result);
        }
        return true;
    }
    errno = 0;
    char* end = nullptr;
    if (type == ValueType::F32) {
        const float parsed = std::strtof(text.c_str(), &end);
        if (end != text.c_str() + text.size() || errno == ERANGE) {
            error = "invalid float literal";
            return false;
        }
        value = Value(parsed);
    } else {
        const double parsed = std::strtod(text.c_str(), &end);
        if (end != text.c_str() + text.size() || errno == ERANGE) {
            error = "invalid double literal";
            return false;
        }
        value = Value(parsed);
    }
    return true;
}

inline bool parseGroupLiteral(std::string_view number, ValueType type, Value& value,
                              std::string& error) {
    if (type == ValueType::F32 || type == ValueType::F64)
        return parseGroupFloating(number, type, value, error);
    return parseGroupInteger(number, type, value, error);
}

inline bool parseGroupTextToken(std::string_view piece, ValueType defaultType,
                                GroupToken& token, std::string& error) {
    std::string_view left = piece;
    std::string_view right;
    bool range = false;
    bool outside = false;
    const std::size_t doubleTilde = piece.find("~~");
    if (doubleTilde != std::string_view::npos) {
        if (piece.find("~~", doubleTilde + 2) != std::string_view::npos) {
            error = "group value has more than one '~~' range operator";
            return false;
        }
        left = trimGroupText(piece.substr(0, doubleTilde));
        right = trimGroupText(piece.substr(doubleTilde + 2));
        range = true;
        outside = true;
    } else {
        const std::size_t tilde = piece.find('~');
        if (tilde != std::string_view::npos) {
            if (piece.find('~', tilde + 1) != std::string_view::npos) {
                error = "group value has more than one '~' range operator";
                return false;
            }
            left = trimGroupText(piece.substr(0, tilde));
            right = trimGroupText(piece.substr(tilde + 1));
            range = true;
        }
    }
    if (left.empty() || (range && right.empty())) {
        error = "range literal is missing one of its bounds";
        return false;
    }

    std::string_view leftNumber;
    std::string_view rightNumber;
    ValueType leftType = defaultType;
    ValueType rightType = defaultType;
    bool leftExplicit = false;
    bool rightExplicit = false;
    if (!splitGroupLiteral(left, defaultType, leftNumber, leftType, leftExplicit, error))
        return false;
    if (range) {
        if (!splitGroupLiteral(right, defaultType, rightNumber, rightType, rightExplicit, error))
            return false;
        if (leftExplicit && rightExplicit && leftType != rightType) {
            error = "range bounds use different GG value types";
            return false;
        }
    }
    const ValueType type = leftExplicit ? leftType
            : rightExplicit ? rightType : defaultType;
    Value first{};
    Value second{};
    if (!parseGroupLiteral(leftNumber, type, first, error)) return false;
    if (range && !parseGroupLiteral(rightNumber, type, second, error)) return false;

    Compare compare = range ? (outside ? Compare::OutOfRange : Compare::InRange)
                            : Compare::Eq;
    Condition condition;
    condition.compare = compare;
    condition.first = first;
    if (range) condition.second = second;
    if (range) {
        if (!validateKnown(type, condition)) {
            if (!condition.second.has_value()) {
                error = "range literal is missing one of its bounds";
                return false;
            }
            Value swapped = condition.first;
            condition.first = *condition.second;
            condition.second = swapped;
            if (!validateKnown(type, condition)) {
                error = "range bounds are invalid for the selected GG value type";
                return false;
            }
        }
    } else if (!validateKnown(type, condition)) {
        error = "group value is invalid for its GG value type";
        return false;
    }
    token = GroupToken{};
    token.type = type;
    token.compare = condition.compare;
    token.first = condition.first;
    token.second = condition.second;
    token.any = outside && groupValueIsZero(condition.first)
            && groupValueIsZero(*condition.second);
    return true;
}

/**
 * Parse the GG "group search" text form:
 *   value1;value2;...;valueN[:size]     unordered
 *   value1;value2;...;valueN::size      ordered
 * Values may use B/W/D/Q/F/E suffixes, ~ inclusive ranges, ~~ excluded ranges
 * and the GG "0~~0" any-value wildcard.  A group has 2..64 values and its size
 * is in 2..65536 (default 512).  All matched start addresses must differ by
 * less than size, matching GameGuardian 101.1's group-search behaviour.
 */
inline ResultValue<GroupPattern> parseGroupText(std::string_view text, ValueType defaultType) {
    if (!validType(defaultType))
        return makeError(Code::InvalidQuery, "group default type is invalid");
    const std::string_view input = trimGroupText(text);
    if (input.empty()) return makeError(Code::InvalidQuery, "empty GG group search text");

    bool ordered = false;
    std::string_view body;
    std::string_view sizeText;
    const std::size_t orderedColon = input.find("::");
    if (orderedColon != std::string_view::npos) {
        ordered = true;
        body = trimGroupText(input.substr(0, orderedColon));
        sizeText = trimGroupText(input.substr(orderedColon + 2));
        if (body.find("::") != std::string_view::npos || sizeText.find("::") != std::string_view::npos)
            return makeError(Code::InvalidQuery, "GG group text has more than one '::'");
        if (sizeText.find(':') != std::string_view::npos)
            return makeError(Code::InvalidQuery, "GG ordered group size contains ':'");
    } else {
        const std::size_t colon = input.find(':');
        if (colon != std::string_view::npos) {
            body = trimGroupText(input.substr(0, colon));
            sizeText = trimGroupText(input.substr(colon + 1));
            if (sizeText.find(':') != std::string_view::npos)
                return makeError(Code::InvalidQuery, "GG group text has more than one ':'");
        } else {
            body = input;
        }
    }

    std::uint32_t groupSize = kDefaultGroupSize;
    if (!sizeText.empty()) {
        std::string_view sizeDigits = sizeText;
        unsigned base = 10;
        if (sizeDigits.size() > 2 && sizeDigits[0] == '0'
                && (sizeDigits[1] == 'x' || sizeDigits[1] == 'X')) {
            base = 16;
            sizeDigits.remove_prefix(2);
        }
        unsigned __int128 parsedSize = 0;
        if (!parseGroupUnsigned(sizeDigits, base, parsedSize)
                || parsedSize < 2 || parsedSize > kMaxPatternBytes) {
            return makeError(Code::InvalidQuery, "GG group size must be an integer in [2, 65536]");
        }
        groupSize = static_cast<std::uint32_t>(parsedSize);
    }

    std::vector<std::string_view> pieces;
    std::size_t begin = 0;
    while (true) {
        const std::size_t next = body.find(';', begin);
        pieces.push_back(trimGroupText(body.substr(begin,
                next == std::string_view::npos ? std::string_view::npos : next - begin)));
        if (next == std::string_view::npos) break;
        begin = next + 1;
    }
    while (!pieces.empty() && pieces.back().empty()) pieces.pop_back();
    if (pieces.size() < 2)
        return makeError(Code::InvalidQuery, "GG group search needs at least two values");
    if (pieces.size() > kMaxPatternTokens)
        return makeError(Code::InvalidQuery, "GG group search supports at most 64 values");

    GroupPattern pattern;
    pattern.groupSize = groupSize;
    pattern.ordered = ordered;
    pattern.tokens.reserve(pieces.size());
    for (std::string_view piece : pieces) {
        if (piece.empty()) return makeError(Code::InvalidQuery, "GG group search has an empty value");
        GroupToken token;
        std::string error;
        if (!parseGroupTextToken(piece, defaultType, token, error))
            return makeError(Code::InvalidQuery, "invalid GG group value: " + error);
        pattern.tokens.push_back(std::move(token));
    }
    if (!validateGroup(pattern)) return makeError(Code::InvalidQuery, "invalid GG group pattern");
    return pattern;
}

inline bool validateBytePattern(const BytePattern& pattern) {
    return !pattern.bytes.empty() && pattern.bytes.size() <= kMaxPatternBytes
        && pattern.mask.size() == pattern.bytes.size();
}

template<class RegionLike>
inline bool isReadable(const RegionLike& region) {
    return region.permissions.size() > 0 && region.permissions[0] == 'r';
}

template<class RegionLike>
inline bool isWritable(const RegionLike& region) {
    return region.permissions.size() > 1 && region.permissions[1] == 'w';
}

template<class RegionLike>
inline bool isExecutable(const RegionLike& region) {
    return region.permissions.size() > 2 && region.permissions[2] == 'x';
}

inline bool regionMatchesMask(const Region& region, RegionMask mask) {
    if ((mask & kRegionModule) && region.kind == RegionKind::ModuleImage) return true;
    if ((mask & kRegionAnonymous)
            && (region.kind == RegionKind::Anonymous
                || (region.kind == RegionKind::Executable
                    && (region.path.empty() || region.path.compare(0, 6, "[anon:") == 0)))) return true;
    if ((mask & kRegionStack) && region.kind == RegionKind::Stack) return true;
    if ((mask & kRegionAshmem) && region.kind == RegionKind::Ashmem) return true;
    if ((mask & kRegionReadable) && isReadable(region)) return true;
    if ((mask & kRegionWritable) && isWritable(region)) return true;
    if ((mask & kRegionExecutable) && isExecutable(region)) return true;
    if ((mask & kRegionOther) && region.kind == RegionKind::Other) return true;
    return false;
}

inline bool endsWith(const std::string& text, const std::string& suffix) {
    return text.size() >= suffix.size()
        && text.compare(text.size() - suffix.size(), suffix.size(), suffix) == 0;
}

inline bool startsWith(const std::string& text, const char* prefix) {
    for (std::size_t i = 0; prefix[i]; ++i)
        if (i >= text.size() || text[i] != prefix[i]) return false;
    return true;
}

inline std::string baseName(const std::string& path) {
    const std::size_t slash = path.find_last_of('/');
    return slash == std::string::npos ? path : path.substr(slash + 1);
}

inline RegionKind classifyRegion(const std::string& permissions,
                                 const std::string& path) {
    if (path == "[stack]" || startsWith(path, "[stack:")) return RegionKind::Stack;
    if (startsWith(path, "/dev/ashmem") || path.find("ashmem") != std::string::npos)
        return RegionKind::Ashmem;
    if (permissions.size() > 2 && permissions[2] == 'x') return RegionKind::Executable;
    if (path.empty() || startsWith(path, "[anon:")) return RegionKind::Anonymous;
    if (permissions.size() > 1 && permissions[1] == 'w') return RegionKind::Writable;
    if (permissions.size() > 0 && permissions[0] == 'r') return RegionKind::Readable;
    return RegionKind::Other;
}

inline bool parseMapsLine(const std::string& line, Region& region,
                          std::uint32_t id) {
    unsigned long long start = 0, end = 0, offset = 0, inode = 0;
    char permissions[16] = {};
    char device[48] = {};
    int pathAt = 0;
    const int fields = std::sscanf(line.c_str(), "%llx-%llx %15s %llx %47s %llu %n",
                                   &start, &end, permissions, &offset, device,
                                   &inode, &pathAt);
    if (fields < 6 || end <= start) return false;
    region = Region();
    region.start = static_cast<std::uintptr_t>(start);
    region.end = static_cast<std::uintptr_t>(end);
    region.fileOffset = static_cast<std::uintptr_t>(offset);
    region.permissions = permissions;
    region.inode = static_cast<std::uint64_t>(inode);
    if (pathAt > 0 && static_cast<std::size_t>(pathAt) < line.size()) {
        std::size_t first = static_cast<std::size_t>(pathAt);
        while (first < line.size() && line[first] == ' ') ++first;
        region.path = line.substr(first);
    }
    region.kind = classifyRegion(region.permissions, region.path);
    region.id = id;
    return true;
}

inline bool parseMaps(std::istream& input, std::vector<Region>& regions,
                      std::string& error) {
    regions.clear();
    std::string line;
    std::uint32_t id = 0;
    while (std::getline(input, line)) {
        Region region;
        if (parseMapsLine(line, region, id)) {
            regions.push_back(std::move(region));
            ++id;
        }
    }
    if (regions.empty()) {
        error = "no readable mappings";
        return false;
    }
    return true;
}

struct ReadResult {
    std::size_t bytes = 0;
    int error = 0;
};

// Search chunk storage must not live in an already-selected heap range: the
// buffer contains a copy of scanned bytes and would otherwise match itself on
// a process-wide search.  On Android allocate it as a fresh mapping after the
// caller selected SearchSpace; a map snapshot taken for that search does not
// contain the new mapping.  Small host tests keep using the vector.
class ScanBuffer {
    std::size_t size_ = 0;
    std::vector<unsigned char> fallback_;
#ifdef __ANDROID__
    unsigned char* mapped_ = nullptr;
    std::size_t mappedBytes_ = 0;
#endif
public:
    explicit ScanBuffer(std::size_t size) : size_(size) {
#ifdef __ANDROID__
        void* p = ::mmap(nullptr, size, PROT_READ | PROT_WRITE,
                         MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
        if (p != MAP_FAILED) {
            mapped_ = static_cast<unsigned char*>(p);
            mappedBytes_ = size;
            return;
        }
#endif
        fallback_.resize(size);
    }
    ScanBuffer(const ScanBuffer&) = delete;
    ScanBuffer& operator=(const ScanBuffer&) = delete;
    ~ScanBuffer() {
#ifdef __ANDROID__
        if (mapped_ != nullptr) ::munmap(mapped_, mappedBytes_);
#endif
    }
    unsigned char* data() {
#ifdef __ANDROID__
        if (mapped_ != nullptr) return mapped_;
#endif
        return fallback_.data();
    }
    std::size_t size() const { return size_; }
};

class Backend {
public:
    virtual ~Backend() = default;
    virtual bool ready(std::string& error) { error.clear(); return true; }
    virtual bool snapshot(std::vector<Region>& regions, std::string& error) = 0;
    virtual ReadResult read(std::uintptr_t address, void* output,
                            std::size_t length) = 0;
    virtual std::uint64_t nowMicros() {
        const auto ticks = std::chrono::steady_clock::now().time_since_epoch();
        return static_cast<std::uint64_t>(
            std::chrono::duration_cast<std::chrono::microseconds>(ticks).count());
    }
};

#ifdef __ANDROID__
inline Backend& defaultBackend();
#endif

} // namespace detail

class SearchSpace {
    std::vector<Region> all_;
    std::vector<Region> selected_;
    static void index_(std::vector<Region>& regions) {
        std::sort(regions.begin(), regions.end(), [](const Region& a, const Region& b) {
            if (a.start != b.start) return a.start < b.start;
            if (a.end != b.end) return a.end < b.end;
            return a.path < b.path;
        });
        for (std::size_t i = 0; i < regions.size(); ++i) regions[i].id = static_cast<std::uint32_t>(i);
    }
    static bool sameInterval(const Region& a, const Region& b) {
        return a.start == b.start && a.end == b.end && a.path == b.path
            && a.inode == b.inode && a.permissions == b.permissions;
    }
    static std::vector<Region> subtract_(const std::vector<Region>& input,
                                         std::uintptr_t begin, std::uintptr_t end) {
        if (end <= begin) return input;
        std::vector<Region> result;
        for (const Region& region : input) {
            if (region.end <= begin || region.start >= end) {
                result.push_back(region);
                continue;
            }
            if (region.start < begin) {
                Region left = region;
                left.end = begin;
                result.push_back(std::move(left));
            }
            if (region.end > end) {
                Region right = region;
                right.start = end;
                right.fileOffset += end - region.start;
                result.push_back(std::move(right));
            }
        }
        index_(result);
        return result;
    }
    SearchSpace() = default;
public:
    static SearchSpace fromRegions(std::vector<Region> regions) {
        SearchSpace space;
        space.all_ = regions;
        space.selected_ = std::move(regions);
        index_(space.all_);
        index_(space.selected_);
        return space;
    }

    static SearchSpace module(const script::Library& library) {
        SearchSpace space;
        const auto& module = library.module();
        for (const auto& source : module.regions) {
            if (source.end <= source.start || !detail::isReadable(source)) continue;
            Region region;
            region.start = source.start;
            region.end = source.end;
            region.fileOffset = source.fileOffset;
            region.permissions = source.permissions;
            region.path = source.path.empty() ? module.path : source.path;
            region.inode = source.inode;
            region.kind = RegionKind::ModuleImage;
            space.all_.push_back(region);
            if (detail::isWritable(source)) space.selected_.push_back(region);
        }
        index_(space.all_);
        index_(space.selected_);
        return space;
    }

#ifdef __ANDROID__
    static ResultValue<SearchSpace> moduleNamed(const std::string& name) {
        if (name.empty()) return makeError(Code::InvalidScope, "empty module name");
        std::vector<Region> maps;
        std::string error;
        if (!detail::defaultBackend().snapshot(maps, error))
            return makeError(Code::SearchIoFailed, error);
        std::vector<Region> found;
        std::string onlyPath;
        for (const auto& region : maps) {
            if (region.path.empty()) continue;
            const bool exact = name.find('/') != std::string::npos;
            if ((exact && region.path != name)
                    || (!exact && detail::baseName(region.path) != name)) continue;
            if (!onlyPath.empty() && onlyPath != region.path)
                return makeError(Code::AmbiguousModule, "module name is ambiguous: " + name);
            onlyPath = region.path;
            found.push_back(region);
        }
        if (found.empty()) return makeError(Code::NotFound, "module is not loaded: " + name);
        SearchSpace space;
        for (auto region : found) {
            if (!detail::isReadable(region)) continue;
            region.kind = RegionKind::ModuleImage;
            space.all_.push_back(region);
            if (detail::isWritable(region)) space.selected_.push_back(region);
        }
        index_(space.all_);
        index_(space.selected_);
        return space;
    }

    static ResultValue<SearchSpace> process(RegionMask mask) {
        std::vector<Region> maps;
        std::string error;
        if (!detail::defaultBackend().snapshot(maps, error))
            return makeError(Code::SearchIoFailed, error);
        SearchSpace space;
        for (const auto& region : maps) {
            if (!detail::isReadable(region) || !detail::regionMatchesMask(region, mask)) continue;
            space.all_.push_back(region);
            space.selected_.push_back(region);
        }
        if (space.selected_.empty()) return makeError(Code::InvalidScope, "search space is empty");
        index_(space.all_);
        index_(space.selected_);
        return space;
    }

    static ResultValue<SearchSpace> addresses(const std::vector<AddressRange>& ranges) {
        if (ranges.empty()) return makeError(Code::InvalidScope, "no address ranges");
        std::vector<Region> maps;
        std::string error;
        if (!detail::defaultBackend().snapshot(maps, error))
            return makeError(Code::SearchIoFailed, error);
        std::vector<Region> pieces;
        for (const auto& request : ranges) {
            if (request.end <= request.begin)
                return makeError(Code::InvalidScope, "invalid address range");
            std::uintptr_t cursor = request.begin;
            while (cursor < request.end) {
                const Region* found = nullptr;
                for (const auto& region : maps) {
                    if (region.start <= cursor && cursor < region.end) { found = &region; break; }
                }
                if (!found || !detail::isReadable(*found))
                    return makeError(Code::InvalidScope, "requested range is not readable");
                const std::uintptr_t finish = std::min(request.end, found->end);
                Region piece = *found;
                piece.start = cursor;
                piece.end = finish;
                piece.fileOffset = found->fileOffset + (cursor - found->start);
                piece.kind = RegionKind::Other;
                pieces.push_back(std::move(piece));
                cursor = finish;
            }
        }
        std::sort(pieces.begin(), pieces.end(), [](const Region& a, const Region& b) {
            return a.start == b.start ? a.end < b.end : a.start < b.start;
        });
        std::vector<Region> unique;
        for (auto piece : pieces) {
            if (!unique.empty() && piece.start < unique.back().end) {
                const std::uintptr_t overlap = unique.back().end - piece.start;
                piece.start = unique.back().end;
                piece.fileOffset += overlap;
            }
            if (piece.end > piece.start) unique.push_back(std::move(piece));
        }
        return fromRegions(std::move(unique));
    }
#endif

    SearchSpace& includeReadOnly() {
        selected_ = all_;
        index_(selected_);
        return *this;
    }

    SearchSpace& exclude(RegionMask mask) {
        auto strip = [mask](std::vector<Region>& input) {
            input.erase(std::remove_if(input.begin(), input.end(), [mask](const Region& region) {
                return detail::regionMatchesMask(region, mask);
            }), input.end());
        };
        strip(all_);
        strip(selected_);
        index_(all_);
        index_(selected_);
        return *this;
    }

    SearchSpace& excludeRange(std::uintptr_t begin, std::uintptr_t end) {
        if (end <= begin) return *this;
        all_ = subtract_(all_, begin, end);
        selected_ = subtract_(selected_, begin, end);
        return *this;
    }

    const std::vector<Region>& regions() const { return selected_; }
    std::uint64_t bytes() const {
        std::uint64_t total = 0;
        for (const auto& region : selected_) total += region.end - region.start;
        return total;
    }
    bool empty() const { return selected_.empty(); }
};

namespace detail {

#ifdef __ANDROID__
class AndroidBackend final : public Backend {
    int fd_ = -1;
public:
    AndroidBackend() : fd_(::open("/proc/self/mem", O_RDONLY | O_CLOEXEC)) {}
    ~AndroidBackend() override { if (fd_ >= 0) ::close(fd_); }
    bool ready(std::string& error) override {
        if (fd_ < 0) {
            error = strerror(errno);
            return false;
        }
        return true;
    }
    bool snapshot(std::vector<Region>& regions, std::string& error) override {
        std::ifstream input("/proc/self/maps");
        if (!input) {
            error = std::string("cannot open /proc/self/maps: ") + strerror(errno);
            return false;
        }
        return parseMaps(input, regions, error);
    }
    ReadResult read(std::uintptr_t address, void* output, std::size_t length) override {
        if (fd_ < 0) return {0, EBADF};
        if (length == 0) return {0, 0};
        ssize_t n = -1;
        do {
            n = ::pread(fd_, output, length, static_cast<off_t>(address));
        } while (n < 0 && errno == EINTR);
        if (n < 0) return {0, errno};
        ReadResult result;
        result.bytes = static_cast<std::size_t>(n);
        result.error = result.bytes == length ? 0 : EIO;
        return result;
    }
};

inline AndroidBackend& androidBackend() {
    static AndroidBackend backend;
    return backend;
}
inline Backend& defaultBackend() { return androidBackend(); }
#endif

inline bool sameMappingAt(const Region& recorded, const Region& fresh,
                          std::uintptr_t address) {
    if (address < recorded.start || address >= recorded.end) return false;
    if (address < fresh.start || address >= fresh.end || !isReadable(fresh)) return false;
    const std::uintptr_t offsetAtAddress = recorded.fileOffset + (address - recorded.start);
    return recorded.path == fresh.path && recorded.inode == fresh.inode
        && recorded.permissions == fresh.permissions
        && offsetAtAddress == fresh.fileOffset + (address - fresh.start);
}

inline bool spaceStillReadable(const SearchSpace& space,
                               const std::vector<Region>& maps) {
    for (const Region& region : space.regions()) {
        if (!isReadable(region) || region.end <= region.start) return false;
        std::uintptr_t cursor = region.start;
        while (cursor < region.end) {
            const Region* found = nullptr;
            for (const Region& fresh : maps) {
                if (cursor >= fresh.start && cursor < fresh.end) { found = &fresh; break; }
            }
            if (!found || !sameMappingAt(region, *found, cursor)) return false;
            cursor = std::min(region.end, found->end);
        }
    }
    return true;
}

inline Limits normalizeLimits(const Limits& input, Error& error) {
    Limits output = input;
    if (output.maxHits == 0) error = makeError(Code::InvalidQuery, "maxHits is zero");
    else if (output.maxHits > kHardMaxHits) error = makeError(Code::InvalidQuery, "maxHits exceeds hard limit");
    if (!error.message.empty()) return output;
    if (output.maxBytes == 0) output.maxBytes = kDefaultMaxBytes;
    else if (output.maxBytes > kHardMaxBytes) error = makeError(Code::InvalidQuery, "maxBytes exceeds hard limit");
    if (!error.message.empty()) return output;
    const auto defaultDeadline = std::chrono::milliseconds(
        static_cast<std::chrono::milliseconds::rep>(kDefaultDeadlineMs));
    if (output.deadline.count() == 0) output.deadline = defaultDeadline;
    if (output.deadline.count() < 0
            || static_cast<std::uint64_t>(output.deadline.count()) > kHardMaxDeadlineMs)
        error = makeError(Code::InvalidQuery, "deadline is outside the allowed range");
    return output;
}

inline bool validAlignment(Alignment alignment) {
    return static_cast<unsigned>(alignment) <= static_cast<unsigned>(Alignment::Stride);
}

} // namespace detail

/**
 * Parse GG-style group search text into a typed GroupPattern.
 *
 * Examples: "80;120:8", "80;120::8", "1121D;555W:17",
 * "10~25;20~30::12", "7;0~~0;2::12", "44332211r;88776655r:8".
 * `defaultType` is the GG search-dialog type used by values without a
 * B/W/D/Q/F/E suffix (and by the A/Auto suffix).
 *
 * The returned pattern is consumed by Session::beginGroup().  The parser
 * itself performs no memory access.
 */
inline ResultValue<GroupPattern> parseGroup(std::string_view text,
                                            ValueType defaultType = ValueType::U32) {
    return detail::parseGroupText(text, defaultType);
}

namespace detail { struct SessionFactory; }

class Session {
    detail::Backend* backend_ = nullptr;
    ValueType type_ = ValueType::U32;
    std::uint64_t startedAt_ = 0;
    std::vector<Hit> hits_;
    std::vector<Region> regions_;
    Limits limits_{};
    SearchSummary summary_{};
    bool closed_ = true;
    bool partialOrigin_ = false;
    bool group_ = false;

    Session(detail::Backend& backend, ValueType type, std::uint64_t startedAt);
    static ResultValue<Session> start(detail::Backend& backend, SearchSpace space,
                                      const SearchSpec* spec, ValueType type,
                                      Alignment alignment, std::uint32_t stride,
                                      const Limits& limits, bool unknown,
                                      const CancellationToken& cancellation);
    static ResultValue<Session> startPattern(detail::Backend& backend, SearchSpace space,
                                             const Pattern& pattern, Alignment alignment,
                                             std::uint32_t stride,
                                             const Limits& limits,
                                             const CancellationToken& cancellation);
    static ResultValue<Session> startBytes(detail::Backend& backend, SearchSpace space,
                                           const BytePattern& pattern, Alignment alignment,
                                           std::uint32_t stride,
                                           const Limits& limits,
                                           const CancellationToken& cancellation);
    static ResultValue<Session> startGroup(detail::Backend& backend, SearchSpace space,
                                           const GroupPattern& group, Alignment alignment,
                                           std::uint32_t stride, const Limits& limits,
                                           const CancellationToken& cancellation);
    template<class Matcher>
    static ResultValue<Session> scanWindows(detail::Backend& backend, SearchSpace space,
                                            ValueType hitType, Alignment alignment,
                                            std::uint32_t stride, const Limits& limits,
                                            const CancellationToken& cancellation,
                                            std::size_t windowBytes,
                                            std::size_t naturalWidth, Matcher matcher);
    friend struct detail::SessionFactory;
public:
    Session(const Session&) = delete;
    Session& operator=(const Session&) = delete;
    Session(Session&&) noexcept = default;
    Session& operator=(Session&&) noexcept = default;
    ~Session() noexcept { detail::wipeHitVector(hits_); }

    static ResultValue<Session> begin(SearchSpace space, const SearchSpec& spec,
                                      const CancellationToken& cancellation = CancellationToken());
    static ResultValue<Session> beginUnknown(SearchSpace space, ValueType type,
                                             Alignment alignment, const Limits& limits,
                                             const CancellationToken& cancellation = CancellationToken());
    static ResultValue<Session> beginPattern(SearchSpace space, const Pattern& pattern,
                                             Alignment alignment = Alignment::Natural,
                                             const Limits& limits = Limits{},
                                             const CancellationToken& cancellation = CancellationToken());
    static ResultValue<Session> beginPattern(SearchSpace space, const Pattern& pattern,
                                             Alignment alignment, std::uint32_t stride,
                                             const Limits& limits = Limits{},
                                             const CancellationToken& cancellation = CancellationToken());
    static ResultValue<Session> beginBytes(SearchSpace space, const BytePattern& pattern,
                                           Alignment alignment = Alignment::Byte,
                                           const Limits& limits = Limits{},
                                           const CancellationToken& cancellation = CancellationToken());
    static ResultValue<Session> beginBytes(SearchSpace space, const BytePattern& pattern,
                                           Alignment alignment, std::uint32_t stride,
                                           const Limits& limits = Limits{},
                                           const CancellationToken& cancellation = CancellationToken());
    /**
     * GG-style group search.  Each Hit is an address whose value participates
     * in a matching group window; Hit.type/Hit.value describe the value at
     * that address.  Alignment applies to every matched value address:
     * Natural uses that value's own type width, Byte accepts every byte and
     * Stride accepts addresses divisible by `stride`.
     */
    static ResultValue<Session> beginGroup(SearchSpace space, const GroupPattern& group,
                                           Alignment alignment = Alignment::Natural,
                                           const Limits& limits = Limits{},
                                           const CancellationToken& cancellation = CancellationToken());
    static ResultValue<Session> beginGroup(SearchSpace space, const GroupPattern& group,
                                           Alignment alignment, std::uint32_t stride,
                                           const Limits& limits = Limits{},
                                           const CancellationToken& cancellation = CancellationToken());

    ResultValue<SearchSummary> refine(const Condition& condition,
                                      RefinePolicy policy = RefinePolicy::CompleteOnly,
                                      const CancellationToken& cancellation = CancellationToken());
    ResultValue<SearchSummary> refine(const ChangeCondition& condition,
                                      RefinePolicy policy = RefinePolicy::CompleteOnly,
                                      const CancellationToken& cancellation = CancellationToken());
    ResultValue<Page> page(std::size_t offset, std::size_t count) const;
    ResultValue<Page> view(const ViewFilter& filter, std::size_t offset,
                           std::size_t count) const;
    ResultValue<Snapshot> snapshot() const;
    SearchSummary summary() const { return summary_; }
    void clear() noexcept;
};

namespace detail {

inline ResultValue<Session> beginWithBackend(SearchSpace space, const SearchSpec& spec,
                                             Backend& backend,
                                             const CancellationToken& cancellation = CancellationToken());
inline ResultValue<Session> beginUnknownWithBackend(SearchSpace space, ValueType type,
                                                    Alignment alignment, const Limits& limits,
                                                    Backend& backend,
                                                    const CancellationToken& cancellation = CancellationToken());

} // namespace detail

inline Session::Session(detail::Backend& backend, ValueType type, std::uint64_t startedAt)
    : backend_(&backend), type_(type), startedAt_(startedAt) {}

inline ResultValue<Session> Session::start(detail::Backend& backend, SearchSpace space,
                                          const SearchSpec* spec, ValueType type,
                                          Alignment alignment, std::uint32_t stride,
                                          const Limits& limits, bool unknown,
                                          const CancellationToken& cancellation) {
    using namespace detail;
    std::string readinessError;
    if (!backend.ready(readinessError))
        return makeError(Code::ReaderUnavailable,
                    readinessError.empty() ? "safe block reader is unavailable" : readinessError);
    if (!validType(type)) return makeError(Code::InvalidQuery, "invalid value type");
    if (!validAlignment(alignment)) return makeError(Code::InvalidQuery, "unknown alignment");
    if (alignment == Alignment::Stride && stride == 0)
        return makeError(Code::InvalidQuery, "stride is zero");
    if (unknown && alignment == Alignment::Stride)
        return makeError(Code::InvalidQuery, "unknown-value search does not accept Stride alignment");
    if (spec && !unknown) {
        if (!validateKnown(type, spec->condition))
            return makeError(Code::InvalidQuery, "condition is incompatible with the value type or bounds");
    }
    const auto selected = space.regions();
    if (selected.empty()) return makeError(Code::InvalidScope, "search space is empty");
    for (const Region& region : selected) {
        if (!isReadable(region) || region.end <= region.start)
            return makeError(Code::InvalidScope, "search space contains an unreadable region");
    }
    Error limitError;
    const Limits effective = normalizeLimits(limits, limitError);
    if (!limitError.message.empty()) return limitError;
    std::vector<Region> maps;
    std::string mapError;
    if (!backend.snapshot(maps, mapError))
        return makeError(Code::SearchIoFailed, mapError.empty() ? "cannot read memory maps" : mapError);
    if (!spaceStillReadable(space, maps))
        return makeError(Code::InvalidScope, "selected region is no longer readable or its identity changed");

    const std::uint64_t started = backend.nowMicros();
    std::uint64_t deadline = started;
    const std::uint64_t budgetMicros = static_cast<std::uint64_t>(effective.deadline.count()) * 1000ull;
    if (budgetMicros > std::numeric_limits<std::uint64_t>::max() - deadline)
        deadline = std::numeric_limits<std::uint64_t>::max();
    else deadline += budgetMicros;

    Session result(backend, type, started);
    result.regions_ = selected;
    result.limits_ = effective;
    result.closed_ = false;
    result.summary_.regionsSelected = selected.size();
    result.summary_.generation = 1;

    const std::size_t width = typeSize(type);
    ScanBuffer buffer(kScanChunkBytes + width + 1);
    bool stopAll = false;
    bool hitLimit = false;
    bool cancelled = false;
    bool timedOut = false;
    bool byteLimit = false;
    std::size_t readErrors = 0;
    std::size_t scannedRegions = 0;
    std::uint64_t bytesRead = 0;

    for (const Region& region : selected) {
        if (stopAll) break;
        if (cancellation.cancelled()) { cancelled = true; stopAll = true; break; }
        if (backend.nowMicros() >= deadline) { timedOut = true; stopAll = true; break; }
        std::uintptr_t cursor = region.start;
        bool regionComplete = true;
        while (cursor < region.end) {
            if (cancellation.cancelled()) { cancelled = true; stopAll = true; regionComplete = false; break; }
            if (backend.nowMicros() >= deadline) { timedOut = true; stopAll = true; regionComplete = false; break; }
            const std::size_t remaining = static_cast<std::size_t>(region.end - cursor);
            const std::size_t coreLength = std::min(kScanChunkBytes, remaining);
            const std::size_t overlap = width - 1;
            const std::size_t wanted = std::min(remaining, coreLength + overlap);
            const std::uint64_t remainingBudget = effective.maxBytes > bytesRead
                    ? effective.maxBytes - bytesRead : 0;
            if (remainingBudget == 0) { byteLimit = true; stopAll = true; regionComplete = false; break; }
            const std::size_t request = static_cast<std::size_t>(
                std::min<std::uint64_t>(wanted, remainingBudget));
            detail::ReadResult read = backend.read(cursor, buffer.data(), request);
            const std::size_t got = std::min(read.bytes, request);
            bytesRead += got;
            const std::size_t scanLimit = std::min(coreLength, got);
            std::size_t first = 0;
            if (alignment == Alignment::Natural) {
                const std::size_t rem = static_cast<std::size_t>(cursor % width);
                first = rem == 0 ? 0 : width - rem;
            } else if (alignment == Alignment::Stride) {
                const std::size_t rem = static_cast<std::size_t>(cursor % stride);
                first = rem == 0 ? 0 : stride - rem;
            }
            const std::size_t step = alignment == Alignment::Natural ? width
                                    : alignment == Alignment::Stride ? stride : 1;
            for (std::size_t offset = first; offset < scanLimit && offset + width <= got; offset += step) {
                const unsigned char* window = buffer.data() + offset;
                const Value decoded = decodeValue(type, window);
                if (unknown || evaluateKnown(type, decoded, spec->condition)) {
                    if (result.hits_.size() >= effective.maxHits) {
                        hitLimit = true;
                        stopAll = true;
                        regionComplete = false;
                        break;
                    }
                    Hit hit;
                    hit.address = cursor + offset;
                    hit.type = type;
                    // No plaintext search value in the heap-resident result
                    // while the process-wide scan is still in progress.
                    hit.value = placeholderHitValue();
                    hit.regionId = region.id;
                    hit.serial = scanValueBits(type, decoded) ^ kScanValueMask;
                    result.hits_.push_back(std::move(hit));
                }
            }
            if (stopAll) break;
            const bool shortRead = got < request || read.error != 0;
            if (shortRead) {
                ++readErrors;
                regionComplete = false;
                break;
            }
            cursor += coreLength;
            if (request < wanted) { byteLimit = true; stopAll = true; regionComplete = false; break; }
        }
        if (regionComplete) ++scannedRegions;
    }

    restoreScanValues(result.hits_);
    result.summary_.regionsScanned = scannedRegions;
    result.summary_.regionsSkipped = selected.size() - std::min(selected.size(), scannedRegions);
    result.summary_.bytesRead = bytesRead;
    result.summary_.readErrors = readErrors;
    result.summary_.currentCount = result.hits_.size();
    result.summary_.elapsedMicros = backend.nowMicros() - started;
    if (hitLimit) result.summary_.moreMatches = MoreMatches::Yes;
    if (hitLimit || byteLimit || timedOut || cancelled || readErrors > 0 || scannedRegions != selected.size()) {
        result.summary_.completeness = Completeness::Partial;
        result.partialOrigin_ = true;
        if (hitLimit) result.summary_.stopReason = StopReason::HitLimit;
        else if (cancelled) result.summary_.stopReason = StopReason::Cancelled;
        else if (timedOut) result.summary_.stopReason = StopReason::Deadline;
        else if (byteLimit) result.summary_.stopReason = StopReason::ByteLimit;
        else result.summary_.stopReason = StopReason::ReadError;
        if (!hitLimit) result.summary_.moreMatches = MoreMatches::Unknown;
    }
    return result;
}

template<class Matcher>
inline ResultValue<Session> Session::scanWindows(
        detail::Backend& backend, SearchSpace space, ValueType hitType,
        Alignment alignment, std::uint32_t stride, const Limits& limits,
        const CancellationToken& cancellation, std::size_t windowBytes,
        std::size_t naturalWidth, Matcher matcher) {
    using namespace detail;
    std::string readinessError;
    if (!backend.ready(readinessError))
        return makeError(Code::ReaderUnavailable,
                        readinessError.empty() ? "safe block reader is unavailable" : readinessError);
    if (!validType(hitType) || windowBytes == 0 || naturalWidth == 0)
        return makeError(Code::InvalidQuery, "invalid search window");
    if (!validAlignment(alignment)) return makeError(Code::InvalidQuery, "unknown alignment");
    if (alignment == Alignment::Stride && stride == 0)
        return makeError(Code::InvalidQuery, "stride is zero");
    const auto selected = space.regions();
    if (selected.empty()) return makeError(Code::InvalidScope, "search space is empty");
    for (const Region& region : selected) {
        if (!isReadable(region) || region.end <= region.start)
            return makeError(Code::InvalidScope, "search space contains an unreadable region");
    }
    Error limitError;
    const Limits effective = normalizeLimits(limits, limitError);
    if (!limitError.message.empty()) return limitError;
    std::vector<Region> maps;
    std::string mapError;
    if (!backend.snapshot(maps, mapError))
        return makeError(Code::SearchIoFailed, mapError.empty() ? "cannot read memory maps" : mapError);
    if (!spaceStillReadable(space, maps))
        return makeError(Code::InvalidScope, "selected region is no longer readable or its identity changed");

    const std::uint64_t started = backend.nowMicros();
    std::uint64_t deadline = started;
    const std::uint64_t budgetMicros = static_cast<std::uint64_t>(effective.deadline.count()) * 1000ull;
    deadline = budgetMicros > std::numeric_limits<std::uint64_t>::max() - deadline
            ? std::numeric_limits<std::uint64_t>::max() : deadline + budgetMicros;
    Session result(backend, hitType, started);
    result.regions_ = selected;
    result.limits_ = effective;
    result.closed_ = false;
    result.summary_.regionsSelected = selected.size();
    result.summary_.generation = 1;

    ScanBuffer buffer(kScanChunkBytes + windowBytes + 1);
    bool stopAll = false, hitLimit = false, cancelledFlag = false, timedOut = false, byteLimit = false;
    std::size_t readErrors = 0, scannedRegions = 0;
    std::uint64_t bytesRead = 0;
    for (const Region& region : selected) {
        if (stopAll) break;
        if (cancellation.cancelled()) { cancelledFlag = true; break; }
        if (backend.nowMicros() >= deadline) { timedOut = true; break; }
        const std::size_t regionBytes = static_cast<std::size_t>(region.end - region.start);
        if (regionBytes < windowBytes) { ++scannedRegions; continue; }
        const std::uintptr_t candidateEnd = region.end - windowBytes + 1;
        std::uintptr_t cursor = region.start;
        bool regionComplete = true;
        while (cursor < candidateEnd) {
            if (cancellation.cancelled()) { cancelledFlag = true; stopAll = true; regionComplete = false; break; }
            if (backend.nowMicros() >= deadline) { timedOut = true; stopAll = true; regionComplete = false; break; }
            const std::size_t remainingStarts = static_cast<std::size_t>(candidateEnd - cursor);
            const std::size_t remainingBytes = static_cast<std::size_t>(region.end - cursor);
            const std::size_t coreLength = std::min(kScanChunkBytes, remainingStarts);
            const std::size_t wanted = std::min(remainingBytes, coreLength + windowBytes - 1);
            const std::uint64_t remainingBudget = effective.maxBytes > bytesRead
                    ? effective.maxBytes - bytesRead : 0;
            if (remainingBudget == 0) { byteLimit = true; stopAll = true; regionComplete = false; break; }
            const std::size_t request = static_cast<std::size_t>(
                std::min<std::uint64_t>(wanted, remainingBudget));
            detail::ReadResult read = backend.read(cursor, buffer.data(), request);
            const std::size_t got = std::min(read.bytes, request);
            bytesRead += got;
            const std::size_t scanLimit = std::min(coreLength, got);
            const std::size_t alignmentWidth = alignment == Alignment::Natural
                    ? naturalWidth : alignment == Alignment::Stride ? stride : 1;
            const std::size_t step = alignment == Alignment::Natural ? naturalWidth
                                    : alignment == Alignment::Stride ? stride : 1;
            const std::size_t rem = static_cast<std::size_t>(cursor % alignmentWidth);
            const std::size_t first = rem == 0 ? 0 : alignmentWidth - rem;
            for (std::size_t offset = first; offset < scanLimit && offset + windowBytes <= got; offset += step) {
                Value primary{};
                if (matcher(buffer.data() + offset, primary)) {
                    if (result.hits_.size() >= effective.maxHits) {
                        hitLimit = true;
                        stopAll = true;
                        regionComplete = false;
                        break;
                    }
                    Hit hit;
                    hit.address = cursor + offset;
                    hit.type = hitType;
                    hit.value = primary;
                    hit.regionId = region.id;
                    hit.serial = result.hits_.size();
                    result.hits_.push_back(std::move(hit));
                }
            }
            if (stopAll) break;
            if (got < request || read.error != 0) {
                ++readErrors;
                regionComplete = false;
                break;
            }
            cursor += coreLength;
            if (request < wanted) { byteLimit = true; stopAll = true; regionComplete = false; break; }
        }
        if (regionComplete) ++scannedRegions;
    }
    result.summary_.regionsScanned = scannedRegions;
    result.summary_.regionsSkipped = selected.size() - std::min(selected.size(), scannedRegions);
    result.summary_.bytesRead = bytesRead;
    result.summary_.readErrors = readErrors;
    result.summary_.currentCount = result.hits_.size();
    result.summary_.elapsedMicros = backend.nowMicros() - started;
    if (hitLimit) result.summary_.moreMatches = MoreMatches::Yes;
    if (hitLimit || byteLimit || timedOut || cancelledFlag || readErrors > 0 || scannedRegions != selected.size()) {
        result.summary_.completeness = Completeness::Partial;
        result.partialOrigin_ = true;
        if (hitLimit) result.summary_.stopReason = StopReason::HitLimit;
        else if (cancelledFlag) result.summary_.stopReason = StopReason::Cancelled;
        else if (timedOut) result.summary_.stopReason = StopReason::Deadline;
        else if (byteLimit) result.summary_.stopReason = StopReason::ByteLimit;
        else result.summary_.stopReason = StopReason::ReadError;
        if (!hitLimit) result.summary_.moreMatches = MoreMatches::Unknown;
    }
    return result;
}

inline ResultValue<Session> Session::startPattern(
        detail::Backend& backend, SearchSpace space, const Pattern& pattern,
        Alignment alignment, std::uint32_t stride, const Limits& limits,
        const CancellationToken& cancellation) {
    if (!detail::validatePattern(pattern))
        return makeError(Code::InvalidQuery, "invalid pattern");
    const ValueType hitType = pattern.tokens.front().type;
    return scanWindows(backend, std::move(space), hitType, alignment, stride, limits,
                       cancellation, pattern.spanBytes, detail::typeSize(hitType),
                       [&pattern](const unsigned char* window, Value& primary) {
        for (std::size_t index = 0; index < pattern.tokens.size(); ++index) {
            const auto& token = pattern.tokens[index];
            const Value decoded = detail::decodeValue(token.type, window + token.byteOffset);
            const Condition condition{token.compare, token.first, token.second};
            if (!detail::evaluateKnown(token.type, decoded, condition)) return false;
            if (index == 0) primary = decoded;
        }
        return true;
    });
}

inline ResultValue<Session> Session::startBytes(
        detail::Backend& backend, SearchSpace space, const BytePattern& pattern,
        Alignment alignment, std::uint32_t stride, const Limits& limits,
        const CancellationToken& cancellation) {
    if (!detail::validateBytePattern(pattern))
        return makeError(Code::InvalidQuery, "invalid byte pattern or mask");
    return scanWindows(backend, std::move(space), ValueType::U8, alignment, stride, limits,
                       cancellation, pattern.bytes.size(), 1,
                       [&pattern](const unsigned char* window, Value& primary) {
        for (std::size_t index = 0; index < pattern.bytes.size(); ++index) {
            if (((window[index] ^ pattern.bytes[index]) & pattern.mask[index]) != 0) return false;
        }
        primary = Value(std::uint8_t(window[0]));
        return true;
    });
}

inline ResultValue<Session> Session::startGroup(
        detail::Backend& backend, SearchSpace space, const GroupPattern& group,
        Alignment alignment, std::uint32_t stride, const Limits& limits,
        const CancellationToken& cancellation) {
    using namespace detail;
    std::string readinessError;
    if (!backend.ready(readinessError))
        return makeError(Code::ReaderUnavailable,
                    readinessError.empty() ? "safe block reader is unavailable" : readinessError);
    if (!validateGroup(group))
        return makeError(Code::InvalidQuery, "invalid GG group pattern");
    if (!validAlignment(alignment))
        return makeError(Code::InvalidQuery, "unknown alignment");
    if (alignment == Alignment::Stride && stride == 0)
        return makeError(Code::InvalidQuery, "stride is zero");
    const auto selected = space.regions();
    if (selected.empty()) return makeError(Code::InvalidScope, "search space is empty");
    for (const Region& region : selected) {
        if (!isReadable(region) || region.end <= region.start)
            return makeError(Code::InvalidScope, "search space contains an unreadable region");
    }
    Error limitError;
    const Limits effective = normalizeLimits(limits, limitError);
    if (!limitError.message.empty()) return limitError;
    std::vector<Region> maps;
    std::string mapError;
    if (!backend.snapshot(maps, mapError))
        return makeError(Code::SearchIoFailed, mapError.empty() ? "cannot read memory maps" : mapError);
    if (!spaceStillReadable(space, maps))
        return makeError(Code::InvalidScope,
                "selected region is no longer readable or its identity changed");

    const std::uint64_t started = backend.nowMicros();
    const std::uint64_t budgetMicros =
            static_cast<std::uint64_t>(effective.deadline.count()) * 1000ull;
    const std::uint64_t deadline = budgetMicros > std::numeric_limits<std::uint64_t>::max() - started
            ? std::numeric_limits<std::uint64_t>::max() : started + budgetMicros;
    Session result(backend, group.tokens.front().type, started);
    result.regions_ = selected;
    result.limits_ = effective;
    result.closed_ = false;
    result.group_ = true;
    result.summary_.regionsSelected = selected.size();
    result.summary_.generation = 1;

    const std::size_t tokenCount = group.tokens.size();
    const std::size_t windowSize = group.groupSize;
    const std::uintptr_t tokenBegin =
            reinterpret_cast<std::uintptr_t>(group.tokens.data());
    const std::uintptr_t tokenEnd =
            tokenBegin + group.tokens.size() * sizeof(GroupToken);
    ScanBuffer buffer(kScanChunkBytes + windowSize + 1);
    std::unordered_set<std::uintptr_t> seen;
    bool stopAll = false;
    bool hitLimit = false;
    bool cancelledFlag = false;
    bool timedOut = false;
    bool byteLimit = false;
    std::size_t readErrors = 0;
    std::size_t scannedRegions = 0;
    std::uint64_t bytesRead = 0;

    for (const Region& region : selected) {
        if (stopAll) break;
        if (cancellation.cancelled()) { cancelledFlag = true; break; }
        if (backend.nowMicros() >= deadline) { timedOut = true; break; }
        std::uintptr_t cursor = region.start;
        bool regionComplete = true;
        while (cursor < region.end) {
            if (cancellation.cancelled()) {
                cancelledFlag = true; stopAll = true; regionComplete = false; break;
            }
            if (backend.nowMicros() >= deadline) {
                timedOut = true; stopAll = true; regionComplete = false; break;
            }
            const std::size_t remaining = static_cast<std::size_t>(region.end - cursor);
            const std::size_t coreLength = std::min<std::size_t>(kScanChunkBytes, remaining);
            const std::size_t wanted = std::min<std::size_t>(
                    remaining, coreLength + windowSize - 1);
            const std::uint64_t remainingBudget = effective.maxBytes > bytesRead
                    ? effective.maxBytes - bytesRead : 0;
            if (remainingBudget == 0) {
                byteLimit = true; stopAll = true; regionComplete = false; break;
            }
            const std::size_t request = static_cast<std::size_t>(
                    std::min<std::uint64_t>(wanted, remainingBudget));
            const ReadResult read = backend.read(cursor, buffer.data(), request);
            const std::size_t got = std::min(read.bytes, request);
            bytesRead += got;

            // For every token, collect the aligned start offsets whose value
            // satisfies that token.  Gaps between token offsets are free and
            // the same address may qualify for more than one token.
            std::vector<std::vector<std::size_t>> occurrences(tokenCount);
            for (std::size_t index = 0; index < tokenCount; ++index) {
                const GroupToken& token = group.tokens[index];
                const std::size_t width = typeSize(token.type);
                if (got < width) continue;
                const std::size_t step = alignment == Alignment::Natural ? width
                        : alignment == Alignment::Stride ? static_cast<std::size_t>(stride) : 1u;
                const std::uintptr_t remainder = cursor % step;
                const std::size_t first = remainder == 0 ? 0
                        : static_cast<std::size_t>(step - remainder);
                if (first >= got) continue;
                for (std::size_t offset = first; offset + width <= got; offset += step) {
                    if (token.any) {
                        occurrences[index].push_back(offset);
                        continue;
                    }
                    const Value decoded = decodeValue(token.type, buffer.data() + offset);
                    if (evaluateKnown(token.type, decoded,
                            Condition{token.compare, token.first, token.second}))
                        occurrences[index].push_back(offset);
                }
            }

            // Any aligned occurrence can be the first address of a matching
            // window [anchor, anchor + groupSize).  Window starts that are not
            // occurrences cannot contain a complete group that an earlier
            // occurrence-anchored window would not also contain.
            const std::size_t anchorLimit = std::min<std::size_t>(coreLength, got);
            std::vector<unsigned char> anchorMask(anchorLimit, 0);
            for (const auto& list : occurrences) {
                for (std::size_t offset : list) {
                    if (offset >= anchorLimit) break;
                    anchorMask[offset] = 1;
                }
            }

            bool chunkStopped = false;
            std::size_t anchorProbe = 0;
            for (std::size_t anchor = 0; anchor < anchorLimit; ++anchor) {
                if (!anchorMask[anchor]) continue;
                ++anchorProbe;
                if ((anchorProbe & 0xffu) == 0) {
                    if (cancellation.cancelled()) {
                        cancelledFlag = true; stopAll = true; regionComplete = false;
                        chunkStopped = true; break;
                    }
                    if (backend.nowMicros() >= deadline) {
                        timedOut = true; stopAll = true; regionComplete = false;
                        chunkStopped = true; break;
                    }
                }
                const std::size_t windowEnd = std::min<std::size_t>(
                        got, anchor + windowSize);
                bool matched = false;
                if (group.ordered) {
                    std::size_t previous = anchor;
                    matched = true;
                    for (std::size_t index = 0; index < tokenCount; ++index) {
                        const auto& list = occurrences[index];
                        auto it = std::lower_bound(list.begin(), list.end(), previous);
                        if (it == list.end() || *it >= windowEnd) {
                            matched = false;
                            break;
                        }
                        previous = *it + 1;
                    }
                } else {
                    // Distinct addresses are required for duplicate values
                    // ("80;80" must find two separate DWORDs).  Kuhn's
                    // augmenting-path matching keeps that exact.
                    std::unordered_map<std::size_t, std::size_t> owner;
                    std::unordered_set<std::size_t> visited;
                    auto augment = [&](auto&& self, std::size_t index) -> bool {
                        const auto& list = occurrences[index];
                        auto it = std::lower_bound(list.begin(), list.end(), anchor);
                        for (; it != list.end() && *it < windowEnd; ++it) {
                            const std::size_t position = *it;
                            if (!visited.insert(position).second) continue;
                            const auto existing = owner.find(position);
                            if (existing == owner.end()) {
                                owner[position] = index;
                                return true;
                            }
                            if (self(self, existing->second)) {
                                owner[position] = index;
                                return true;
                            }
                        }
                        return false;
                    };
                    matched = true;
                    for (std::size_t index = 0; index < tokenCount; ++index) {
                        visited.clear();
                        if (!augment(augment, index)) {
                            matched = false;
                            break;
                        }
                    }
                }
                if (!matched) continue;

                // GameGuardian-style results: every token-matching value in
                // every matching window is reported (not just the window
                // start), once per address, in ascending address order.
                for (std::size_t index = 0; index < tokenCount && !hitLimit; ++index) {
                    const auto& list = occurrences[index];
                    auto it = std::lower_bound(list.begin(), list.end(), anchor);
                    for (; it != list.end() && *it < windowEnd; ++it) {
                        const std::size_t offset = *it;
                        const std::uintptr_t address = cursor + offset;
                        // Parsed group tokens live on this process's heap and
                        // hold the search values.  Never let a result point at
                        // the parser's own storage while we are still scanning.
                        if (address >= tokenBegin && address < tokenEnd) continue;
                        if (!seen.insert(address).second) continue;
                        if (result.hits_.size() >= effective.maxHits) {
                            hitLimit = true; stopAll = true;
                            regionComplete = false; chunkStopped = true;
                            break;
                        }
                        Hit hit;
                        hit.address = address;
                        hit.type = group.tokens[index].type;
                        hit.value = placeholderHitValue();
                        hit.regionId = region.id;
                        hit.serial = scanValueBits(hit.type, decodeValue(hit.type, buffer.data() + offset))
                                ^ kScanValueMask;
                        result.hits_.push_back(std::move(hit));
                    }
                }
                if (hitLimit) break;
            }
            if (chunkStopped || hitLimit) break;
            if (got < request || read.error != 0) {
                ++readErrors;
                regionComplete = false;
                break;
            }
            cursor += coreLength;
            if (request < wanted) {
                byteLimit = true; stopAll = true; regionComplete = false; break;
            }
        }
        if (regionComplete) ++scannedRegions;
    }

    std::sort(result.hits_.begin(), result.hits_.end(),
            [](const Hit& left, const Hit& right) { return left.address < right.address; });
    restoreScanValues(result.hits_);
    result.summary_.regionsScanned = scannedRegions;
    result.summary_.regionsSkipped =
            selected.size() - std::min(selected.size(), scannedRegions);
    result.summary_.bytesRead = bytesRead;
    result.summary_.readErrors = readErrors;
    result.summary_.currentCount = result.hits_.size();
    result.summary_.elapsedMicros = backend.nowMicros() - started;
    if (hitLimit) result.summary_.moreMatches = MoreMatches::Yes;
    if (hitLimit || byteLimit || timedOut || cancelledFlag || readErrors > 0
            || scannedRegions != selected.size()) {
        result.summary_.completeness = Completeness::Partial;
        result.partialOrigin_ = true;
        if (hitLimit) result.summary_.stopReason = StopReason::HitLimit;
        else if (cancelledFlag) result.summary_.stopReason = StopReason::Cancelled;
        else if (timedOut) result.summary_.stopReason = StopReason::Deadline;
        else if (byteLimit) result.summary_.stopReason = StopReason::ByteLimit;
        else result.summary_.stopReason = StopReason::ReadError;
        if (!hitLimit) result.summary_.moreMatches = MoreMatches::Unknown;
    }
    return result;
}

inline ResultValue<Session> Session::begin(SearchSpace space, const SearchSpec& spec,
                                           const CancellationToken& cancellation) {
#ifdef __ANDROID__
    return detail::beginWithBackend(std::move(space), spec, detail::defaultBackend(), cancellation);
#else
    (void)space; (void)spec; (void)cancellation;
    return makeError(Code::ReaderUnavailable, "safe Android reader is unavailable on this target");
#endif
}

inline ResultValue<Session> Session::beginUnknown(SearchSpace space, ValueType type,
                                                  Alignment alignment, const Limits& limits,
                                                  const CancellationToken& cancellation) {
#ifdef __ANDROID__
    return detail::beginUnknownWithBackend(std::move(space), type, alignment, limits,
                                           detail::defaultBackend(), cancellation);
#else
    (void)space; (void)type; (void)alignment; (void)limits; (void)cancellation;
    return makeError(Code::ReaderUnavailable, "safe Android reader is unavailable on this target");
#endif
}

inline ResultValue<Session> Session::beginPattern(SearchSpace space, const Pattern& pattern,
                                                  Alignment alignment, const Limits& limits,
                                                  const CancellationToken& cancellation) {
#ifdef __ANDROID__
    return startPattern(detail::defaultBackend(), std::move(space), pattern, alignment,
                        1, limits, cancellation);
#else
    (void)space; (void)pattern; (void)alignment; (void)limits; (void)cancellation;
    return makeError(Code::ReaderUnavailable, "safe Android reader is unavailable on this target");
#endif
}

inline ResultValue<Session> Session::beginPattern(SearchSpace space, const Pattern& pattern,
                                                  Alignment alignment, std::uint32_t stride,
                                                  const Limits& limits,
                                                  const CancellationToken& cancellation) {
#ifdef __ANDROID__
    return startPattern(detail::defaultBackend(), std::move(space), pattern, alignment,
                        stride, limits, cancellation);
#else
    (void)space; (void)pattern; (void)alignment; (void)stride; (void)limits; (void)cancellation;
    return makeError(Code::ReaderUnavailable, "safe Android reader is unavailable on this target");
#endif
}

inline ResultValue<Session> Session::beginBytes(SearchSpace space, const BytePattern& pattern,
                                                Alignment alignment, const Limits& limits,
                                                const CancellationToken& cancellation) {
#ifdef __ANDROID__
    return startBytes(detail::defaultBackend(), std::move(space), pattern, alignment,
                      1, limits, cancellation);
#else
    (void)space; (void)pattern; (void)alignment; (void)limits; (void)cancellation;
    return makeError(Code::ReaderUnavailable, "safe Android reader is unavailable on this target");
#endif
}

inline ResultValue<Session> Session::beginBytes(SearchSpace space, const BytePattern& pattern,
                                                Alignment alignment, std::uint32_t stride,
                                                const Limits& limits,
                                                const CancellationToken& cancellation) {
#ifdef __ANDROID__
    return startBytes(detail::defaultBackend(), std::move(space), pattern, alignment,
                      stride, limits, cancellation);
#else
    (void)space; (void)pattern; (void)alignment; (void)stride; (void)limits; (void)cancellation;
    return makeError(Code::ReaderUnavailable, "safe Android reader is unavailable on this target");
#endif
}

inline ResultValue<Session> Session::beginGroup(SearchSpace space, const GroupPattern& group,
                                               Alignment alignment, const Limits& limits,
                                               const CancellationToken& cancellation) {
#ifdef __ANDROID__
    return startGroup(detail::defaultBackend(), std::move(space), group, alignment,
                      1, limits, cancellation);
#else
    (void)space; (void)group; (void)alignment; (void)limits; (void)cancellation;
    return makeError(Code::ReaderUnavailable, "safe Android reader is unavailable on this target");
#endif
}

inline ResultValue<Session> Session::beginGroup(SearchSpace space, const GroupPattern& group,
                                               Alignment alignment, std::uint32_t stride,
                                               const Limits& limits,
                                               const CancellationToken& cancellation) {
#ifdef __ANDROID__
    return startGroup(detail::defaultBackend(), std::move(space), group, alignment,
                      stride, limits, cancellation);
#else
    (void)space; (void)group; (void)alignment; (void)stride; (void)limits; (void)cancellation;
    return makeError(Code::ReaderUnavailable, "safe Android reader is unavailable on this target");
#endif
}

inline void Session::clear() noexcept {
    closed_ = true;
    detail::wipeHitVector(hits_);
    hits_.shrink_to_fit();
    regions_.clear();
    regions_.shrink_to_fit();
    summary_.currentCount = 0;
}

inline ResultValue<SearchSummary> Session::refine(const Condition& condition,
                                                  RefinePolicy policy,
                                                  const CancellationToken& cancellation) {
    using namespace detail;
    if (closed_ || !backend_) return makeError(Code::SessionClosed, "search session is closed");
    if (group_)
        return makeError(Code::InvalidQuery, "refine is not available for a GG group search session");
    if (!validateKnown(type_, condition))
        return makeError(Code::InvalidQuery, "condition is incompatible with the value type or bounds");
    if (summary_.completeness == Completeness::Partial && policy != RefinePolicy::AllowPartialReadOnly)
        return makeError(Code::PartialSession, "partial search cannot be refined without an explicit policy");
    if (cancellation.cancelled()) return makeError(Code::SearchCancelled, "search was cancelled");
    std::vector<Region> maps;
    std::string mapError;
    if (!backend_->snapshot(maps, mapError))
        return makeError(Code::SearchIoFailed, mapError.empty() ? "cannot read memory maps" : mapError);

    std::vector<Hit> kept;
    kept.reserve(hits_.size());
    const std::size_t width = detail::typeSize(type_);
    std::size_t removedUnreadable = 0, removedMismatch = 0, readErrors = 0, readAttempts = 0, readSuccess = 0;
    std::uint64_t bytesReadRound = 0;
    const std::uint64_t refineStarted = backend_->nowMicros();
    const std::uint64_t refineBudgetMicros = static_cast<std::uint64_t>(limits_.deadline.count()) * 1000ull;
    const std::uint64_t refineDeadline = refineBudgetMicros > std::numeric_limits<std::uint64_t>::max() - refineStarted
            ? std::numeric_limits<std::uint64_t>::max() : refineStarted + refineBudgetMicros;
    for (const Hit& old : hits_) {
        if (cancellation.cancelled()) return makeError(Code::SearchCancelled, "search was cancelled");
        if (backend_->nowMicros() >= refineDeadline)
            return makeError(Code::PartialSession, "refine exceeded its deadline budget");
        if (bytesReadRound > limits_.maxBytes || limits_.maxBytes - bytesReadRound < width)
            return makeError(Code::PartialSession, "refine exceeded its byte budget");
        const Region* recorded = nullptr;
        for (const Region& region : regions_) if (region.id == old.regionId) { recorded = &region; break; }
        if (!recorded || old.address < recorded->start
                || width > recorded->end - old.address) { ++removedUnreadable; continue; }
        const Region* fresh = nullptr;
        for (const Region& region : maps) if (old.address >= region.start && old.address < region.end) { fresh = &region; break; }
        if (!fresh || !detail::sameMappingAt(*recorded, *fresh, old.address)) {
            if (!fresh || !detail::isReadable(*fresh)) ++removedUnreadable;
            else ++removedMismatch;
            continue;
        }
        if (width > fresh->end - old.address) { ++removedUnreadable; continue; }
        unsigned char bytes[8] = {};
        ++readAttempts;
        const detail::ReadResult read = backend_->read(old.address, bytes, width);
        bytesReadRound += std::min<std::size_t>(read.bytes, width);
        if (read.bytes != width || read.error != 0) {
            ++readErrors; ++removedUnreadable;
            continue;
        }
        ++readSuccess;
        Value current = detail::decodeValue(type_, bytes);
        if (!detail::evaluateKnown(type_, current, condition)) { ++removedMismatch; continue; }
        Hit hit = old;
        hit.previousValue = old.value;
        hit.value = std::move(current);
        kept.push_back(std::move(hit));
    }
    if (readAttempts > 0 && readSuccess == 0)
        return makeError(Code::AllRegionsFailed, "reader failed for every mapped candidate");
    summary_.bytesRead += bytesReadRound;
    hits_.swap(kept);
    ++summary_.generation;
    summary_.currentCount = hits_.size();
    summary_.readErrors += readErrors;
    summary_.removedUnreadable = removedUnreadable;
    summary_.removedMismatch = removedMismatch;
    summary_.elapsedMicros = backend_->nowMicros() - startedAt_;
    if (partialOrigin_) {
        summary_.completeness = Completeness::Partial;
        summary_.moreMatches = MoreMatches::Unknown;
    } else {
        summary_.completeness = Completeness::Complete;
        summary_.stopReason = StopReason::Complete;
        summary_.moreMatches = MoreMatches::No;
    }
    return summary_;
}

inline ResultValue<SearchSummary> Session::refine(const ChangeCondition& condition,
                                                  RefinePolicy policy,
                                                  const CancellationToken& cancellation) {
    using namespace detail;
    if (closed_ || !backend_) return makeError(Code::SessionClosed, "search session is closed");
    if (group_)
        return makeError(Code::InvalidQuery, "refine is not available for a GG group search session");
    if (!validateChange(type_, condition))
        return makeError(Code::InvalidQuery, "change condition is incompatible with the value type or bounds");
    if (summary_.completeness == Completeness::Partial && policy != RefinePolicy::AllowPartialReadOnly)
        return makeError(Code::PartialSession, "partial search cannot be refined without an explicit policy");
    if (cancellation.cancelled()) return makeError(Code::SearchCancelled, "search was cancelled");
    std::vector<Region> maps;
    std::string mapError;
    if (!backend_->snapshot(maps, mapError))
        return makeError(Code::SearchIoFailed, mapError.empty() ? "cannot read memory maps" : mapError);

    std::vector<Hit> kept;
    kept.reserve(hits_.size());
    const std::size_t width = detail::typeSize(type_);
    std::size_t removedUnreadable = 0, removedMismatch = 0, readErrors = 0, readAttempts = 0, readSuccess = 0;
    std::uint64_t bytesReadRound = 0;
    const std::uint64_t refineStarted = backend_->nowMicros();
    const std::uint64_t refineBudgetMicros = static_cast<std::uint64_t>(limits_.deadline.count()) * 1000ull;
    const std::uint64_t refineDeadline = refineBudgetMicros > std::numeric_limits<std::uint64_t>::max() - refineStarted
            ? std::numeric_limits<std::uint64_t>::max() : refineStarted + refineBudgetMicros;
    for (const Hit& old : hits_) {
        if (cancellation.cancelled()) return makeError(Code::SearchCancelled, "search was cancelled");
        if (backend_->nowMicros() >= refineDeadline)
            return makeError(Code::PartialSession, "refine exceeded its deadline budget");
        if (bytesReadRound > limits_.maxBytes || limits_.maxBytes - bytesReadRound < width)
            return makeError(Code::PartialSession, "refine exceeded its byte budget");
        const Region* recorded = nullptr;
        for (const Region& region : regions_) if (region.id == old.regionId) { recorded = &region; break; }
        if (!recorded || old.address < recorded->start
                || width > recorded->end - old.address) { ++removedUnreadable; continue; }
        const Region* fresh = nullptr;
        for (const Region& region : maps) if (old.address >= region.start && old.address < region.end) { fresh = &region; break; }
        if (!fresh || !detail::sameMappingAt(*recorded, *fresh, old.address)) {
            if (!fresh || !detail::isReadable(*fresh)) ++removedUnreadable;
            else ++removedMismatch;
            continue;
        }
        if (width > fresh->end - old.address) { ++removedUnreadable; continue; }
        unsigned char bytes[8] = {};
        ++readAttempts;
        const detail::ReadResult read = backend_->read(old.address, bytes, width);
        bytesReadRound += std::min<std::size_t>(read.bytes, width);
        if (read.bytes != width || read.error != 0) {
            ++readErrors; ++removedUnreadable;
            continue;
        }
        ++readSuccess;
        Value current = detail::decodeValue(type_, bytes);
        if (!detail::evaluateChange(type_, old.value, current, condition)) { ++removedMismatch; continue; }
        Hit hit = old;
        hit.previousValue = old.value;
        hit.value = std::move(current);
        kept.push_back(std::move(hit));
    }
    if (readAttempts > 0 && readSuccess == 0)
        return makeError(Code::AllRegionsFailed, "reader failed for every mapped candidate");
    summary_.bytesRead += bytesReadRound;
    hits_.swap(kept);
    ++summary_.generation;
    summary_.currentCount = hits_.size();
    summary_.readErrors += readErrors;
    summary_.removedUnreadable = removedUnreadable;
    summary_.removedMismatch = removedMismatch;
    summary_.elapsedMicros = backend_->nowMicros() - startedAt_;
    if (partialOrigin_) {
        summary_.completeness = Completeness::Partial;
        summary_.moreMatches = MoreMatches::Unknown;
    } else {
        summary_.completeness = Completeness::Complete;
        summary_.stopReason = StopReason::Complete;
        summary_.moreMatches = MoreMatches::No;
    }
    return summary_;
}

inline ResultValue<Page> Session::page(std::size_t offset, std::size_t count) const {
    if (closed_) return makeError(Code::SessionClosed, "search session is closed");
    if (count > kMaxPageSize) return makeError(Code::InvalidQuery, "page size exceeds hard limit");
    Page result;
    result.generation = summary_.generation;
    result.offset = offset;
    result.total = hits_.size();
    if (offset >= hits_.size() || count == 0) return result;
    const std::size_t finish = std::min(hits_.size(), offset + std::min(count, hits_.size() - offset));
    result.hits.assign(hits_.begin() + static_cast<std::ptrdiff_t>(offset),
                       hits_.begin() + static_cast<std::ptrdiff_t>(finish));
    return result;
}

inline ResultValue<Page> Session::view(const ViewFilter& filter, std::size_t offset,
                                       std::size_t count) const {
    if (closed_) return makeError(Code::SessionClosed, "search session is closed");
    if (count > kMaxPageSize) return makeError(Code::InvalidQuery, "page size exceeds hard limit");
    if (group_ && (filter.type.has_value() || filter.valueMin.has_value()))
        return makeError(Code::InvalidQuery,
                "type/value view filters are not available for a GG group search session");
    if (filter.type.has_value() && *filter.type != type_)
        return makeError(Code::InvalidQuery, "view type does not match the session type");
    if (filter.addressMin && filter.addressMax && *filter.addressMax < *filter.addressMin)
        return makeError(Code::InvalidQuery, "view address range is reversed");
    if (filter.valueMin.has_value() != filter.valueMax.has_value())
        return makeError(Code::InvalidQuery, "view value range requires both bounds");
    if (filter.valueMin && (!detail::valueMatchesType(type_, *filter.valueMin)
                            || !detail::valueMatchesType(type_, *filter.valueMax)
                            || !detail::numericBounds(type_, *filter.valueMin, *filter.valueMax)))
        return makeError(Code::InvalidQuery, "view value range is invalid");
    if (filter.addressMin && filter.addressMax && *filter.addressMax < *filter.addressMin)
        return makeError(Code::InvalidQuery, "view address range is reversed");
    std::vector<const Hit*> matched;
    for (const Hit& hit : hits_) {
        if (filter.addressMin && hit.address < *filter.addressMin) continue;
        if (filter.addressMax && hit.address > *filter.addressMax) continue;
        if (filter.valueMin) {
            const bool above = detail::evaluateKnown(type_, hit.value,
                    Condition{Compare::Ge, *filter.valueMin, std::nullopt});
            const bool below = detail::evaluateKnown(type_, hit.value,
                    Condition{Compare::Le, *filter.valueMax, std::nullopt});
            if (!above || !below) continue;
        }
        matched.push_back(&hit);
    }
    Page result;
    result.generation = summary_.generation;
    result.offset = offset;
    result.total = matched.size();
    if (offset >= matched.size() || count == 0) return result;
    const std::size_t finish = std::min(matched.size(), offset + std::min(count, matched.size() - offset));
    result.hits.reserve(finish - offset);
    for (std::size_t i = offset; i < finish; ++i) result.hits.push_back(*matched[i]);
    return result;
}

inline ResultValue<Snapshot> Session::snapshot() const {
    if (closed_) return makeError(Code::SessionClosed, "search session is closed");
    Snapshot result;
    result.generation = summary_.generation;
    result.summary = summary_;
    result.hits = hits_;
    return result;
}

namespace detail {

struct SessionFactory {
    static ResultValue<Session> begin(Backend& backend, SearchSpace space,
                                      const SearchSpec& spec, const Limits& limits,
                                      bool unknown, const CancellationToken& cancellation) {
        const ValueType type = spec.type;
        return Session::start(backend, std::move(space), unknown ? nullptr : &spec, type,
                              spec.alignment, unknown ? 1 : spec.stride,
                              limits, unknown, cancellation);
    }
    static ResultValue<Session> pattern(Backend& backend, SearchSpace space,
                                        const Pattern& pattern, Alignment alignment,
                                        std::uint32_t stride,
                                        const Limits& limits,
                                        const CancellationToken& cancellation) {
        return Session::startPattern(backend, std::move(space), pattern, alignment, stride, limits, cancellation);
    }
    static ResultValue<Session> bytes(Backend& backend, SearchSpace space,
                                      const BytePattern& pattern, Alignment alignment,
                                      std::uint32_t stride,
                                      const Limits& limits, const CancellationToken& cancellation) {
        return Session::startBytes(backend, std::move(space), pattern, alignment, stride, limits, cancellation);
    }
    static ResultValue<Session> group(Backend& backend, SearchSpace space,
                                      const GroupPattern& group, Alignment alignment,
                                      std::uint32_t stride,
                                      const Limits& limits, const CancellationToken& cancellation) {
        return Session::startGroup(backend, std::move(space), group, alignment, stride, limits, cancellation);
    }
};

inline ResultValue<Session> beginWithBackend(SearchSpace space, const SearchSpec& spec,
                                             Backend& backend,
                                             const CancellationToken& cancellation) {
    return SessionFactory::begin(backend, std::move(space), spec, spec.limits, false, cancellation);
}

inline ResultValue<Session> beginUnknownWithBackend(SearchSpace space, ValueType type,
                                                    Alignment alignment, const Limits& limits,
                                                    Backend& backend,
                                                    const CancellationToken& cancellation) {
    SearchSpec spec;
    spec.type = type;
    spec.alignment = alignment;
    spec.limits = limits;
    return SessionFactory::begin(backend, std::move(space), spec, limits, true, cancellation);
}

inline ResultValue<Session> beginPatternWithBackend(SearchSpace space, const Pattern& pattern,
                                                    Alignment alignment, const Limits& limits,
                                                    Backend& backend,
                                                    const CancellationToken& cancellation = CancellationToken()) {
    return SessionFactory::pattern(backend, std::move(space), pattern, alignment, 1, limits, cancellation);
}

inline ResultValue<Session> beginBytesWithBackend(SearchSpace space, const BytePattern& pattern,
                                                  Alignment alignment, const Limits& limits,
                                                  Backend& backend,
                                                  const CancellationToken& cancellation = CancellationToken()) {
    return SessionFactory::bytes(backend, std::move(space), pattern, alignment, 1, limits, cancellation);
}

inline ResultValue<Session> beginPatternWithBackend(SearchSpace space, const Pattern& pattern,
                                                    Alignment alignment, std::uint32_t stride,
                                                    const Limits& limits, Backend& backend,
                                                    const CancellationToken& cancellation = CancellationToken()) {
    return SessionFactory::pattern(backend, std::move(space), pattern, alignment, stride, limits, cancellation);
}

inline ResultValue<Session> beginBytesWithBackend(SearchSpace space, const BytePattern& pattern,
                                                  Alignment alignment, std::uint32_t stride,
                                                  const Limits& limits, Backend& backend,
                                                  const CancellationToken& cancellation = CancellationToken()) {
    return SessionFactory::bytes(backend, std::move(space), pattern, alignment, stride, limits, cancellation);
}

inline ResultValue<Session> beginGroupWithBackend(SearchSpace space, const GroupPattern& group,
                                                  Alignment alignment, const Limits& limits,
                                                  Backend& backend,
                                                  const CancellationToken& cancellation = CancellationToken()) {
    return SessionFactory::group(backend, std::move(space), group, alignment, 1, limits, cancellation);
}

inline ResultValue<Session> beginGroupWithBackend(SearchSpace space, const GroupPattern& group,
                                                  Alignment alignment, std::uint32_t stride,
                                                  const Limits& limits, Backend& backend,
                                                  const CancellationToken& cancellation = CancellationToken()) {
    return SessionFactory::group(backend, std::move(space), group, alignment, stride, limits, cancellation);
}

} // namespace detail

} // namespace search

// ---------------------------------------------------------------------------
// Ergonomic layer for handwritten modules (search API v1, additive).
//
// The low-level search::Session above exposes every option and is still the
// right API for advanced flows. These helpers cover the common case without
// weakening any guard: only writable module mappings are searched, results
// must be complete and unique, and writes still verify the old value and read
// back the new one.
// ---------------------------------------------------------------------------
namespace script {
namespace search = ::ggtool::search;
namespace memory {

namespace detail {

template<class T> struct IsSearchValue : std::false_type {};
template<> struct IsSearchValue<std::int8_t> : std::true_type {};
template<> struct IsSearchValue<std::uint8_t> : std::true_type {};
template<> struct IsSearchValue<std::int16_t> : std::true_type {};
template<> struct IsSearchValue<std::uint16_t> : std::true_type {};
template<> struct IsSearchValue<std::int32_t> : std::true_type {};
template<> struct IsSearchValue<std::uint32_t> : std::true_type {};
template<> struct IsSearchValue<std::int64_t> : std::true_type {};
template<> struct IsSearchValue<std::uint64_t> : std::true_type {};
template<> struct IsSearchValue<float> : std::true_type {};
template<> struct IsSearchValue<double> : std::true_type {};
template<class T> struct IsIntegerSearchValue : std::integral_constant<bool,
        std::is_same<T, std::int8_t>::value || std::is_same<T, std::uint8_t>::value
        || std::is_same<T, std::int16_t>::value || std::is_same<T, std::uint16_t>::value
        || std::is_same<T, std::int32_t>::value || std::is_same<T, std::uint32_t>::value
        || std::is_same<T, std::int64_t>::value || std::is_same<T, std::uint64_t>::value> {};

template<class T>
constexpr search::ValueType valueType() {
    static_assert(IsSearchValue<T>::value,
            "gg::memory supports int8_t/uint8_t/int16_t/uint16_t/int32_t/uint32_t/"
            "int64_t/uint64_t/float/double");
    return search::ValueType::U8;
}
template<> constexpr search::ValueType valueType<std::int8_t>() { return search::ValueType::I8; }
template<> constexpr search::ValueType valueType<std::uint8_t>() { return search::ValueType::U8; }
template<> constexpr search::ValueType valueType<std::int16_t>() { return search::ValueType::I16; }
template<> constexpr search::ValueType valueType<std::uint16_t>() { return search::ValueType::U16; }
template<> constexpr search::ValueType valueType<std::int32_t>() { return search::ValueType::I32; }
template<> constexpr search::ValueType valueType<std::uint32_t>() { return search::ValueType::U32; }
template<> constexpr search::ValueType valueType<std::int64_t>() { return search::ValueType::I64; }
template<> constexpr search::ValueType valueType<std::uint64_t>() { return search::ValueType::U64; }
template<> constexpr search::ValueType valueType<float>() { return search::ValueType::F32; }
template<> constexpr search::ValueType valueType<double>() { return search::ValueType::F64; }

template<class T>
inline search::Value typedValue(T value) {
    static_assert(IsSearchValue<T>::value, "unsupported gg::memory value type");
    return search::Value(std::in_place_type<T>, value);
}

template<class T> struct FoundFactory;

} // namespace detail

/**
 * A complete, unique hit from a writable mapping of a gg::Library.
 *
 * value() is the typed value that was matched at address(). read<U>/patch<U>
 * accept a non-negative byte offset from that address. The target byte range
 * must stay inside the same matched writable region; partial or cross-mapping
 * writes are never implicit.
 */
template<class T>
class Found {
    static_assert(detail::IsSearchValue<T>::value, "unsupported gg::memory value type");
    Address<T> base_;
    std::uintptr_t address_ = 0;
    T value_{};
    std::uintptr_t regionStart_ = 0;
    std::uintptr_t regionEnd_ = 0;

    Found(Library& library, std::uintptr_t address, T value,
          std::uintptr_t regionStart, std::uintptr_t regionEnd)
        : base_(library, address), address_(address), value_(value),
          regionStart_(regionStart), regionEnd_(regionEnd) {}
    friend struct detail::FoundFactory<T>;

    ResultValue<std::uintptr_t> target(std::uintptr_t byteOffset, std::size_t width) const {
        if (width == 0) return fail(Code::InvalidQuery, "zero-width field");
        if (byteOffset > std::numeric_limits<std::uintptr_t>::max() - address_)
            return fail(Code::InvalidOffset, "field offset overflows address");
        const std::uintptr_t at = address_ + byteOffset;
        if (at < regionStart_ || at >= regionEnd_ || width > regionEnd_ - at)
            return fail(Code::InvalidOffset,
                    "field offset is outside the matched writable region");
        return at;
    }
public:
    using value_type = T;

    std::uintptr_t address() const noexcept { return address_; }
    const T& value() const noexcept { return value_; }

    /** Read U at byteOffset. Defaults to the matched address itself. */
    template<class U>
    ResultValue<U> read(std::uintptr_t byteOffset = 0) const {
        static_assert(std::is_trivially_copyable<U>::value && !std::is_const<U>::value,
                "read<U> requires a non-const trivially copyable type");
        auto at = target(byteOffset, sizeof(U));
        if (!at) return at.error();
        auto shifted = base_.template as<U>().offset(byteOffset);
        if (!shifted) return shifted.error();
        return std::move(shifted).value().read();
    }

    /**
     * Check expected, write next and read it back at byteOffset.
     * Address::patch performs the old-value check and read-back verification.
     */
    template<class U>
    ResultValue<Change<U>> patch(std::uintptr_t byteOffset, U expected, U next) const {
        static_assert(std::is_trivially_copyable<U>::value && !std::is_const<U>::value,
                "patch<U> requires a non-const trivially copyable type");
        auto at = target(byteOffset, sizeof(U));
        if (!at) return at.error();
        auto shifted = base_.template as<U>().offset(byteOffset);
        if (!shifted) return shifted.error();
        return std::move(shifted).value().patch(expected, next);
    }

    /** Overload for patching the matched field itself (byteOffset == 0). */
    ResultValue<Change<T>> patch(T expected, T next) const {
        return patch<T>(std::uintptr_t(0), expected, next);
    }
};

namespace detail {

template<class T>
struct FoundFactory {
    static ResultValue<Found<T>> make(Library& library, const search::Hit& hit,
                                      const std::vector<search::Region>& regions) {
        const T* actual = std::get_if<T>(&hit.value);
        if (!actual) return fail(Code::Internal, "hit value type does not match gg::memory type");
        const search::Region* region = nullptr;
        for (const auto& candidate : regions) {
            if (candidate.id == hit.regionId) { region = &candidate; break; }
        }
        if (!region || hit.address < region->start || hit.address >= region->end)
            return fail(Code::Internal, "hit address is outside its recorded region");
        return Found<T>(library, hit.address, *actual, region->start, region->end);
    }
};

template<class T>
inline ResultValue<Found<T>> finishUnique(Library& library, search::Session& session,
                                          const std::vector<search::Region>& regions) {
    const auto summary = session.summary();
    const bool complete = summary.completeness == search::Completeness::Complete
            && summary.moreMatches == search::MoreMatches::No
            && summary.stopReason == search::StopReason::Complete;
    if (!complete) return fail(Code::PartialSession,
            "unique search requires a complete scan: candidates "
            + std::to_string(summary.currentCount) + ", stopReason "
            + std::to_string(static_cast<unsigned>(summary.stopReason)));
    if (summary.currentCount == 0) return fail(Code::NoCandidate, "no candidate for unique search");
    if (summary.currentCount != 1) return fail(Code::Multiple,
            "expected one candidate, got " + std::to_string(summary.currentCount));
    auto page = session.page(0, 1);
    if (!page) return page.error();
    if (page.value().hits.size() != 1)
        return fail(Code::Internal, "search result changed before read");
    return FoundFactory<T>::make(library, page.value().hits.front(), regions);
}

template<class T>
inline ResultValue<Found<T>> findUniqueWithBackend(Library& library, T value,
                                                   const SearchOptions& options,
                                                   search::detail::Backend& backend) {
    search::SearchSpec spec;
    spec.type = valueType<T>();
    spec.condition.compare = search::Compare::Eq;
    spec.condition.first = typedValue(value);
    spec.alignment = options.alignment;
    spec.stride = options.stride;
    spec.limits = options.limits;
    auto space = search::SearchSpace::module(library);
    const auto regions = space.regions();
    if (regions.empty()) return fail(Code::InvalidScope, "library has no writable mappings");
    auto opened = search::detail::beginWithBackend(std::move(space), spec, backend);
    if (!opened) return opened.error();
    return finishUnique<T>(library, opened.value(), regions);
}

template<class T>
inline ResultValue<Change<T>> replaceUniqueWithBackend(Library& library, T expectedValue,
                                                       T nextValue, const SearchOptions& options,
                                                       search::detail::Backend& backend) {
    static_assert(IsIntegerSearchValue<T>::value,
            "replaceUnique automatically writes only integer Eq searches");
    auto found = findUniqueWithBackend<T>(library, expectedValue, options, backend);
    if (!found) return found.error();
    return found.value().patch(found.value().value(), nextValue);
}

template<class T>
inline ResultValue<Found<T>> findGroupWithBackend(Library& library,
                                                  std::initializer_list<search::PatternToken> listed,
                                                  const SearchOptions& options,
                                                  search::detail::Backend& backend) {
    std::vector<search::PatternToken> tokens(listed);
    if (tokens.empty()) return fail(Code::InvalidQuery, "pattern group needs at least one token");
    std::stable_sort(tokens.begin(), tokens.end(),
            [](const search::PatternToken& a, const search::PatternToken& b) {
                return a.byteOffset < b.byteOffset;
            });
    if (tokens.front().byteOffset != 0)
        return fail(Code::InvalidQuery, "first pattern token must be at byte offset 0");
    if (tokens.front().type != valueType<T>())
        return fail(Code::InvalidQuery, "findGroup<T> type must match the first token");
    std::size_t span = 0;
    for (const auto& token : tokens) {
        const std::size_t width = search::detail::typeSize(token.type);
        if (width == 0) return fail(Code::InvalidQuery, "pattern token has an invalid type");
        const std::size_t end = static_cast<std::size_t>(token.byteOffset) + width;
        if (end > search::kMaxPatternBytes)
            return fail(Code::InvalidQuery, "pattern group span exceeds 65536 bytes");
        span = std::max(span, end);
    }
    search::Pattern pattern;
    pattern.spanBytes = static_cast<std::uint32_t>(span);
    pattern.tokens = std::move(tokens);
    auto space = search::SearchSpace::module(library);
    const auto regions = space.regions();
    if (regions.empty()) return fail(Code::InvalidScope, "library has no writable mappings");
    ResultValue<search::Session> opened = options.alignment == search::Alignment::Stride
            ? search::detail::beginPatternWithBackend(std::move(space), pattern, options.alignment,
                    options.stride, options.limits, backend)
            : search::detail::beginPatternWithBackend(std::move(space), pattern, options.alignment,
                    options.limits, backend);
    if (!opened) return opened.error();
    return finishUnique<T>(library, opened.value(), regions);
}

} // namespace detail

/**
 * Find exactly one T == value in the library's writable mappings.
 * Returns PartialSession for an incomplete scan, NoCandidate for zero hits and
 * Multiple for more than one hit. No write is performed.
 */
template<class T>
ResultValue<Found<T>> findUnique(Library& library, T value, const SearchOptions& options = SearchOptions{}) {
#ifdef __ANDROID__
    return detail::findUniqueWithBackend<T>(library, value, options,
                                            search::detail::defaultBackend());
#else
    (void)library; (void)value; (void)options;
    return fail(Code::ReaderUnavailable, "safe Android reader is unavailable on this target");
#endif
}

/**
 * One-line checked edit for the common integer case:
 * search expectedValue, require complete/unique, patch with old-value check
 * and read-back verification. Equivalent to findUnique followed by patch.
 */
template<class T>
ResultValue<Change<T>> replaceUnique(Library& library, T expectedValue, T nextValue,
                                     const SearchOptions& options = SearchOptions{}) {
    static_assert(detail::IsIntegerSearchValue<T>::value,
            "replaceUnique automatically writes only integer Eq searches");
#ifdef __ANDROID__
    return detail::replaceUniqueWithBackend<T>(library, expectedValue, nextValue, options,
                                               search::detail::defaultBackend());
#else
    (void)library; (void)expectedValue; (void)nextValue; (void)options;
    return fail(Code::ReaderUnavailable, "safe Android reader is unavailable on this target");
#endif
}

/**
 * Build one typed condition for findGroup. For InRange/OutOfRange pass second.
 * All floating-point and integer comparisons supported by PatternToken work.
 */
template<class T>
search::PatternToken token(std::uint32_t byteOffset, search::Compare compare, T first,
                           std::optional<T> second = std::nullopt) {
    search::PatternToken result;
    result.byteOffset = byteOffset;
    result.type = detail::valueType<T>();
    result.compare = compare;
    result.first = detail::typedValue(first);
    if (second) result.second = detail::typedValue(*second);
    return result;
}

template<class T> search::PatternToken eq(std::uint32_t o, T v) { return token<T>(o, search::Compare::Eq, v); }
template<class T> search::PatternToken ne(std::uint32_t o, T v) { return token<T>(o, search::Compare::Ne, v); }
template<class T> search::PatternToken lt(std::uint32_t o, T v) { return token<T>(o, search::Compare::Lt, v); }
template<class T> search::PatternToken le(std::uint32_t o, T v) { return token<T>(o, search::Compare::Le, v); }
template<class T> search::PatternToken gt(std::uint32_t o, T v) { return token<T>(o, search::Compare::Gt, v); }
template<class T> search::PatternToken ge(std::uint32_t o, T v) { return token<T>(o, search::Compare::Ge, v); }
template<class T> search::PatternToken inRange(std::uint32_t o, T low, T high) {
    return token<T>(o, search::Compare::InRange, low, high);
}
template<class T> search::PatternToken outOfRange(std::uint32_t o, T low, T high) {
    return token<T>(o, search::Compare::OutOfRange, low, high);
}
template<class T> search::PatternToken bitEq(std::uint32_t o, T v) { return token<T>(o, search::Compare::BitEqual, v); }
template<class T> search::PatternToken bitNotEq(std::uint32_t o, T v) { return token<T>(o, search::Compare::BitNotEqual, v); }

/**
 * Find exactly one typed group window in writable library mappings.
 * Tokens are sorted by byte offset; no duplicate/overlapping offsets are
 * allowed by Pattern validation. T is the type of the first token.
 */
template<class T>
ResultValue<Found<T>> findGroup(Library& library,
                                std::initializer_list<search::PatternToken> tokens,
                                const SearchOptions& options = SearchOptions{}) {
#ifdef __ANDROID__
    return detail::findGroupWithBackend<T>(library, tokens, options,
                                           search::detail::defaultBackend());
#else
    (void)library; (void)tokens; (void)options;
    return fail(Code::ReaderUnavailable, "safe Android reader is unavailable on this target");
#endif
}

} // namespace memory
} // namespace script
} // namespace ggtool

#endif // GGTOOL_GGSEARCH_H
