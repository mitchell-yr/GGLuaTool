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
#include <cerrno>
#include <chrono>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <fstream>
#include <initializer_list>
#include <limits>
#include <memory>
#include <optional>
#include <sstream>
#include <string>
#include <type_traits>
#include <utility>
#include <variant>
#include <vector>

#ifdef __ANDROID__
#include <fcntl.h>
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
enum class Alignment : std::uint8_t { Natural, Byte, Stride };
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

struct Limits {
    std::size_t maxHits = 4096;
    std::uint64_t maxBytes = 0;                  // 0: bounded default
    std::chrono::milliseconds deadline{0};       // 0: bounded default
};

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

struct SearchSpec {
    ValueType type = ValueType::U32;
    Condition condition;
    Alignment alignment = Alignment::Natural;
    std::uint32_t stride = 1;                    // only for Alignment::Stride
    Limits limits;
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

inline void validateAlignment(const SearchSpec& spec, Error& error) {
    if (spec.alignment == Alignment::Stride && spec.stride == 0)
        error = makeError(Code::InvalidQuery, "stride is zero");
}

} // namespace detail

namespace detail { struct SessionFactory; }

class Session {
    detail::Backend* backend_ = nullptr;
    ValueType type_ = ValueType::U32;
    std::uint64_t startedAt_ = 0;
    std::vector<Hit> hits_;
    std::vector<Region> regions_;
    SearchSummary summary_{};
    bool closed_ = true;
    bool partialOrigin_ = false;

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
    ~Session() = default;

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
    if (alignment == Alignment::Stride && stride == 0)
        return makeError(Code::InvalidQuery, "stride is zero");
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
    result.closed_ = false;
    result.summary_.regionsSelected = selected.size();
    result.summary_.generation = 1;

    const std::size_t width = typeSize(type);
    std::vector<unsigned char> buffer(kScanChunkBytes + width + 1);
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
                    hit.value = decoded;
                    hit.regionId = region.id;
                    hit.serial = result.hits_.size();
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
    result.closed_ = false;
    result.summary_.regionsSelected = selected.size();
    result.summary_.generation = 1;

    std::vector<unsigned char> buffer(kScanChunkBytes + windowBytes + 1);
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

inline void Session::clear() noexcept {
    closed_ = true;
    hits_.clear();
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
    for (const Hit& old : hits_) {
        if (cancellation.cancelled()) return makeError(Code::SearchCancelled, "search was cancelled");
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
        bytesReadRound += read.bytes;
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
    for (const Hit& old : hits_) {
        if (cancellation.cancelled()) return makeError(Code::SearchCancelled, "search was cancelled");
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
        bytesReadRound += read.bytes;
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
                              unknown ? Alignment::Natural : spec.alignment,
                              unknown ? 1 : spec.stride, limits, unknown, cancellation);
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
namespace memory {

/** Limits and candidate-start alignment used by findUnique/replaceUnique/findGroup. */
struct Options {
    search::Alignment alignment = search::Alignment::Natural;
    std::uint32_t stride = 1; // used only when alignment is Stride
    search::Limits limits{};
};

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
    Library* library_ = nullptr;
    std::uintptr_t address_ = 0;
    T value_{};
    std::uintptr_t regionStart_ = 0;
    std::uintptr_t regionEnd_ = 0;

    Found(Library& library, std::uintptr_t address, T value,
          std::uintptr_t regionStart, std::uintptr_t regionEnd)
        : library_(&library), address_(address), value_(value),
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
        return Address<U>(*library_, at.value()).read();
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
        return Address<U>(*library_, at.value()).patch(expected, next);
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
                                                   const Options& options,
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
                                                       T nextValue, const Options& options,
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
                                                  const Options& options,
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
ResultValue<Found<T>> findUnique(Library& library, T value, const Options& options = Options{}) {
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
                                     const Options& options = Options{}) {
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
                                const Options& options = Options{}) {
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
