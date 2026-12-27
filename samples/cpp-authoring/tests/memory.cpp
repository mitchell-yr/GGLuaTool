#include "ggtool.h"

#include <array>
#include <cassert>
#include <cstdint>
#include <cstring>
#include <iostream>
#include <limits>
#include <string>

namespace gg = ggtool::script;

namespace {
enum class Fault { None, Read, Write, Restore, Verify, Mismatch };

class FakeBackend final : public gg::detail::Backend {
    std::array<gg::u32, 16> words_{1121, 555, 79, 888, 0, 0, 0, 0};
    std::uintptr_t base() const {
        return reinterpret_cast<std::uintptr_t>(words_.data());
    }
    bool contains(std::uintptr_t address, std::size_t size) const {
        return address >= base() && address - base() <= sizeof(words_)
            && size <= sizeof(words_) - static_cast<std::size_t>(address - base());
    }
public:
    Fault fault = Fault::None;
    unsigned reads = 0;
    unsigned writes = 0;
    bool afterWrite = false;

    bool findModule(const std::string& name, gg::detail::Module& result,
                    std::string& error) override {
        if (name == "ambiguous") {
            error = "module name is ambiguous: ambiguous";
            return false;
        }
        if (name != "fixture") {
            error = "module is not loaded: " + name;
            return false;
        }
        result = gg::detail::Module();
        result.name = name;
        result.path = "/fixture.so";
        result.base = base();
        result.end = base() + sizeof(words_);
        result.regions.push_back({base(), result.end, "rw-p", result.path});
        return true;
    }

    std::uintptr_t resolveExport(const gg::detail::Module&, const char* symbol,
                                 std::string& error) override {
        if (symbol && std::string(symbol) == "g_value") return base() + sizeof(gg::u32);
        error = "symbol not exported";
        return 0;
    }

    bool read(std::uintptr_t address, void* output, std::size_t size,
              std::string& error) override {
        ++reads;
        const bool verification = afterWrite;
        afterWrite = false;
        if (fault == Fault::Read || (fault == Fault::Verify && verification)) {
            error = fault == Fault::Verify ? "read-back unavailable" : "read unavailable";
            return false;
        }
        if (!contains(address, size)) {
            error = "outside fake mapping";
            return false;
        }
        std::memcpy(output, reinterpret_cast<const void*>(address), size);
        if (fault == Fault::Mismatch && verification && size == sizeof(gg::u32))
            ++static_cast<gg::u32*>(output)[0];
        return true;
    }

    bool write(std::uintptr_t address, const void* input, std::size_t size,
               std::string& error) override {
        afterWrite = false;
        if (fault == Fault::Write) {
            error = "write rejected";
            return false;
        }
        if (!contains(address, size)) {
            error = "outside fake mapping";
            return false;
        }
        std::memcpy(reinterpret_cast<void*>(address), input, size);
        ++writes;
        afterWrite = true;
        if (fault == Fault::Restore) {
            afterWrite = false;
            error = "restore failed";
            return false;
        }
        return true;
    }

    gg::u32 word(std::size_t index) const { return words_[index]; }
    void setWord(std::size_t index, gg::u32 value) { words_[index] = value; }
};

gg::Library open(FakeBackend& backend) {
    auto result = gg::Library::find(backend, "fixture");
    assert(result);
    return std::move(result).value();
}
} // namespace

