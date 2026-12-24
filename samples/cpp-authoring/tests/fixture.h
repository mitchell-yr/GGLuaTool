#pragma once
#include "ggtool.h"
#include <array>
#include <cstddef>
#include <type_traits>

// Review fixture only. Offsets index eight owned words. No native addresses,
// process access, registered backend, or mutable state shared between entries.
namespace review {
namespace gg = ggtool::script;
using gg::u32;
enum class Fault { None, Read, Write, Restore, Verify, Mismatch, Neighbor, Scan };

template<class T>
struct Change { T before, after; std::size_t offset; };

struct Library;
template<class T>
class Address {
    static_assert(std::is_same_v<T, u32>, "review fixture supports only u32");
    Library& library_;
    std::size_t index_;
    Address(Library& lib, std::size_t index) : library_(lib), index_(index) {}
    friend struct Library;
    gg::ResultValue<Change<T>> update(const T* expected, T next) const;
public:
    gg::ResultValue<T> read() const;
    gg::ResultValue<Change<T>> patch(T expected, T next) const { return update(&expected, next); }
    gg::ResultValue<Change<T>> writeVerified(T next) const { return update(nullptr, next); }
};

struct Library {
    std::array<u32, 8> words{1121, 555, 79, 888, 0, 0, 0, 0};
    Fault fault = Fault::None;
    unsigned candidateLimit = 16;
    unsigned reads = 0;
    unsigned writes = 0;
    unsigned verifications = 0;

    template<class T>
    gg::ResultValue<Address<T>> address(std::size_t bytes) & {
        if (bytes % sizeof(T) || bytes / sizeof(T) >= words.size())
            return gg::fail(gg::Code::InvalidOffset, "outside fixture");
        return Address<T>(*this, bytes / sizeof(T));
    }
};

template<class T>
gg::ResultValue<T> Address<T>::read() const {
    ++library_.reads;
    if (library_.fault == Fault::Read) return gg::fail(gg::Code::ReadFailed, "unavailable");
    return library_.words[index_];
}

template<class T>
gg::ResultValue<Change<T>> Address<T>::update(const T* expected, T next) const {
    GG_TRY(before, read());
    if (expected && before != *expected) return gg::fail(gg::Code::UnexpectedValue, "unexpected value");
    if (library_.fault == Fault::Write) return gg::fail(gg::Code::WriteFailed, "rejected");
    library_.words[index_] = next;
    ++library_.writes;
    if (library_.fault == Fault::Restore)
        return gg::fail(gg::Code::WriteFailed, "restore failed; value may have changed");
    ++library_.verifications;
    if (library_.fault == Fault::Verify)
        return gg::fail(gg::Code::VerifyFailed, "unreadable after update");
    const T after = library_.words[index_];
    if (library_.fault == Fault::Mismatch || after != next)
        return gg::fail(gg::Code::Mismatch, "mismatch after update");
    return Change<T>{before, after, index_ * sizeof(T)};
}

// Two fixed rows, each with a key and two comparison fields.
inline gg::ResultValue<Address<u32>> findUniqueU32(
        Library& lib, u32 key, std::array<u32, 2> adjacent, std::size_t limit) {
    if (lib.fault == Fault::Scan) return gg::fail(gg::Code::ReadFailed, "scan failed");
    const auto& w = lib.words;
    const unsigned hits = unsigned(w[0] == key) + unsigned(w[4] == key);
    if (hits >= limit) return gg::fail(gg::Code::Truncated, "incomplete");
    if (hits && lib.fault == Fault::Neighbor) return gg::fail(gg::Code::ReadFailed, "neighbor");
    const bool first = w[0] == key && w[1] == adjacent[0] && w[2] == adjacent[1];
    const bool second = w[4] == key && w[5] == adjacent[0] && w[6] == adjacent[1];
    if (first && second) return gg::fail(gg::Code::Multiple, "2 candidates");
    if (!first && !second) return gg::fail(gg::Code::NoCandidate, "no candidate");
    return lib.address<u32>(first ? 0 : 4 * sizeof(u32));
}
} // namespace review
