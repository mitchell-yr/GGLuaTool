#ifndef GGTOOL_SCRIPT_H
#define GGTOOL_SCRIPT_H

// C++17 authoring helpers. Only the generated global entry crosses into the wrapper.
#include "ggui.h"
#ifdef __ANDROID__
#include "ggmemory.h"
#endif
#include <charconv>
#include <cstddef>
#include <cstdint>
#include <limits>
#include <string>
#include <system_error>
#include <type_traits>
#include <utility>
#include <variant>
#include <vector>

namespace ggtool::script {

inline constexpr int kApiVersion = 2;
using u32 = std::uint32_t;
using u64 = std::uint64_t;

enum class Stage { Input, Parameter, Locate, Read, Write, Verify, Internal, Refused };
enum class Code : int {
    InvalidInput = 10, Missing = 11, Empty = 12, InvalidInteger = 13, Trailing = 14, Range = 15,
    NotFound = 20, NoCandidate = 21, Multiple = 22, Truncated = 23, InvalidOffset = 24,
    ReadFailed = 30, UnexpectedValue = 31, WriteFailed = 32, VerifyFailed = 33, Mismatch = 34,
    Internal = 40, Refused = 50,
    InvalidQuery = 60, InvalidScope = 61, AmbiguousModule = 62, ReaderUnavailable = 63,
    SearchIoFailed = 64, AllRegionsFailed = 65, PartialSession = 66, NoBaseline = 67,
    StaleGeneration = 68, SessionClosed = 69, OutOfMemory = 70, SearchCancelled = 71
};

struct Error {
    Code code;
    Stage stage;
    std::string message;
};

inline Error fail(Code code, std::string message) {
    Stage stage;
    switch (code) {
        case Code::InvalidInput: stage = Stage::Input; break;
        case Code::Missing: case Code::Empty: case Code::InvalidInteger:
        case Code::Trailing: case Code::Range: stage = Stage::Parameter; break;
        case Code::NotFound: case Code::NoCandidate: case Code::Multiple:
        case Code::Truncated: case Code::InvalidOffset: stage = Stage::Locate; break;
        case Code::ReadFailed: case Code::UnexpectedValue: stage = Stage::Read; break;
        case Code::WriteFailed: stage = Stage::Write; break;
        case Code::VerifyFailed: case Code::Mismatch: stage = Stage::Verify; break;
        case Code::Refused: stage = Stage::Refused; break;
        case Code::InvalidQuery: stage = Stage::Parameter; break;
        case Code::InvalidScope: case Code::AmbiguousModule: stage = Stage::Locate; break;
        case Code::ReaderUnavailable: case Code::SearchIoFailed:
        case Code::AllRegionsFailed: stage = Stage::Read; break;
        case Code::PartialSession: case Code::NoBaseline: stage = Stage::Refused; break;
        case Code::StaleGeneration: case Code::SessionClosed:
        case Code::OutOfMemory: case Code::SearchCancelled: stage = Stage::Refused; break;
        default: stage = Stage::Internal; break;
    }
    return {code, stage, std::move(message)};
}

template<class T>
class [[nodiscard]] ResultValue {
    std::variant<T, Error> data_;
public:
    ResultValue(T value) : data_(std::in_place_index<0>, std::move(value)) {}
    ResultValue(Error error) : data_(std::in_place_index<1>, std::move(error)) {}
    explicit operator bool() const noexcept { return data_.index() == 0; }
    T& value() & { return std::get<0>(data_); }
    const T& value() const & { return std::get<0>(data_); }
    T&& value() && { return std::get<0>(std::move(data_)); }
    const Error& error() const & { return std::get<1>(data_); }
    Error&& error() && { return std::get<1>(std::move(data_)); }
};

using Result = ResultValue<std::string>;
inline Result ok(std::string message = "ok") { return message; }

class Context {
    ui::Input input_;
public:
    explicit Context(const std::string& raw) : input_(raw) {}
    bool valid() const {
        return input_.valid() && (input_.legacy() ||
            (input_.id().empty() == input_.event().empty() &&
             (!input_.event().empty() || input_.value().empty())));
    }
    bool legacy() const { return input_.legacy(); }
    bool isTick() const { return valid() && !legacy() && input_.event().empty(); }
    bool has(const std::string& id) const { return valid() && input_.has(id); }
    const std::string& page() const { return input_.page(); }
    const std::string& event() const { return input_.event(); }
    const std::string& id() const { return input_.id(); }
    const std::string& value() const { return input_.value(); }
    long long sequence() const { return input_.sequence(); }
    bool from(const std::string& id) const { return valid() && input_.changed(id); }
    bool eventIs(const std::string& name) const { return valid() && input_.triggered(name); }
    bool on(const std::string& id, const std::string& name) const {
        return from(id) && input_.event() == name;
    }
    std::string text(const std::string& id, const std::string& fallback = "") const {
        return valid() ? input_.text(id, fallback) : fallback;
    }
    // Overlay switches and checkboxes send canonical string values.
    bool boolean(const std::string& id, bool fallback = false) const {
        const auto raw = text(id);
        if (raw == "true") return true;
        if (raw == "false") return false;
        return fallback;
    }
    ResultValue<int> requireInt(const std::string& id, int low, int high) const {
        if (!valid()) return fail(Code::InvalidInput, "invalid UI");
        if (low > high) return fail(Code::Internal, "invalid bounds");
        const auto it = input_.values().find(id);
        if (it == input_.values().end()) return fail(Code::Missing, id + " missing");
        const auto& raw = it->second;
        if (raw.empty()) return fail(Code::Empty, id + " empty");
        int n = 0;
        const auto end = raw.data() + raw.size();
        const auto parsed = std::from_chars(raw.data(), end, n, 10);
        if (parsed.ec == std::errc::invalid_argument) return fail(Code::InvalidInteger, id + " invalid");
        if (parsed.ptr != end) return fail(Code::Trailing, id + " trailing");
        if (parsed.ec != std::errc{} || n < low || n > high)
            return fail(Code::Range, id + " out of range");
        return n;
    }
};

namespace detail {

struct Region {
    std::uintptr_t start = 0;
    std::uintptr_t end = 0;
    std::string permissions;
    std::string path;
    std::uintptr_t fileOffset = 0;
    std::uint64_t inode = 0;
};

struct Module {
    std::string name;
    std::string path;
    std::uintptr_t base = 0;
    std::uintptr_t end = 0;
    std::vector<Region> regions;
    bool valid() const { return base != 0 && !regions.empty(); }
};

// Advanced/test seam. Production modules use processBackend(); tests may pass
// an isolated Backend to Library::find without changing global state.
class Backend {
public:
    virtual ~Backend() = default;
    virtual bool findModule(const std::string& name, Module& result, std::string& error) = 0;
    virtual std::uintptr_t resolveExport(const Module& module, const char* symbol,
                                         std::string& error) = 0;
    virtual bool read(std::uintptr_t address, void* output, std::size_t size,
                      std::string& error) = 0;
    virtual bool write(std::uintptr_t address, const void* input, std::size_t size,
                       std::string& error) = 0;
    virtual bool scanU32(const Module& module, u32 value,
                         std::vector<std::uintptr_t>& matches, std::size_t limit,
                         bool writableOnly, std::string& error) = 0;
};

inline bool addOffset(std::uintptr_t base, std::uintptr_t offset,
                      std::uintptr_t& result) {
    if (offset > std::numeric_limits<std::uintptr_t>::max() - base) return false;
    result = base + offset;
    return true;
}

#ifdef __ANDROID__
class ProcessBackend final : public Backend {
    static ggtool::memory::Module unwrap(const Module& input) {
        ggtool::memory::Module result;
        result.name = input.name;
        result.path = input.path;
        result.base = input.base;
        result.end = input.end;
        for (const auto& region : input.regions) {
            ggtool::memory::Region item;
            item.start = region.start;
            item.end = region.end;
            item.permissions = region.permissions;
            item.path = region.path;
            item.fileOffset = region.fileOffset;
            item.inode = region.inode;
            result.regions.push_back(std::move(item));
        }
        return result;
    }
public:
    bool findModule(const std::string& name, Module& result,
                    std::string& error) override {
        ggtool::memory::Module found;
        if (!ggtool::memory::findModule(name, found)) {
            error = ggtool::memory::lastError();
            return false;
        }
        result = Module();
        result.name = found.name;
        result.path = found.path;
        result.base = found.base;
        result.end = found.end;
        for (const auto& region : found.regions) {
            result.regions.push_back({region.start, region.end,
                                      region.permissions, region.path,
                                      region.fileOffset, region.inode});
        }
        if (!result.valid()) {
            error = "invalid module mappings";
            return false;
        }
        return true;
    }

