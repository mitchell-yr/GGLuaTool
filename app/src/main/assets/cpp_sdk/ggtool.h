#ifndef GGTOOL_SCRIPT_H
#define GGTOOL_SCRIPT_H

// C++17 authoring SDK: module results, control input and typed memory access.
// The generated global entry is the only symbol that crosses into the wrapper.
#include <algorithm>
#include <cerrno>
#include <charconv>
#include <chrono>
#include <cmath>
#include <cstddef>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <limits>
#include <map>
#include <memory>
#include <set>
#include <string>
#include <system_error>
#include <type_traits>
#include <utility>
#include <variant>
#include <vector>

#ifdef __ANDROID__
#include <dlfcn.h>
#include <fcntl.h>
#include <sys/mman.h>
#include <unistd.h>
#endif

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

enum class Alignment : std::uint8_t { Natural, Byte, Stride };

struct Limits {
    std::size_t maxHits = 4096;
    std::uint64_t maxBytes = 0;                  // 0: bounded default
    std::chrono::milliseconds deadline{0};       // 0: bounded default
};

/** Alignment and bounded-budget settings shared by sync search and its helpers. */
struct SearchOptions {
    Alignment alignment = Alignment::Natural;
    std::uint32_t stride = 1;                    // used only for Alignment::Stride
    Limits limits{};
};

class Input {
public:
    Input() = default;
    explicit Input(const std::string &raw) { parse(raw); }

    /** True for legacy "overlay-on" and for a complete ggui=2 document. */
    bool valid() const { return valid_; }
    /** True when the project did not declare any interactive controls. */
    bool legacy() const { return legacy_; }
    bool hasControls() const { return valid_ && !legacy_; }

    /** Monotonic UI change sequence; unchanged across pure periodic invocations. */
    long long sequence() const { return sequence_; }
    const std::string &page() const { return page_; }
    /** Event configured for this control, e.g. "click", "apply", "change". */
    const std::string &event() const { return event_; }
    /** Key of the control that produced the event. Empty on a pure tick. */
    const std::string &id() const { return id_; }
    /** Value committed by the control. Empty on a pure tick. */
    const std::string &value() const { return value_; }

    bool triggered(const std::string &eventName) const {
        return valid_ && !legacy_ && !event_.empty() && event_ == eventName;
    }
    bool changed(const std::string &key) const {
        return valid_ && !legacy_ && !event_.empty() && id_ == key;
    }
    bool has(const std::string &key) const { return values_.find(key) != values_.end(); }
    const std::map<std::string, std::string> &values() const { return values_; }

    std::string text(const std::string &key, const std::string &fallback = "") const {
        std::map<std::string, std::string>::const_iterator it = values_.find(key);
        return it == values_.end() ? fallback : it->second;
    }

    long long integer(const std::string &key, long long fallback = 0) const {
        const std::string raw = text(key);
        if (raw.empty()) return fallback;
        errno = 0;
        char *end = nullptr;
        long long parsed = std::strtoll(raw.c_str(), &end, 10);
        if (errno != 0 || end == raw.c_str() || *end != '\0') return fallback;
        return parsed;
    }

    double number(const std::string &key, double fallback = 0.0) const {
        const std::string raw = text(key);
        if (raw.empty()) return fallback;
        errno = 0;
        char *end = nullptr;
        double parsed = std::strtod(raw.c_str(), &end);
        if (errno != 0 || end == raw.c_str() || *end != '\0' || !std::isfinite(parsed)) return fallback;
        return parsed;
    }

    bool boolean(const std::string &key, bool fallback = false) const {
        std::map<std::string, std::string>::const_iterator it = values_.find(key);
        if (it == values_.end()) return fallback;
        std::string raw = lower(it->second);
        if (raw == "true" || raw == "1" || raw == "on" || raw == "yes") return true;
        if (raw == "false" || raw == "0" || raw == "off" || raw == "no") return false;
        return fallback;
    }

private:
    bool valid_ = false;
    bool legacy_ = false;
    long long sequence_ = 0;
    std::string page_, event_, id_, value_;
    std::map<std::string, std::string> values_;

    static std::string lower(std::string value) {
        for (char &ch : value) if (ch >= 'A' && ch <= 'Z') ch = static_cast<char>(ch - 'A' + 'a');
        return value;
    }

    static int hexDigit(char c) {
        if (c >= '0' && c <= '9') return c - '0';
        if (c >= 'a' && c <= 'f') return c - 'a' + 10;
        if (c >= 'A' && c <= 'F') return c - 'A' + 10;
        return -1;
    }

