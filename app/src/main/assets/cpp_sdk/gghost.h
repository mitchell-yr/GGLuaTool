#ifndef GGTOOL_GGHOST_H
#define GGTOOL_GGHOST_H

// GGTool host-managed search handles, ABI v1.
//
// This header is a *client* header.  It is compiled into a module (or a host
// test) and contains no search engine.  Session state lives in a single
// process-wide HostSearchManager inside libggtool_runtime.so; this header only
// encodes the documented plain-C request/response and calls the runtime.
//
// The plain-C structs below are the complete DSO boundary.  Do not put C++
// objects, allocator ownership or exceptions across it.
//
// Wiring:
//   * libggtool_runtime.so exports ggtool_host_call_v1.
//   * A module finds it at run time (see detail::resolveCall) without a link
//     dependency, without exporting a new module symbol and without changing
//     the GGTool Clang version script.
//   * The loader brackets gg_module_run_v1 with ggtool_host_scope_enter/leave
//     so the manager knows which module (path + load id) is calling.
//
// Typical use from a module (see the API doc in docs/cpp-memory-search-design.md):
//   auto handle = ggtool::host::beginKnown(space, spec);   // returns quickly
//   // return from gg_user_entry and keep handle.token() in module state / UI
//   // on a later invocation:
//   auto s = handle.summary();          // {Queued, Running, Ready, ...}
//   if (s && s.value().state == State::Ready) {
//       auto p = handle.page(s.value().generation, 0, 50);
//       auto r = handle.refineKnown(s.value().generation, condition);
//   }
//   handle.release();
//
// A handle is process memory only.  Its token must not be persisted to disk or
// to overlay preferences.  After TTL expiry, release, owner revocation or a
// process restart it is invalid.

#include "ggsearch.h"

#include <cstddef>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <string>
#include <utility>
#include <variant>
#include <vector>

#if defined(__ANDROID__) && !defined(GGHOST_BUILD_RUNTIME)
#include <dlfcn.h>
#include <link.h>
#endif