    std::uintptr_t resolveExport(const Module& module, const char* symbol,
                                 std::string& error) override {
        const auto address = ggtool::memory::resolveExport(module.name, symbol);
        if (!address) error = ggtool::memory::lastError();
        return address;
    }

    bool read(std::uintptr_t address, void* output, std::size_t size,
              std::string& error) override {
        if (ggtool::memory::readMemory(address, output, size)) return true;
        error = ggtool::memory::lastError();
        return false;
    }

    bool write(std::uintptr_t address, const void* input, std::size_t size,
               std::string& error) override {
        if (ggtool::memory::writeMemory(address, input, size)) return true;
        error = ggtool::memory::lastError();
        return false;
    }

    bool scanU32(const Module& module, u32 value,
                 std::vector<std::uintptr_t>& matches, std::size_t limit,
                 bool writableOnly, std::string& error) override {
        auto native = unwrap(module);
        if (ggtool::memory::scanValue32(native, value, matches, limit, writableOnly))
            return true;
        error = ggtool::memory::lastError();
        return false;
    }
};

inline Backend& processBackend() {
    static ProcessBackend backend;
    return backend;
}
#endif

} // namespace detail

template<class T>
struct Change {
    T before;
    T after;
    std::uintptr_t address;
};

class Library;

template<class T>
class Address {
    static_assert(std::is_trivially_copyable<T>::value && !std::is_const<T>::value,
                  "Address requires a non-const trivially copyable type");
    Library* library_;
    std::uintptr_t address_;