    static void appendUtf8(std::string &out, unsigned int cp) {
        if (cp <= 0x7f) out.push_back(static_cast<char>(cp));
        else if (cp <= 0x7ff) {
            out.push_back(static_cast<char>(0xc0 | (cp >> 6)));
            out.push_back(static_cast<char>(0x80 | (cp & 0x3f)));
        } else if (cp <= 0xffff) {
            out.push_back(static_cast<char>(0xe0 | (cp >> 12)));
            out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3f)));
            out.push_back(static_cast<char>(0x80 | (cp & 0x3f)));
        } else {
            out.push_back(static_cast<char>(0xf0 | (cp >> 18)));
            out.push_back(static_cast<char>(0x80 | ((cp >> 12) & 0x3f)));
            out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3f)));
            out.push_back(static_cast<char>(0x80 | (cp & 0x3f)));
        }
    }

    struct Parser {
        const std::string &s;
        std::size_t at = 0;
        explicit Parser(const std::string &text) : s(text) {}

        void space() {
            while (at < s.size() && (s[at] == ' ' || s[at] == '\t' || s[at] == '\n' || s[at] == '\r')) ++at;
        }
        bool take(char expected) {
            space();
            if (at >= s.size() || s[at] != expected) return false;
            ++at;
            return true;
        }
        bool hex4(unsigned int &value) {
            if (at + 4 > s.size()) return false;
            value = 0;
            for (int i = 0; i < 4; ++i) {
                int digit = hexDigit(s[at + i]);
                if (digit < 0) return false;
                value = (value << 4) | static_cast<unsigned int>(digit);
            }
            at += 4;
            return true;
        }
        bool string(std::string &out) {
            space();
            if (at >= s.size() || s[at] != '"') return false;
            ++at;
            out.clear();
            while (at < s.size()) {
                unsigned char c = static_cast<unsigned char>(s[at++]);
                if (c == '"') return true;
                if (c < 0x20) return false;
                if (c != '\\') { out.push_back(static_cast<char>(c)); continue; }
                if (at >= s.size()) return false;
                char esc = s[at++];
                switch (esc) {
                    case '"': out.push_back('"'); break;
                    case '\\': out.push_back('\\'); break;
                    case '/': out.push_back('/'); break;
                    case 'b': out.push_back('\b'); break;
                    case 'f': out.push_back('\f'); break;
                    case 'n': out.push_back('\n'); break;
                    case 'r': out.push_back('\r'); break;
                    case 't': out.push_back('\t'); break;
                    case 'u': {
                        unsigned int cp = 0;
                        if (!hex4(cp)) return false;
                        if (cp >= 0xd800 && cp <= 0xdbff && at + 2 <= s.size()
                                && s[at] == '\\' && s[at + 1] == 'u') {
                            at += 2;
                            unsigned int low = 0;
                            if (!hex4(low) || low < 0xdc00 || low > 0xdfff) return false;
                            cp = 0x10000 + ((cp - 0xd800) << 10) + (low - 0xdc00);
                        } else if (cp >= 0xd800 && cp <= 0xdfff) {
                            return false;
                        }
                        appendUtf8(out, cp);
                        break;
                    }
                    default: return false;
                }
            }
            return false;
        }
        bool numberToken(std::string &out) {
            space();
            std::size_t begin = at;
            if (at < s.size() && s[at] == '-') ++at;
            std::size_t digits = at;
            while (at < s.size() && s[at] >= '0' && s[at] <= '9') ++at;
            if (at == digits || (at - digits > 1 && s[digits] == '0')) return false;
            if (at < s.size() && s[at] == '.') {
                ++at;
                std::size_t fraction = at;
                while (at < s.size() && s[at] >= '0' && s[at] <= '9') ++at;
                if (at == fraction) return false;
            }
            if (at < s.size() && (s[at] == 'e' || s[at] == 'E')) {
                ++at;
                if (at < s.size() && (s[at] == '+' || s[at] == '-')) ++at;
                std::size_t exponent = at;
                while (at < s.size() && s[at] >= '0' && s[at] <= '9') ++at;
                if (at == exponent) return false;
            }
            out = s.substr(begin, at - begin);
            return true;
        }
        bool literal(const char *word) {
            std::size_t n = std::char_traits<char>::length(word);
            if (s.compare(at, n, word) != 0) return false;
            at += n;
            return true;
        }
        bool skipValue(int depth = 0) {
            if (depth > 24) return false;
            space();
            if (at >= s.size()) return false;
            if (s[at] == '"') { std::string ignored; return string(ignored); }
            if (s[at] == '{') {
                ++at; space();
                if (at < s.size() && s[at] == '}') { ++at; return true; }
                while (true) {
                    std::string ignored;
                    if (!string(ignored) || !take(':') || !skipValue(depth + 1)) return false;
                    space();
                    if (at < s.size() && s[at] == ',') { ++at; continue; }
                    return take('}');
                }
            }
            if (s[at] == '[') {
                ++at; space();
                if (at < s.size() && s[at] == ']') { ++at; return true; }
                while (true) {
                    if (!skipValue(depth + 1)) return false;
                    space();
                    if (at < s.size() && s[at] == ',') { ++at; continue; }
                    return take(']');
                }
            }
            if (s[at] == 't') return literal("true");
            if (s[at] == 'f') return literal("false");
            if (s[at] == 'n') return literal("null");
            std::string ignored;
            return numberToken(ignored);
        }
        bool readValues(std::map<std::string, std::string> &values) {
            if (!take('{')) return false;
            space();
            if (at < s.size() && s[at] == '}') { ++at; return true; }
            while (true) {
                std::string key, val;
                if (!string(key) || !take(':') || !string(val)) return false;
                if (!values.emplace(key, val).second) return false;
                space();
                if (at < s.size() && s[at] == ',') { ++at; continue; }
                return take('}');
            }
        }
    };

    void parse(const std::string &raw) {
        if (raw == "overlay-on") {
            valid_ = true;
            legacy_ = true;
            return;
        }
        Parser p(raw);
        if (!p.take('{')) return;
        p.space();
        if (p.at < raw.size() && raw[p.at] == '}') return;
        bool versionSeen = false;
        std::set<std::string> fields;
        while (p.at < raw.size()) {
            std::string key, val;
            if (!p.string(key) || !p.take(':') || !fields.insert(key).second) return;
            p.space();
            if (p.at >= raw.size()) return;
            char first = raw[p.at];
            if (key == "values") {
                if (!p.readValues(values_)) return;
            } else if (key == "ggui" || key == "seq") {
                if (!p.numberToken(val)) return;
                if (key == "ggui") {
                    if (val != "2") return;
                    versionSeen = true;
                } else {
                    errno = 0;
                    char *end = nullptr;
                    sequence_ = std::strtoll(val.c_str(), &end, 10);
                    if (errno != 0 || *end != '\0' || sequence_ < 0) return;
                }
            } else if (key == "page" || key == "event" || key == "id" || key == "value") {
                if (first != '"' || !p.string(val)) return;
                if (key == "page") page_ = val;
                else if (key == "event") event_ = val;
                else if (key == "id") id_ = val;
                else value_ = val;
            } else if (!p.skipValue()) {
                return;
            }
            p.space();
            if (p.at >= raw.size()) return;
            if (raw[p.at] == ',') { ++p.at; continue; }
            if (raw[p.at] == '}') {
                ++p.at;
                p.space();
                valid_ = versionSeen && p.at == raw.size();
                return;
            }
            return;
        }
    }
};