namespace ggtool {
namespace host {
namespace abi {

inline constexpr std::uint32_t kAbiVersion = 1u;

// Values intentionally mirror ggtool::script::Code and ggtool::host::Code.
enum Status : int {
    kOk = 0,
    kInvalidArgument = 10,
    kInternal = 40,
    kInvalidQuery = 60,
    kInvalidScope = 61,
    kAmbiguousModule = 62,
    kReaderUnavailable = 63,
    kSearchIoFailed = 64,
    kAllRegionsFailed = 65,
    kPartialSession = 66,
    kNoBaseline = 67,
    kStaleGeneration = 68,
    kSessionClosed = 69,
    kOutOfMemory = 70,
    kSearchCancelled = 71,
    kInvalidToken = 80,
    kForbidden = 81,
    kBusy = 82,
    kExpired = 83,
    kLimitExceeded = 84,
    kHostUnavailable = 85,
    kUnsupported = 86
};

enum Op : std::uint32_t {
    kOpBeginKnown = 1,
    kOpRefineKnown = 2,
    kOpRefineChange = 3,
    kOpSummary = 4,
    kOpPage = 5,
    kOpCancel = 6,
    kOpRelease = 7,
    kOpBeginUnknown = 8
};

enum State : std::uint32_t {
    kStateQueued = 1,
    kStateRunning = 2,
    kStateReady = 3,
    kStateFailed = 4,
    kStateCancelled = 5,
    kStateExpired = 6,
    kStateReleased = 7
};

enum SpaceKind : std::uint32_t {
    kSpaceModuleNamed = 1,
    kSpaceProcessMask = 2,
    kSpaceAddresses = 3
};

// A Value is carried as its exact type tag plus its little-endian bit pattern.
// Floating-point values are bit-exact (NaN payloads survive); integers are two's
// complement in the low bytes.  type is the ValueType index 0..9 (I8..F64).
struct Value {
    std::uint32_t type;
    std::uint32_t reserved;
    std::uint64_t bits;
};

struct Condition {
    std::uint32_t compare;
    std::uint32_t has_second;
    Value first;
    Value second;
};

struct ChangeCondition {
    std::uint32_t kind;
    std::uint32_t has_first;
    std::uint32_t has_second;
    std::uint32_t reserved;
    Value first;
    Value second;
};

struct Spec {
    std::uint32_t value_type;
    std::uint32_t alignment;
    std::uint32_t stride;
    std::uint32_t reserved;
    Condition condition;
    std::uint64_t max_hits;
    std::uint64_t max_bytes;
    std::uint64_t deadline_ms;
};

struct Range {
    std::uint64_t begin;
    std::uint64_t end;
};

// Strings are (pointer, length) and need not be NUL-terminated.  Range arrays
// may be null when their count is zero.  All pointers are only read during the
// synchronous ggtool_host_call_v1() that carries this struct.
struct Space {
    std::uint32_t kind;
    std::uint32_t include_read_only;
    const char *module_name;
    std::uint32_t module_name_length;
    std::uint32_t mask;
    std::uint32_t exclude_mask;
    std::uint32_t reserved0;
    const Range *ranges;
    std::uint32_t range_count;
    std::uint32_t reserved1;
    const Range *exclude_ranges;
    std::uint32_t exclude_range_count;
    std::uint32_t reserved2;
};

struct Summary {
    std::uint64_t current_count;
    std::uint64_t regions_selected;
    std::uint64_t regions_scanned;
    std::uint64_t regions_skipped;
    std::uint64_t bytes_read;
    std::uint64_t read_errors;
    std::uint64_t removed_unreadable;
    std::uint64_t removed_mismatch;
    std::uint64_t elapsed_micros;
    std::uint32_t stop_reason;
    std::uint32_t completeness;
    std::uint32_t more_matches;
    std::uint32_t generation;
    std::uint32_t reserved[4];
};

struct Hit {
    std::uint64_t address;
    std::uint64_t serial;
    std::uint64_t value_bits;
    std::uint64_t previous_bits;
    std::uint32_t value_type;
    std::uint32_t region_id;
    std::uint32_t has_previous;
    std::uint32_t reserved;
};

struct Request {
    std::uint32_t struct_size;
    std::uint32_t abi_version;
    std::uint32_t op;
    std::uint32_t generation;   // expected committed generation: refine/page
    std::uint64_t token;        // 0 only for begin
    std::uint64_t offset;       // page offset
    std::uint32_t count;        // page element count
    std::uint32_t policy;       // RefinePolicy for refine ops
    const Spec *spec;
    const Space *space;
    const Condition *condition;
    const ChangeCondition *change;
    Hit *hits;                  // caller-provided page output buffer
    std::uint32_t hit_capacity;
    std::uint32_t reserved0;
};

struct Response {
    std::uint32_t struct_size;
    std::uint32_t abi_version;
    std::int32_t status;        // Status of this call
    std::uint32_t state;        // State after/at this call
    std::uint32_t error_code;   // last asynchronous operation error, 0 = none
    std::uint32_t reserved0;
    std::uint64_t token;
    std::uint32_t generation;   // committed generation (0 if nothing committed)
    std::uint32_t page_offset;
    std::uint32_t page_total;
    std::uint32_t page_generation;
    std::uint32_t hit_count;
    std::uint32_t reserved1;
    Summary summary;            // last committed summary (zeros if none)
    char message[192];          // status error or last async error text
};

using CallFn = int (*)(const Request *, Response *);

} // namespace abi
} // namespace host
} // namespace ggtool

extern "C" int ggtool_host_call_v1(const ggtool::host::abi::Request *request,
                                   ggtool::host::abi::Response *response);