    ResultValue<Change<T>> update(const T* expected, T next) const;
public:
    // Advanced escape hatch. The address is still checked by the memory backend.
    Address(Library& library, std::uintptr_t address)
        : library_(&library), address_(address) {}

    std::uintptr_t raw() const { return address_; }
    ResultValue<Address<T>> offset(std::uintptr_t bytes) const {
        std::uintptr_t result = 0;
        if (!detail::addOffset(address_, bytes, result))
            return fail(Code::InvalidOffset, "address overflow");
        return Address<T>(*library_, result);
    }
    ResultValue<T> read() const;

    // Read a pointer-sized word and return its target. Layer is diagnostic only;
    // no address or pointer result is cached between entry invocations.
    template<class U = T>
    ResultValue<Address<std::uintptr_t>> readPointer(std::size_t layer = 0) const {
        static_assert(std::is_same<U, std::uintptr_t>::value,
                      "readPointer requires Address<std::uintptr_t>");
        auto result = read();
        if (!result) return fail(Code::ReadFailed, "pointer layer "
            + std::to_string(layer) + ": " + result.error().message);
        const auto target = std::move(result).value();
        if (target == 0) return fail(Code::NotFound,
            "null pointer at layer " + std::to_string(layer));
        return Address<std::uintptr_t>(*library_, target);
    }

    template<class U>
    Address<U> as() const { return Address<U>(*library_, address_); }

    ResultValue<Change<T>> patch(T expected, T next) const { return update(&expected, next); }
    ResultValue<Change<T>> writeVerified(T next) const { return update(nullptr, next); }
};

struct U32Neighbor {
    std::int32_t dwordOffset;
    u32 value;
};

struct U32SearchResult {
    Address<u32> target;
    std::size_t initialCandidates;
    std::size_t improvedCandidates;
};

inline ResultValue<U32SearchResult> findUniqueU32AtOffsets(
        Library& library, u32 value, const std::vector<U32Neighbor>& constraints,
        std::size_t limit, bool writableOnly);

class Library {
    detail::Backend* backend_;
    detail::Module module_;
    Library(detail::Backend& backend, detail::Module module)
        : backend_(&backend), module_(std::move(module)) {}
public:
    static ResultValue<Library> find(detail::Backend& backend, const std::string& name) {
        detail::Module module;
        std::string error;
        if (!backend.findModule(name, module, error) || !module.valid())
            return fail(Code::NotFound, error.empty() ? "module not loaded: " + name : error);
        return Library(backend, std::move(module));
    }

#ifdef __ANDROID__
    static ResultValue<Library> find(const std::string& name) {
        return find(detail::processBackend(), name);
    }
#endif

    const std::string& name() const { return module_.name; }
    const std::string& path() const { return module_.path; }
    std::uintptr_t base() const { return module_.base; }
    detail::Backend& backend() const { return *backend_; }
    const detail::Module& module() const { return module_; }