class Context {
    Input input_;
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
};

// Shared immutable identity for a loaded library.  Address handles retain this
// state so moving a Library after creating an Address cannot leave a dangling
// Library pointer behind.
struct LibraryState {
    Backend* backend = nullptr;
    Module module;
};

inline bool addOffset(std::uintptr_t base, std::uintptr_t offset,
                      std::uintptr_t& result) {
    if (offset > std::numeric_limits<std::uintptr_t>::max() - base) return false;
    result = base + offset;
    return true;
}

#ifdef __ANDROID__
class ProcessBackend final : public Backend {
    int readFd_ = -1;
    int writeFd_ = -1;

    struct Mapping {
        std::uintptr_t start = 0;
        std::uintptr_t end = 0;
        std::uintptr_t offset = 0;
        std::uint64_t inode = 0;
        std::string permissions;
        std::string path;
    };

    static std::string baseName(const std::string& path) {
        const std::size_t slash = path.find_last_of('/');
        return slash == std::string::npos ? path : path.substr(slash + 1);
    }

    static bool readMappings(std::vector<Mapping>& maps, std::string& error) {
        maps.clear();
        std::ifstream input("/proc/self/maps");
        if (!input) {
            error = std::string("cannot open /proc/self/maps: ") + std::strerror(errno);
            return false;
        }
        std::string line;
        while (std::getline(input, line)) {
            unsigned long long start = 0, end = 0, offset = 0, inode = 0;
            char permissions[8] = {};
            char device[32] = {};
            int pathAt = 0;
            const int fields = std::sscanf(line.c_str(), "%llx-%llx %7s %llx %31s %llu %n",
                                           &start, &end, permissions, &offset, device, &inode, &pathAt);
            if (fields < 5 || end <= start) continue;
            Mapping mapping;
            mapping.start = static_cast<std::uintptr_t>(start);
            mapping.end = static_cast<std::uintptr_t>(end);
            mapping.offset = static_cast<std::uintptr_t>(offset);
            mapping.inode = static_cast<std::uint64_t>(inode);
            mapping.permissions = permissions;
            if (pathAt > 0 && static_cast<std::size_t>(pathAt) < line.size()) {
                std::size_t first = static_cast<std::size_t>(pathAt);
                while (first < line.size() && line[first] == ' ') ++first;
                mapping.path = line.substr(first);
            }
            maps.push_back(std::move(mapping));
        }
        if (maps.empty()) {
            error = "no readable mappings in /proc/self/maps";
            return false;
        }
        return true;
    }