#ifdef __cplusplus
namespace ggtool {
namespace host {

inline constexpr int kHostApiVersion = 1;

enum class Code : int {
    Ok = 0,
    InvalidArgument = 10,
    Internal = 40,
    InvalidQuery = 60,
    InvalidScope = 61,
    AmbiguousModule = 62,
    ReaderUnavailable = 63,
    SearchIoFailed = 64,
    AllRegionsFailed = 65,
    PartialSession = 66,
    NoBaseline = 67,
    StaleGeneration = 68,
    SessionClosed = 69,
    OutOfMemory = 70,
    SearchCancelled = 71,
    InvalidToken = 80,
    Forbidden = 81,
    Busy = 82,
    Expired = 83,
    LimitExceeded = 84,
    HostUnavailable = 85,
    Unsupported = 86
};

enum class State : std::uint32_t {
    Queued = 1, Running = 2, Ready = 3, Failed = 4, Cancelled = 5, Expired = 6, Released = 7
};

struct Error {
    Code code = Code::Internal;
    std::string message;
};

inline Error fail(Code code, std::string message) {
    return Error{code, std::move(message)};
}

template<class T>
class [[nodiscard]] ResultValue {
    std::variant<T, Error> data_;
public:
    ResultValue(T value) : data_(std::in_place_index<0>, std::move(value)) {}
    ResultValue(Error error) : data_(std::in_place_index<1>, std::move(error)) {}
    explicit operator bool() const noexcept { return data_.index() == 0; }
    T &value() & { return std::get<0>(data_); }
    const T &value() const & { return std::get<0>(data_); }
    T &&value() && { return std::get<0>(std::move(data_)); }
    const Error &error() const & { return std::get<1>(data_); }
    Error &&error() && { return std::get<1>(std::move(data_)); }
};

// A serializable description of the M1 SearchSpace constructors.  The manager
// resolves it on its worker so the module invocation does no maps I/O.
struct SpaceSpec {
    enum class Kind : std::uint32_t { ModuleNamed = 1, ProcessMask = 2, Addresses = 3 };

    Kind kind = Kind::ModuleNamed;
    std::string module;
    std::uint32_t mask = 0;
    std::vector<search::AddressRange> ranges;
    bool includeReadOnly = false;
    std::uint32_t excludeMask = 0;
    std::vector<search::AddressRange> excludeRanges;