    template<class T>
    ResultValue<Address<T>> address(std::uintptr_t bytes) & {
        std::uintptr_t result = 0;
        if (!detail::addOffset(module_.base, bytes, result))
            return fail(Code::InvalidOffset, "module address overflow");
        return Address<T>(*this, result);
    }

    template<class T>
    ResultValue<Address<T>> symbol(const char* name) & {
        std::string error;
        const auto address = backend_->resolveExport(module_, name, error);
        if (!address) return fail(Code::NotFound,
            error.empty() ? std::string("symbol not found: ") + (name ? name : "") : error);
        return Address<T>(*this, address);
    }
};

template<class T>
ResultValue<T> Address<T>::read() const {
    T value{};
    std::string error;
    if (!library_->backend().read(address_, &value, sizeof(T), error))
        return fail(Code::ReadFailed, error.empty() ? "memory read failed" : error);
    return value;
}

template<class T>
ResultValue<Change<T>> Address<T>::update(const T* expected, T next) const {
    auto beforeResult = read();
    if (!beforeResult) return std::move(beforeResult).error();
    const T before = std::move(beforeResult).value();
    if (expected && before != *expected)
        return fail(Code::UnexpectedValue, "unexpected old value");
    std::string error;
    if (!library_->backend().write(address_, &next, sizeof(T), error)) {
        if (error.empty()) error = "memory write failed";
        if (error.find("value may have changed") == std::string::npos)
            error += "; value may have changed";
        return fail(Code::WriteFailed, std::move(error));
    }
    T after{};
    error.clear();
    if (!library_->backend().read(address_, &after, sizeof(T), error))
        return fail(Code::VerifyFailed,
            (error.empty() ? "read-back failed" : error) + std::string("; value may have changed"));
    if (after != next)
        return fail(Code::Mismatch, "read-back mismatch; value may have changed");
    return Change<T>{before, after, address_};
}

inline ResultValue<Address<u32>> findUniqueU32(
        Library& library, u32 value, const std::vector<u32>& adjacent,
        std::size_t limit, bool writableOnly = true) {
    std::vector<U32Neighbor> constraints;
    constraints.reserve(adjacent.size());
    for (std::size_t index = 0; index < adjacent.size(); ++index) {
        if (index >= static_cast<std::size_t>(std::numeric_limits<std::int32_t>::max()))
            return fail(Code::InvalidOffset, "neighbor offset too large");
        constraints.push_back({static_cast<std::int32_t>(index + 1), adjacent[index]});
    }
    auto detailed = findUniqueU32AtOffsets(library, value, constraints, limit, writableOnly);
    if (!detailed) return detailed.error();
    return std::move(detailed).value().target;
}

inline ResultValue<U32SearchResult> findUniqueU32AtOffsets(
        Library& library, u32 value, const std::vector<U32Neighbor>& constraints,
        std::size_t limit, bool writableOnly) {
    if (limit == 0) return fail(Code::Range, "candidate limit is zero");
    for (const auto& constraint : constraints) {
        if (constraint.dwordOffset == 0) return fail(Code::InvalidOffset, "neighbor offset cannot be zero");
        const std::uint64_t magnitude = constraint.dwordOffset < 0
                ? static_cast<std::uint64_t>(-static_cast<std::int64_t>(constraint.dwordOffset))
                : static_cast<std::uint64_t>(constraint.dwordOffset);
        if (magnitude > std::numeric_limits<std::uintptr_t>::max() / sizeof(u32))
            return fail(Code::InvalidOffset, "neighbor offset overflow");
    }
    std::vector<std::uintptr_t> matches;
    std::string error;
    const std::size_t scanLimit = limit < std::numeric_limits<std::size_t>::max()
            ? limit + 1 : limit;
    const bool scanned = library.backend().scanU32(
        library.module(), value, matches, scanLimit, writableOnly, error);
    if (matches.empty()) {
        if (!scanned && !error.empty()
                && error.find("value not found") == std::string::npos)
            return fail(Code::ReadFailed, error);
        return fail(Code::NoCandidate, "initial candidates 0, improved 0");
    }
    if (matches.size() > limit) return fail(Code::Truncated,
        "initial candidates reached limit " + std::to_string(limit));

    std::vector<std::uintptr_t> improved;
    for (const auto match : matches) {
        bool same = true;
        for (std::size_t index = 0; index < constraints.size(); ++index) {
            const auto dwordOffset = constraints[index].dwordOffset;
            const std::uint64_t magnitude = dwordOffset < 0
                    ? static_cast<std::uint64_t>(-static_cast<std::int64_t>(dwordOffset))
                    : static_cast<std::uint64_t>(dwordOffset);
            std::uintptr_t address = 0;
            const auto distance = static_cast<std::uintptr_t>(magnitude * sizeof(u32));
            if (dwordOffset < 0) {
                if (match < library.base() || distance > match - library.base()) { same = false; break; }
                address = match - distance;
            } else {
                if (match > library.module().end || distance > library.module().end - match
                        || sizeof(u32) > library.module().end - match - distance) {
                    same = false;
                    break;
                }
                if (!detail::addOffset(match, distance, address)) { same = false; break; }
            }
            u32 next = 0;
            error.clear();
            if (!library.backend().read(address, &next, sizeof(next), error)) {
                // A candidate whose neighbour is outside a readable mapping is
                // simply not a match. It must not abort the other candidates.
                same = false;
                break;
            }
            if (next != constraints[index].value) {
                same = false;
                break;
            }
        }
        if (same) improved.push_back(match);
    }
    if (improved.empty()) return fail(Code::NoCandidate,
        "initial candidates " + std::to_string(matches.size()) + ", improved 0");
    if (improved.size() != 1)
        return fail(Code::Multiple, "initial candidates " + std::to_string(matches.size())
            + ", improved " + std::to_string(improved.size()));
    return U32SearchResult{Address<u32>(library, improved.front()), matches.size(), improved.size()};
}

namespace detail {
using ModuleFunction = Result (*)(Context&);

inline const char* name(Stage stage) {
    switch (stage) {
        case Stage::Input: return "input";
        case Stage::Parameter: return "parameter";
        case Stage::Locate: return "locate";
        case Stage::Read: return "read";
        case Stage::Write: return "write";
        case Stage::Verify: return "verify";
        case Stage::Refused: return "refused";
        default: return "internal";
    }
}

inline int finish(Result result, std::string& output) {
    int rc = 0;
    if (result) {
        output = std::move(result).value();
        if (output.empty()) output = "ok";
    } else {
        const auto& error = result.error();
        rc = static_cast<int>(error.code);
        output = std::string(name(error.stage)) + ": " + error.message;
    }
    // Reserve space for the runtime's rc suffix. Do not split a UTF-8 code point.
    constexpr std::size_t limit = 200;
    if (output.size() > limit) {
        std::size_t end = limit;
        while (end && (static_cast<unsigned char>(output[end]) & 0xc0) == 0x80) --end;
        output.resize(end);
    }
    for (char& c : output) if (static_cast<unsigned char>(c) < 32) c = ' ';
    return rc;
}

template<class Run>
inline int dispatch(Run&& run, const std::string& input, std::string& output) {
#ifdef __cpp_exceptions
    try {
#endif
        Context ctx(input);
        if (!ctx.valid()) return finish(fail(Code::InvalidInput, "invalid UI"), output);
        return finish(run(ctx), output);
#ifdef __cpp_exceptions
    } catch (...) {
        return finish(fail(Code::Internal, "exception"), output);
    }
#endif
}
} // namespace detail
} // namespace ggtool::script

#define GG_MODULE(function) \
    int gg_user_entry(const std::string& ggtool_input, std::string& ggtool_output) { \
        return ::ggtool::script::detail::dispatch( \
            static_cast<::ggtool::script::detail::ModuleFunction>(function), ggtool_input, ggtool_output); \
    }

// Use as a declaration in a braced block. Variadic arguments support template
// parameters and initializer lists with commas. Never evaluate the expression twice.
#define GGTOOL_SCRIPT_TEMP_IMPL(name, n) ggtool_script_result_##n##_##name
#define GGTOOL_SCRIPT_TEMP(name, n) GGTOOL_SCRIPT_TEMP_IMPL(name, n)
#define GGTOOL_SCRIPT_TRY(name, temporary, ...) \
    auto temporary = (__VA_ARGS__); \
    if (!temporary) return std::move(temporary).error(); \
    [[maybe_unused]] auto name = std::move(temporary).value()
#define GG_TRY(name, ...) \
    GGTOOL_SCRIPT_TRY(name, GGTOOL_SCRIPT_TEMP(name, __COUNTER__), __VA_ARGS__)

#endif