    static bool mappingAt(std::uintptr_t address, Mapping& result, std::string& error) {
        std::vector<Mapping> maps;
        if (!readMappings(maps, error)) return false;
        for (const Mapping& mapping : maps) {
            if (address >= mapping.start && address < mapping.end) {
                result = mapping;
                return true;
            }
        }
        error = "address is not mapped in this process";
        return false;
    }

    static bool rangeInside(const Mapping& mapping, std::uintptr_t address, std::size_t length) {
        return address >= mapping.start && address < mapping.end
                && length <= mapping.end - address;
    }

    static int protectionOf(const Mapping& mapping) {
        int prot = 0;
        if (!mapping.permissions.empty() && mapping.permissions[0] == 'r') prot |= PROT_READ;
        if (mapping.permissions.size() > 1 && mapping.permissions[1] == 'w') prot |= PROT_WRITE;
        if (mapping.permissions.size() > 2 && mapping.permissions[2] == 'x') prot |= PROT_EXEC;
        return prot;
    }

    static bool validFileOffset(std::uintptr_t address, std::string& error) {
        if (address > static_cast<std::uintptr_t>(std::numeric_limits<off_t>::max())) {
            error = "address is outside the process memory file range";
            return false;
        }
        return true;
    }

    bool readBytes(std::uintptr_t address, void* output, std::size_t size,
                   std::string& error) const {
        const int fd = readFd_ >= 0 ? readFd_ : writeFd_;
        if (fd < 0) {
            error = "safe process memory reader is unavailable";
            return false;
        }
        if (!validFileOffset(address, error)) return false;
        ssize_t received = -1;
        do {
            received = ::pread(fd, output, size, static_cast<off_t>(address));
        } while (received < 0 && errno == EINTR);
        if (received < 0) {
            error = std::string("/proc/self/mem read failed: ") + std::strerror(errno);
            return false;
        }
        if (static_cast<std::size_t>(received) != size) {
            error = "short read from /proc/self/mem";
            return false;
        }
        return true;
    }

    bool writeBytes(std::uintptr_t address, const void* input, std::size_t size,
                    std::string& error) const {
        if (writeFd_ >= 0) {
            if (!validFileOffset(address, error)) return false;
            ssize_t written = -1;
            do {
                written = ::pwrite(writeFd_, input, size, static_cast<off_t>(address));
            } while (written < 0 && errno == EINTR);
            if (written < 0) {
                error = std::string("/proc/self/mem write failed: ") + std::strerror(errno);
                return false;
            }
            if (static_cast<std::size_t>(written) != size) {
                error = "short write to /proc/self/mem";
                return false;
            }
            return true;
        }
        // Some Android builds permit checked in-process writes but reject an
        // O_RDWR descriptor for /proc/self/mem.  Keep that compatibility path
        // only after the mapping and range checks above have succeeded.
        std::memcpy(reinterpret_cast<void*>(address), input, size);
        return true;
    }
public:
    ProcessBackend()
        : readFd_(::open("/proc/self/mem", O_RDONLY | O_CLOEXEC)),
          writeFd_(::open("/proc/self/mem", O_RDWR | O_CLOEXEC)) {}

    ~ProcessBackend() override {
        if (readFd_ >= 0) ::close(readFd_);
        if (writeFd_ >= 0) ::close(writeFd_);
    }