    static SpaceSpec moduleNamed(std::string name) {
        SpaceSpec space;
        space.kind = Kind::ModuleNamed;
        space.module = std::move(name);
        return space;
    }
    static SpaceSpec process(std::uint32_t regionMask) {
        SpaceSpec space;
        space.kind = Kind::ProcessMask;
        space.mask = regionMask;
        return space;
    }
    static SpaceSpec addresses(std::vector<search::AddressRange> addressRanges) {
        SpaceSpec space;
        space.kind = Kind::Addresses;
        space.ranges = std::move(addressRanges);
        return space;
    }
    SpaceSpec &includeReadOnlyRegions(bool enabled = true) {
        includeReadOnly = enabled;
        return *this;
    }
    SpaceSpec &excludeMaskRegions(std::uint32_t regionMask) {
        excludeMask = regionMask;
        return *this;
    }
    SpaceSpec &excludeAddressRange(std::uintptr_t begin, std::uintptr_t end) {
        excludeRanges.push_back(search::AddressRange{begin, end});
        return *this;
    }
};

// State of the handle plus the last committed M1 summary and any asynchronous
// operation error.  `generation` is the generation a page/refine must present.
struct Summary {
    State state = State::Queued;
    Code errorCode = Code::Ok;
    std::string error;
    std::uint32_t generation = 0;
    search::SearchSummary search{};
};

struct Page {
    std::uint32_t generation = 0;
    std::size_t offset = 0;
    std::size_t total = 0;
    std::vector<search::Hit> hits;
};

namespace detail {

inline std::uint64_t valueBits(const search::Value &value) noexcept {
    std::uint64_t bits = 0;
    switch (value.index()) {
        case 0: { auto v = std::get<0>(value); std::memcpy(&bits, &v, 1); break; }
        case 1: { auto v = std::get<1>(value); std::memcpy(&bits, &v, 1); break; }
        case 2: { auto v = std::get<2>(value); std::memcpy(&bits, &v, 2); break; }
        case 3: { auto v = std::get<3>(value); std::memcpy(&bits, &v, 2); break; }
        case 4: { auto v = std::get<4>(value); std::memcpy(&bits, &v, 4); break; }
        case 5: { auto v = std::get<5>(value); std::memcpy(&bits, &v, 4); break; }
        case 6: { auto v = std::get<6>(value); std::memcpy(&bits, &v, 8); break; }
        case 7: { auto v = std::get<7>(value); std::memcpy(&bits, &v, 8); break; }
        case 8: { auto v = std::get<8>(value); std::memcpy(&bits, &v, 4); break; }
        case 9: { auto v = std::get<9>(value); std::memcpy(&bits, &v, 8); break; }
        default: break;
    }
    return bits;
}

inline search::Value valueFromBits(std::uint32_t type, std::uint64_t bits) {
    switch (type) {
        case 0: { std::int8_t v; std::memcpy(&v, &bits, 1); return search::Value(v); }
        case 1: { std::uint8_t v; std::memcpy(&v, &bits, 1); return search::Value(v); }
        case 2: { std::int16_t v; std::memcpy(&v, &bits, 2); return search::Value(v); }
        case 3: { std::uint16_t v; std::memcpy(&v, &bits, 2); return search::Value(v); }
        case 4: { std::int32_t v; std::memcpy(&v, &bits, 4); return search::Value(v); }
        case 5: { std::uint32_t v; std::memcpy(&v, &bits, 4); return search::Value(v); }
        case 6: { std::int64_t v; std::memcpy(&v, &bits, 8); return search::Value(v); }
        case 7: { std::uint64_t v; std::memcpy(&v, &bits, 8); return search::Value(v); }
        case 8: { float v; std::memcpy(&v, &bits, 4); return search::Value(v); }
        case 9: { double v; std::memcpy(&v, &bits, 8); return search::Value(v); }
        default: break;
    }
    return search::Value(std::int8_t(0));
}

inline abi::Value encodeValue(const search::Value &value) noexcept {
    abi::Value out{};
    out.type = static_cast<std::uint32_t>(value.index());
    out.bits = valueBits(value);
    return out;
}

inline abi::Condition encodeCondition(const search::Condition &condition) noexcept {
    abi::Condition out{};
    out.compare = static_cast<std::uint32_t>(condition.compare);
    out.first = encodeValue(condition.first);
    out.has_second = condition.second.has_value() ? 1u : 0u;
    if (condition.second) out.second = encodeValue(*condition.second);
    return out;
}

inline abi::ChangeCondition encodeChange(const search::ChangeCondition &condition) noexcept {
    abi::ChangeCondition out{};
    out.kind = static_cast<std::uint32_t>(condition.kind);
    out.has_first = condition.first.has_value() ? 1u : 0u;
    out.has_second = condition.second.has_value() ? 1u : 0u;
    if (condition.first) out.first = encodeValue(*condition.first);
    if (condition.second) out.second = encodeValue(*condition.second);
    return out;
}

inline abi::Spec encodeSpec(const search::SearchSpec &spec) noexcept {
    abi::Spec out{};
    out.value_type = static_cast<std::uint32_t>(spec.type);
    out.alignment = static_cast<std::uint32_t>(spec.alignment);
    out.stride = spec.stride;
    out.condition = encodeCondition(spec.condition);
    out.max_hits = static_cast<std::uint64_t>(spec.limits.maxHits);
    out.max_bytes = static_cast<std::uint64_t>(spec.limits.maxBytes);
    out.deadline_ms = static_cast<std::uint64_t>(spec.limits.deadline.count());
    return out;
}

inline std::vector<abi::Range> encodeRanges(const std::vector<search::AddressRange> &ranges) {
    std::vector<abi::Range> out;
    out.reserve(ranges.size());
    for (const auto &range : ranges)
        out.push_back(abi::Range{static_cast<std::uint64_t>(range.begin),
                                 static_cast<std::uint64_t>(range.end)});
    return out;
}

inline search::SearchSummary decodeSearchSummary(const abi::Summary &in) noexcept {
    search::SearchSummary out{};
    out.currentCount = static_cast<std::size_t>(in.current_count);
    out.regionsSelected = static_cast<std::size_t>(in.regions_selected);
    out.regionsScanned = static_cast<std::size_t>(in.regions_scanned);
    out.regionsSkipped = static_cast<std::size_t>(in.regions_skipped);
    out.bytesRead = in.bytes_read;
    out.readErrors = static_cast<std::size_t>(in.read_errors);
    out.removedUnreadable = static_cast<std::size_t>(in.removed_unreadable);
    out.removedMismatch = static_cast<std::size_t>(in.removed_mismatch);
    out.elapsedMicros = in.elapsed_micros;
    out.stopReason = static_cast<search::StopReason>(in.stop_reason);
    out.completeness = static_cast<search::Completeness>(in.completeness);
    out.moreMatches = static_cast<search::MoreMatches>(in.more_matches);
    out.generation = in.generation;
    return out;
}

inline search::Hit decodeHit(const abi::Hit &in) {
    search::Hit out;
    out.address = static_cast<std::uintptr_t>(in.address);
    out.serial = in.serial;
    out.type = static_cast<search::ValueType>(in.value_type);
    out.value = valueFromBits(in.value_type, in.value_bits);
    if (in.has_previous) out.previousValue = valueFromBits(in.value_type, in.previous_bits);
    out.regionId = in.region_id;
    return out;
}

#if defined(GGHOST_HOST_TEST_CLIENT)
inline abi::CallFn resolveCall() { return &ggtool_host_call_v1; }
#elif defined(__ANDROID__) && !defined(GGHOST_BUILD_RUNTIME)
inline abi::CallFn resolveCall() {
    static abi::CallFn cached = []() -> abi::CallFn {
        std::string path;
        dl_iterate_phdr([](dl_phdr_info *info, std::size_t, void *data) -> int {
            const char *name = info->dlpi_name;
            if (!name || !*name) return 0;
            const char *slash = std::strrchr(name, '/');
            const char *base = slash ? slash + 1 : name;
            if (std::strcmp(base, "libggtool_runtime.so") != 0) return 0;
            *static_cast<std::string *>(data) = name;
            return 1;
        }, &path);
        if (path.empty()) return nullptr;
        // The runtime loaded us and lives in the same linker namespace.  Ask
        // the linker for its handle instead of relying on RTLD_DEFAULT or on
        // an extra DT_NEEDED dependency.
        void *handle = dlopen(path.c_str(), RTLD_NOW | RTLD_NOLOAD);
        if (!handle) return nullptr;
        void *symbol = dlsym(handle, "ggtool_host_call_v1");
        abi::CallFn fn = nullptr;
        std::memcpy(&fn, &symbol, sizeof(fn));
        return fn;
    }();
    return cached;
}
#else
inline abi::CallFn resolveCall() { return nullptr; }
#endif

inline std::string responseMessage(const abi::Response &response) {
    char text[sizeof(response.message) + 1];
    std::memcpy(text, response.message, sizeof(response.message));
    text[sizeof(response.message)] = '\0';
    return std::string(text);
}

inline Error responseError(const abi::Response &response) {
    return Error{static_cast<Code>(response.status), responseMessage(response)};
}

inline void invoke(abi::Request &request, abi::Response &response) {
    std::memset(&response, 0, sizeof(response));
    response.struct_size = sizeof(abi::Response);
    response.abi_version = abi::kAbiVersion;
    request.struct_size = sizeof(abi::Request);
    request.abi_version = abi::kAbiVersion;
    const abi::CallFn fn = resolveCall();
    if (!fn) {
        response.status = abi::kHostUnavailable;
        std::snprintf(response.message, sizeof(response.message),
                      "GGTool host search runtime is not loaded");
        return;
    }
    response.status = fn(&request, &response);
    response.message[sizeof(response.message) - 1] = '\0';
}

inline Summary decodeSummary(const abi::Response &response) {
    Summary out;
    out.state = static_cast<State>(response.state);
    out.errorCode = static_cast<Code>(response.error_code);
    out.error = responseMessage(response);
    out.generation = response.generation;
    out.search = decodeSearchSummary(response.summary);
    return out;
}

} // namespace detail

class Handle {
    std::uint64_t token_ = 0;
public:
    Handle() = default;
    explicit Handle(std::uint64_t token) : token_(token) {}
    std::uint64_t token() const noexcept { return token_; }
    explicit operator bool() const noexcept { return token_ != 0; }

