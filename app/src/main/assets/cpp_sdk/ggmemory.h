#ifndef GGTOOL_GGMEMORY_H
#define GGTOOL_GGMEMORY_H

// GGTool in-process memory API, version 1.
//
// This header is for a module already running inside the target process. It
// only manipulates memory visible to that process under its existing Android
// UID/SELinux permissions; it does not attach to other processes and does not
// grant root. All addresses are process-local virtual addresses.
//
// The header is standard C++17 plus POSIX/Android system calls and is compiled
// by GGTool Clang together with the user's entry file.

#include <algorithm>
#include <cerrno>
#include <cstddef>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <fstream>
#include <sstream>
#include <string>
#include <type_traits>
#include <vector>

#include <dlfcn.h>
#include <sys/mman.h>
#include <unistd.h>

namespace ggtool {
namespace memory {

static constexpr int kApiVersion = 1;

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

namespace detail {

struct Mapping {
    std::uintptr_t start = 0;
    std::uintptr_t end = 0;
    std::uintptr_t offset = 0;
    std::uint64_t inode = 0;
    std::string permissions;
    std::string path;
};

inline std::string& errorStorage() {
    static std::string value;
    return value;
}

inline void setError(const std::string& value) {
    errorStorage() = value;
}

inline std::string baseName(const std::string& path) {
    std::size_t slash = path.find_last_of('/');
    return slash == std::string::npos ? path : path.substr(slash + 1);
}

inline bool readMappings(std::vector<Mapping>& maps) {
    maps.clear();
    std::ifstream input("/proc/self/maps");
    if (!input) {
        setError(std::string("cannot open /proc/self/maps: ") + std::strerror(errno));
        return false;
    }
    std::string line;
    while (std::getline(input, line)) {
        unsigned long long start = 0, end = 0, offset = 0, inode = 0;
        char permissions[8] = {};
        char device[32] = {};
        int pathAt = 0;
        int fields = std::sscanf(line.c_str(), "%llx-%llx %7s %llx %31s %llu %n",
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
        setError("no readable mappings in /proc/self/maps");
        return false;
    }
    return true;
}

inline bool mappingAt(std::uintptr_t address, Mapping& result) {
    std::vector<Mapping> maps;
    if (!readMappings(maps)) return false;
    for (const Mapping& mapping : maps) {
        if (address >= mapping.start && address < mapping.end) {
            result = mapping;
            return true;
        }
    }
    setError("address is not mapped in this process");
    return false;
}

inline bool rangeInside(const Mapping& mapping, std::uintptr_t address, std::size_t length) {
    return address >= mapping.start && address < mapping.end
            && length <= mapping.end - address;
}

inline int protectionOf(const Mapping& mapping) {
    int prot = 0;
    if (mapping.permissions.size() > 0 && mapping.permissions[0] == 'r') prot |= PROT_READ;
    if (mapping.permissions.size() > 1 && mapping.permissions[1] == 'w') prot |= PROT_WRITE;
    if (mapping.permissions.size() > 2 && mapping.permissions[2] == 'x') prot |= PROT_EXEC;
    return prot;
}

} // namespace detail

/** Error from the most recent failed API call in this module. */
inline std::string lastError() {
    return detail::errorStorage();
}

/** Find every mapped segment belonging to a loaded shared library. */
inline bool findModule(const std::string& moduleName, Module& result) {
    result = Module();
    std::vector<detail::Mapping> maps;
    if (!detail::readMappings(maps)) return false;
    std::uintptr_t lowest = ~static_cast<std::uintptr_t>(0);
    for (const detail::Mapping& mapping : maps) {
        if (mapping.path.empty()) continue;
        bool matches = moduleName.find('/') != std::string::npos
                ? mapping.path == moduleName
                : detail::baseName(mapping.path) == moduleName;
        if (!matches) continue;
        if (result.path.empty()) result.path = mapping.path;
        if (mapping.start >= mapping.offset) {
            std::uintptr_t candidate = mapping.start - mapping.offset;
            lowest = std::min(lowest, candidate);
        }
        result.end = std::max(result.end, mapping.end);
        Region region;
        region.start = mapping.start;
        region.end = mapping.end;
            region.permissions = mapping.permissions;
            region.path = mapping.path;
            region.fileOffset = mapping.offset;
            region.inode = mapping.inode;
            result.regions.push_back(std::move(region));
    }
    if (result.regions.empty()) {
        detail::setError("module is not loaded: " + moduleName);
        return false;
    }
    result.name = moduleName;
    result.base = lowest == ~static_cast<std::uintptr_t>(0) ? 0 : lowest;
    return true;
}

/** Read bytes after checking that the complete range is mapped and readable. */
inline bool readMemory(std::uintptr_t address, void* output, std::size_t length) {
    if (length == 0) return true;
    if (!output) {
        detail::setError("readMemory: output is null");
        return false;
    }
    detail::Mapping mapping;
    if (!detail::mappingAt(address, mapping)) return false;
    if (!detail::rangeInside(mapping, address, length)) {
        detail::setError("readMemory: range crosses a mapping boundary");
        return false;
    }
    if (mapping.permissions.empty() || mapping.permissions[0] != 'r') {
        detail::setError("readMemory: target mapping is not readable");
        return false;
    }
    std::memcpy(output, reinterpret_cast<const void*>(address), length);
    return true;
}

/**
 * Write bytes to this process. Writable data is written directly. For a
 * read-only mapping the containing pages are temporarily made writable with
 * mprotect and then restored. mprotect can still be refused by SELinux/Android
 * for some executable mappings; the return value reports that failure.
 */
inline bool writeMemory(std::uintptr_t address, const void* input, std::size_t length) {
    if (length == 0) return true;
    if (!input) {
        detail::setError("writeMemory: input is null");
        return false;
    }
    detail::Mapping mapping;
    if (!detail::mappingAt(address, mapping)) return false;
    if (!detail::rangeInside(mapping, address, length)) {
        detail::setError("writeMemory: range crosses a mapping boundary");
        return false;
    }
    if (mapping.permissions.size() > 1 && mapping.permissions[1] == 'w') {
        std::memcpy(reinterpret_cast<void*>(address), input, length);
        return true;
    }
    const long pageSizeValue = ::sysconf(_SC_PAGESIZE);
    const std::size_t pageSize = pageSizeValue > 0 ? static_cast<std::size_t>(pageSizeValue) : 4096;
    const std::uintptr_t begin = address & ~(static_cast<std::uintptr_t>(pageSize) - 1);
    const std::uintptr_t finish = (address + length + pageSize - 1)
            & ~(static_cast<std::uintptr_t>(pageSize) - 1);
    const int original = detail::protectionOf(mapping);
    if (::mprotect(reinterpret_cast<void*>(begin), finish - begin,
                   original | PROT_READ | PROT_WRITE) != 0) {
        detail::setError(std::string("mprotect(+w) failed: ") + std::strerror(errno));
        return false;
    }
    std::memcpy(reinterpret_cast<void*>(address), input, length);
    if (::mprotect(reinterpret_cast<void*>(begin), finish - begin, original) != 0) {
        detail::setError(std::string("mprotect(restore) failed: ") + std::strerror(errno));
        return false;
    }
    return true;
}

template <typename T>
inline bool readValue(std::uintptr_t address, T& output) {
    static_assert(std::is_trivially_copyable<T>::value, "readValue needs a trivially copyable type");
    return readMemory(address, &output, sizeof(T));
}

template <typename T>
inline bool writeValue(std::uintptr_t address, const T& value) {
    static_assert(std::is_trivially_copyable<T>::value, "writeValue needs a trivially copyable type");
    return writeMemory(address, &value, sizeof(T));
}

inline bool readU32(std::uintptr_t address, std::uint32_t& output) {
    return readValue(address, output);
}

inline bool writeU32(std::uintptr_t address, std::uint32_t value) {
    return writeValue(address, value);
}

inline bool readU64(std::uintptr_t address, std::uint64_t& output) {
    return readValue(address, output);
}

inline bool writeU64(std::uintptr_t address, std::uint64_t value) {
    return writeValue(address, value);
}

/**
 * Resolve an exported symbol from an already-loaded library. The dlopen handle
 * is intentionally kept for the process lifetime so the library's reference
 * count is never reduced by GGTool.
 */
inline std::uintptr_t resolveExport(const std::string& moduleName, const char* symbol) {
    if (!symbol || !*symbol) {
        detail::setError("resolveExport: symbol is empty");
        return 0;
    }
    Module module;
    if (!findModule(moduleName, module)) return 0;
    void* handle = ::dlopen(module.path.c_str(), RTLD_NOW | RTLD_LOCAL);
    if (!handle) {
        const char* why = ::dlerror();
        detail::setError(std::string("dlopen failed: ") + (why ? why : "unknown"));
        return 0;
    }
    ::dlerror();
    void* address = ::dlsym(handle, symbol);
    const char* failure = ::dlerror();
    if (failure || !address) {
        detail::setError(std::string("symbol not exported: ") + symbol + " ("
                         + (failure ? failure : "null") + ")");
        return 0;
    }
    return reinterpret_cast<std::uintptr_t>(address);
}

/**
 * Search 4-byte-aligned uint32 values in a module's readable memory. With
 * writableOnly=true only writable data mappings are inspected. Hits are
 * appended to `matches` up to `limit`; the return value is true when at least
 * one hit was appended. Results can be ambiguous: verify candidates with
 * readU32/writeU32 rather than assuming a single hit is the right field.
 */
inline bool scanValue32(const Module& module, std::uint32_t value,
                        std::vector<std::uintptr_t>& matches, std::size_t limit = 64,
                        bool writableOnly = true) {
    matches.clear();
    if (!module.valid() || limit == 0) {
        detail::setError("scanValue32: invalid module or limit");
        return false;
    }
    for (const Region& region : module.regions) {
        if (region.permissions.size() < 2 || region.permissions[0] != 'r') continue;
        if (writableOnly && region.permissions[1] != 'w') continue;
        if (region.end < region.start + sizeof(std::uint32_t)) continue;
        const std::uintptr_t last = region.end - sizeof(std::uint32_t);
        for (std::uintptr_t address = region.start; address <= last; address += 4) {
            std::uint32_t current = 0;
            std::memcpy(&current, reinterpret_cast<const void*>(address), sizeof(current));
            if (current == value) {
                matches.push_back(address);
                if (matches.size() >= limit) break;
            }
            if (last - address < 4) break;
        }
        if (matches.size() >= limit) break;
    }
    if (matches.empty()) {
        detail::setError("scanValue32: value not found in selected mappings");
        return false;
    }
    return true;
}

inline std::string hexString(std::uintptr_t value) {
    char buffer[2 + sizeof(std::uintptr_t) * 2 + 1] = {};
    std::snprintf(buffer, sizeof(buffer), "0x%llx",
                  static_cast<unsigned long long>(value));
    return std::string(buffer);
}

} // namespace memory
} // namespace ggtool

#endif // GGTOOL_GGMEMORY_H