int main() {
    FakeBackend backend;
    auto missing = gg::Library::find(backend, "missing");
    assert(!missing && missing.error().code == gg::Code::NotFound);
    auto ambiguous = gg::Library::find(backend, "ambiguous");
    assert(!ambiguous && ambiguous.error().code == gg::Code::AmbiguousModule);

    auto library = open(backend);
    assert(library.name() == "fixture" && library.path() == "/fixture.so");
    assert(!library.address<gg::u32>(std::numeric_limits<std::uintptr_t>::max()));
    auto targetResult = library.address<gg::u32>(12);
    assert(targetResult);
    auto target = std::move(targetResult).value();
    assert(target.raw() == library.base() + 12);
    assert(target.read().value() == 888);
    assert(!target.offset(std::numeric_limits<std::uintptr_t>::max()));

    // Address handles retain the library state across a Library move.
    auto movedSource = open(backend);
    auto heldResult = movedSource.address<gg::u32>(0);
    assert(heldResult);
    auto held = std::move(heldResult).value();
    auto movedLibrary = std::move(movedSource);
    assert(held.read().value() == 1121 && movedLibrary.base() == held.raw());

    auto oldMismatch = target.patch(1, 900);
    assert(!oldMismatch && oldMismatch.error().code == gg::Code::UnexpectedValue);
    assert(backend.writes == 0 && backend.word(3) == 888);

    backend.fault = Fault::Read;
    auto readFailure = target.patch(888, 900);
    assert(!readFailure && readFailure.error().code == gg::Code::ReadFailed);
    assert(backend.writes == 0 && backend.word(3) == 888);

    backend.fault = Fault::Write;
    auto writeFailure = target.patch(888, 900);
    assert(!writeFailure && writeFailure.error().code == gg::Code::WriteFailed);
    assert(writeFailure.error().message.find("value may have changed") != std::string::npos);
    assert(backend.writes == 0 && backend.word(3) == 888);

    backend.fault = Fault::Restore;
    auto restoreFailure = target.patch(888, 900);
    assert(!restoreFailure && restoreFailure.error().code == gg::Code::WriteFailed);
    assert(restoreFailure.error().message == "restore failed; value may have changed");
    assert(backend.writes == 1 && backend.word(3) == 900);

    backend.fault = Fault::Verify;
    auto verifyFailure = target.writeVerified(901);
    assert(!verifyFailure && verifyFailure.error().code == gg::Code::VerifyFailed);
    assert(verifyFailure.error().message.find("value may have changed") != std::string::npos);
    assert(backend.word(3) == 901);

    backend.fault = Fault::Mismatch;
    auto mismatch = target.writeVerified(902);
    assert(!mismatch && mismatch.error().code == gg::Code::Mismatch);
    assert(backend.word(3) == 902);

    backend.fault = Fault::None;
    auto changed = target.patch(902, 903);
    assert(changed && changed.value().before == 902 && changed.value().after == 903);
    assert(changed.value().address == target.raw() && backend.word(3) == 903);

    auto exportedResult = library.symbol<gg::u32>("g_value");
    assert(exportedResult);
    auto exported = std::move(exportedResult).value();
    assert(exported.raw() == library.base() + 4 && exported.read().value() == 555);
    assert(!library.symbol<gg::u32>("missing"));
    assert(!library.symbol<gg::u32>(nullptr));

    // Fixed pointer chain: *root -> middle; *middle -> final u32.
    FakeBackend pointers;
    auto pointerLibrary = open(pointers);
    auto rootResult = pointerLibrary.address<std::uintptr_t>(0);
    assert(rootResult);
    auto root = std::move(rootResult).value();
    const auto middleAddress = pointerLibrary.base() + 16;
    const auto finalAddress = pointerLibrary.base() + 48;
    const std::uintptr_t first = middleAddress;
    const std::uintptr_t second = finalAddress;
    std::memcpy(reinterpret_cast<void*>(pointerLibrary.base()), &first, sizeof(first));
    std::memcpy(reinterpret_cast<void*>(middleAddress), &second, sizeof(second));
    auto finalResult = pointerLibrary.address<gg::u32>(48);
    assert(finalResult);
    auto final = std::move(finalResult).value();
    assert(final.writeVerified(777));
    auto middle = root.readPointer(0);
    assert(middle && middle.value().raw() == middleAddress);
    auto pointee = middle.value().readPointer(1);
    assert(pointee && pointee.value().raw() == finalAddress);
    assert(pointee.value().as<gg::u32>().read().value() == 777);

    const std::uintptr_t null = 0;
    std::memcpy(reinterpret_cast<void*>(pointerLibrary.base()), &null, sizeof(null));
    auto nullPointer = root.readPointer(3);
    assert(!nullPointer && nullPointer.error().code == gg::Code::NotFound);
    assert(nullPointer.error().message == "null pointer at layer 3");
    pointers.fault = Fault::Read;
    auto pointerFailure = root.readPointer(4);
    assert(!pointerFailure && pointerFailure.error().code == gg::Code::ReadFailed);
    assert(pointerFailure.error().message.find("pointer layer 4: ") == 0);
    pointers.fault = Fault::None;
    std::memcpy(reinterpret_cast<void*>(pointerLibrary.base()), &first, sizeof(first));
    auto uncached = root.readPointer(0);
    assert(uncached && uncached.value().raw() == middleAddress);
    const std::uintptr_t changedAddress = finalAddress;
    std::memcpy(reinterpret_cast<void*>(pointerLibrary.base()), &changedAddress, sizeof(changedAddress));
    auto reread = root.readPointer(0);
    assert(reread && reread.value().raw() == finalAddress);

    std::cout << "production memory API with isolated fake backend: PASS\n";
}