    ResultValue<Summary> summary() const {
        abi::Request request{};
        request.op = abi::kOpSummary;
        request.token = token_;
        abi::Response response{};
        detail::invoke(request, response);
        if (response.status != abi::kOk) return detail::responseError(response);
        return detail::decodeSummary(response);
    }

    ResultValue<Summary> cancel() const {
        abi::Request request{};
        request.op = abi::kOpCancel;
        request.token = token_;
        abi::Response response{};
        detail::invoke(request, response);
        if (response.status != abi::kOk) return detail::responseError(response);
        return detail::decodeSummary(response);
    }

    ResultValue<Summary> release() const {
        abi::Request request{};
        request.op = abi::kOpRelease;
        request.token = token_;
        abi::Response response{};
        detail::invoke(request, response);
        if (response.status != abi::kOk) return detail::responseError(response);
        return detail::decodeSummary(response);
    }

    ResultValue<Summary> refineKnown(std::uint32_t expectedGeneration,
                                     const search::Condition &condition,
                                     search::RefinePolicy policy = search::RefinePolicy::CompleteOnly) const {
        abi::Condition encoded = detail::encodeCondition(condition);
        abi::Request request{};
        request.op = abi::kOpRefineKnown;
        request.token = token_;
        request.generation = expectedGeneration;
        request.policy = static_cast<std::uint32_t>(policy);
        request.condition = &encoded;
        abi::Response response{};
        detail::invoke(request, response);
        if (response.status != abi::kOk) return detail::responseError(response);
        return detail::decodeSummary(response);
    }