    bool findModule(const std::string& name, Module& result, std::string& error) override {
        result = Module();
        std::vector<Mapping> maps;
        if (!readMappings(maps, error)) return false;
        std::uintptr_t lowest = ~static_cast<std::uintptr_t>(0);
        for (const Mapping& mapping : maps) {
            if (mapping.path.empty()) continue;
            const bool matches = name.find('/') != std::string::npos
                    ? mapping.path == name : baseName(mapping.path) == name;
            if (!matches) continue;
            if (name.find('/') == std::string::npos && !result.path.empty()
                    && result.path != mapping.path) {
                result = Module();
                error = "module name is ambiguous: " + name;
                return false;
            }
            if (result.path.empty()) result.path = mapping.path;
            if (mapping.start >= mapping.offset)
                lowest = std::min(lowest, mapping.start - mapping.offset);
            result.end = std::max(result.end, mapping.end);
            result.regions.push_back({mapping.start, mapping.end, mapping.permissions,
                                      mapping.path, mapping.offset, mapping.inode});
        }
        if (result.regions.empty()) {
            error = "module is not loaded: " + name;
            return false;
        }
        result.name = name;
        result.base = lowest == ~static_cast<std::uintptr_t>(0) ? 0 : lowest;
        if (!result.valid()) {
            error = "invalid module mappings";
            return false;
        }
        return true;
    }

    std::uintptr_t resolveExport(const Module& module, const char* symbol,
                                 std::string& error) override {
        if (!symbol || !*symbol) {
            error = "symbol is empty";
            return 0;
        }
        // Keep the handle for the process lifetime so GGTool never drops the module's refcount.
        void* handle = ::dlopen(module.path.c_str(), RTLD_NOW | RTLD_LOCAL);
        if (!handle) {
            const char* why = ::dlerror();
            error = std::string("dlopen failed: ") + (why ? why : "unknown");
            return 0;
        }
        ::dlerror();
        void* address = ::dlsym(handle, symbol);
        const char* failure = ::dlerror();
        if (failure || !address) {
            error = std::string("symbol not exported: ") + symbol + " ("
                    + (failure ? failure : "null") + ")";
            return 0;
        }
        return reinterpret_cast<std::uintptr_t>(address);
    }

    bool read(std::uintptr_t address, void* output, std::size_t size,
              std::string& error) override {
        if (size == 0) return true;
        if (!output) {
            error = "output is null";
            return false;
        }
        Mapping mapping;
        if (!mappingAt(address, mapping, error)) return false;
        if (!rangeInside(mapping, address, size)) {
            error = "range crosses a mapping boundary";
            return false;
        }
        if (mapping.permissions.empty() || mapping.permissions[0] != 'r') {
            error = "target mapping is not readable";
            return false;
        }
        return readBytes(address, output, size, error);
    }

    bool write(std::uintptr_t address, const void* input, std::size_t size,
               std::string& error) override {
        if (size == 0) return true;
        if (!input) {
            error = "input is null";
            return false;
        }
        Mapping mapping;
        if (!mappingAt(address, mapping, error)) return false;
        if (!rangeInside(mapping, address, size)) {
            error = "range crosses a mapping boundary";
            return false;
        }
        if (mapping.permissions.size() > 1 && mapping.permissions[1] == 'w') {
            return writeBytes(address, input, size, error);
        }
        const long pageSizeValue = ::sysconf(_SC_PAGESIZE);
        const std::size_t pageSize = pageSizeValue > 0 ? static_cast<std::size_t>(pageSizeValue) : 4096;
        if (address > std::numeric_limits<std::uintptr_t>::max() - size
                || address + size > std::numeric_limits<std::uintptr_t>::max() - (pageSize - 1)) {
            error = "write range overflows address space";
            return false;
        }
        const std::uintptr_t begin = address & ~(static_cast<std::uintptr_t>(pageSize) - 1);
        const std::uintptr_t finish = (address + size + pageSize - 1)
                & ~(static_cast<std::uintptr_t>(pageSize) - 1);
        if (begin < mapping.start || finish > mapping.end) {
            error = "write range crosses a page mapping boundary";
            return false;
        }
        const int original = protectionOf(mapping);
        if (::mprotect(reinterpret_cast<void*>(begin), finish - begin,
                       original | PROT_READ | PROT_WRITE) != 0) {
            error = std::string("mprotect(+w) failed: ") + std::strerror(errno);
            return false;
        }
        const bool written = writeBytes(address, input, size, error);
        const int restoreError = ::mprotect(reinterpret_cast<void*>(begin), finish - begin, original);
        if (!written) {
            if (restoreError != 0)
                error += std::string("; mprotect(restore) failed: ") + std::strerror(errno);
            return false;
        }
        if (restoreError != 0) {
            error = std::string("mprotect(restore) failed: ") + std::strerror(errno);
            return false;
        }
        return true;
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
    std::shared_ptr<detail::LibraryState> state_;
    std::uintptr_t address_;

    ResultValue<Change<T>> update(const T* expected, T next) const;
public:
    // Advanced escape hatch. The address is still checked by the memory backend.
    Address(Library& library, std::uintptr_t address);

private:
    Address(std::shared_ptr<detail::LibraryState> state, std::uintptr_t address)
        : state_(std::move(state)), address_(address) {}
    template<class> friend class Address;

public:

    std::uintptr_t raw() const { return address_; }
    ResultValue<Address<T>> offset(std::uintptr_t bytes) const {
        std::uintptr_t result = 0;
        if (!detail::addOffset(address_, bytes, result))
            return fail(Code::InvalidOffset, "address overflow");
        return Address<T>(state_, result);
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
        return Address<std::uintptr_t>(state_, target);
    }

    template<class U>
    Address<U> as() const { return Address<U>(state_, address_); }

    ResultValue<Change<T>> patch(T expected, T next) const { return update(&expected, next); }
    ResultValue<Change<T>> writeVerified(T next) const { return update(nullptr, next); }
};

class Library {
    std::shared_ptr<detail::LibraryState> state_;
    Library(detail::Backend& backend, detail::Module module)
        : state_(std::make_shared<detail::LibraryState>()) {
        state_->backend = &backend;
        state_->module = std::move(module);
    }
    template<class> friend class Address;
public:
    static ResultValue<Library> find(detail::Backend& backend, const std::string& name) {
        detail::Module module;
        std::string error;
        if (!backend.findModule(name, module, error)) {
            const Code code = error.rfind("module name is ambiguous:", 0) == 0
                    ? Code::AmbiguousModule : Code::NotFound;
            return fail(code, error.empty() ? "module not loaded: " + name : error);
        }
        if (!module.valid())
            return fail(Code::NotFound, error.empty() ? "module not loaded: " + name : error);
        return Library(backend, std::move(module));
    }

#ifdef __ANDROID__
    static ResultValue<Library> find(const std::string& name) {
        return find(detail::processBackend(), name);
    }
#endif

    const std::string& name() const { return state_->module.name; }
    const std::string& path() const { return state_->module.path; }
    std::uintptr_t base() const { return state_->module.base; }
    detail::Backend& backend() const { return *state_->backend; }
    const detail::Module& module() const { return state_->module; }

    template<class T>
    ResultValue<Address<T>> address(std::uintptr_t bytes) & {
        std::uintptr_t result = 0;
        if (!detail::addOffset(state_->module.base, bytes, result))
            return fail(Code::InvalidOffset, "module address overflow");
        return Address<T>(*this, result);
    }

    template<class T>
    ResultValue<Address<T>> symbol(const char* name) & {
        std::string error;
        const auto address = state_->backend->resolveExport(state_->module, name, error);
        if (!address) return fail(Code::NotFound,
            error.empty() ? std::string("symbol not found: ") + (name ? name : "") : error);
        return Address<T>(*this, address);
    }
};

template<class T>
Address<T>::Address(Library& library, std::uintptr_t address)
    : state_(library.state_), address_(address) {}

template<class T>
ResultValue<T> Address<T>::read() const {
    T value{};
    std::string error;
    if (!state_ || !state_->backend
            || !state_->backend->read(address_, &value, sizeof(T), error))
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
    if (!state_ || !state_->backend
            || !state_->backend->write(address_, &next, sizeof(T), error)) {
        if (error.empty()) error = "memory write failed";
        if (error.find("value may have changed") == std::string::npos)
            error += "; value may have changed";
        return fail(Code::WriteFailed, std::move(error));
    }
    T after{};
    error.clear();
    if (!state_ || !state_->backend
            || !state_->backend->read(address_, &after, sizeof(T), error))
        return fail(Code::VerifyFailed,
            (error.empty() ? "read-back failed" : error) + std::string("; value may have changed"));
    if (after != next)
        return fail(Code::Mismatch, "read-back mismatch; value may have changed");
    return Change<T>{before, after, address_};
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