    ResultValue<Summary> refineChange(std::uint32_t expectedGeneration,
                                      const search::ChangeCondition &condition,
                                      search::RefinePolicy policy = search::RefinePolicy::CompleteOnly) const {
        abi::ChangeCondition encoded = detail::encodeChange(condition);
        abi::Request request{};
        request.op = abi::kOpRefineChange;
        request.token = token_;
        request.generation = expectedGeneration;
        request.policy = static_cast<std::uint32_t>(policy);
        request.change = &encoded;
        abi::Response response{};
        detail::invoke(request, response);
        if (response.status != abi::kOk) return detail::responseError(response);
        return detail::decodeSummary(response);
    }

    ResultValue<Page> page(std::uint32_t expectedGeneration, std::size_t offset,
                           std::size_t count) const {
        if (count > search::kMaxPageSize)
            return fail(Code::InvalidQuery, "page size exceeds hard limit");
        std::vector<abi::Hit> buffer(count);
        abi::Request request{};
        request.op = abi::kOpPage;
        request.token = token_;
        request.generation = expectedGeneration;
        request.offset = static_cast<std::uint64_t>(offset);
        request.count = static_cast<std::uint32_t>(count);
        request.hits = count ? buffer.data() : nullptr;
        request.hit_capacity = static_cast<std::uint32_t>(count);
        abi::Response response{};
        detail::invoke(request, response);
        if (response.status != abi::kOk) return detail::responseError(response);
        Page out;
        out.generation = response.page_generation;
        out.offset = static_cast<std::size_t>(response.page_offset);
        out.total = static_cast<std::size_t>(response.page_total);
        const std::size_t copied = std::min<std::size_t>(response.hit_count, buffer.size());
        out.hits.reserve(copied);
        for (std::size_t i = 0; i < copied; ++i) out.hits.push_back(detail::decodeHit(buffer[i]));
        return out;
    }
};

namespace detail {

inline ResultValue<Handle> beginRequest(std::uint32_t op, const SpaceSpec &spaceSpec,
                                        const search::SearchSpec &spec) {
    abi::Spec encodedSpec = encodeSpec(spec);
    std::vector<abi::Range> ranges = encodeRanges(spaceSpec.ranges);
    std::vector<abi::Range> exclude = encodeRanges(spaceSpec.excludeRanges);
    abi::Space encodedSpace{};
    encodedSpace.kind = static_cast<std::uint32_t>(spaceSpec.kind);
    encodedSpace.include_read_only = spaceSpec.includeReadOnly ? 1u : 0u;
    encodedSpace.module_name = spaceSpec.module.empty() ? nullptr : spaceSpec.module.data();
    encodedSpace.module_name_length = static_cast<std::uint32_t>(spaceSpec.module.size());
    encodedSpace.mask = spaceSpec.mask;
    encodedSpace.exclude_mask = spaceSpec.excludeMask;
    encodedSpace.ranges = ranges.empty() ? nullptr : ranges.data();
    encodedSpace.range_count = static_cast<std::uint32_t>(ranges.size());
    encodedSpace.exclude_ranges = exclude.empty() ? nullptr : exclude.data();
    encodedSpace.exclude_range_count = static_cast<std::uint32_t>(exclude.size());

    abi::Request request{};
    request.op = op;
    request.spec = &encodedSpec;
    request.space = &encodedSpace;
    abi::Response response{};
    invoke(request, response);
    if (response.status != abi::kOk) return responseError(response);
    if (response.token == 0) return fail(Code::Internal, "host returned an empty handle token");
    return Handle(response.token);
}

} // namespace detail

// Starts a known-value search asynchronously.  The call returns as soon as the
// handle is admitted (token, no committed generation yet); maps/region work and
// scanning run on the runtime worker.  Poll Handle::summary().
inline ResultValue<Handle> beginKnown(const SpaceSpec &spaceSpec, const search::SearchSpec &spec) {
    return detail::beginRequest(abi::kOpBeginKnown, spaceSpec, spec);
}

// M4: starts an unknown-value baseline asynchronously.  Every aligned position
// is recorded, then Handle::refineChange(ChangeCondition) filters relative to
// the previous generation (Unchanged/Changed/Increased/Decreased/deltas).
// Only Natural and Byte alignment are accepted; limits are mandatory host-bounded
// values (0 selects the M1 default).  A Partial baseline stays Partial and is
// refused by refineChange unless RefinePolicy::AllowPartialReadOnly is passed.
inline ResultValue<Handle> beginUnknown(const SpaceSpec &spaceSpec, search::ValueType type,
                                       search::Alignment alignment, const search::Limits &limits) {
    search::SearchSpec spec;
    spec.type = type;
    spec.alignment = alignment;
    spec.limits = limits;
    return detail::beginRequest(abi::kOpBeginUnknown, spaceSpec, spec);
}

} // namespace host
} // namespace ggtool

namespace ggtool {
namespace script {
namespace host = ::ggtool::host;
} // namespace script
} // namespace ggtool

#endif // __cplusplus

#endif // GGTOOL_GGHOST_H
