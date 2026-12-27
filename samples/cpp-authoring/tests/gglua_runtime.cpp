#include "gglua_runtime.h"

#include <cassert>
#include <cstdint>
#include <cstring>
#include <iostream>
#include <string>
#include <vector>

namespace gg = ggtool::script;
namespace gs = ggtool::search;
namespace rt = gg::runtime;

namespace {

void require(bool condition, const char* what) {
    if (!condition) {
        std::cerr << "gglua runtime test failed: " << what << "\n";
        std::exit(1);
    }
}

template<class T>
void require(const gg::ResultValue<T>& value, const char* what) {
    require(static_cast<bool>(value), what);
}

/**
 * One synthetic address range that is both the ggtool write backend and the
 * read-only search backend.  No real process memory is touched.
 */
class FakeMemory final : public gg::detail::Backend, public gs::detail::Backend {
    std::vector<unsigned char> bytes_;
    gs::RegionKind kind_;
public:
    explicit FakeMemory(std::size_t size, gs::RegionKind kind = gs::RegionKind::Anonymous)
            : bytes_(size, 0), kind_(kind) {}

    std::uintptr_t base() const {
        return reinterpret_cast<std::uintptr_t>(bytes_.data());
    }

    unsigned writes = 0;

    std::size_t size() const { return bytes_.size(); }
    unsigned char* raw() { return bytes_.data(); }

    template<class T>
    void put(std::size_t offset, T value) {
        require(offset + sizeof(T) <= bytes_.size(), "put inside fake page");
        std::memcpy(bytes_.data() + offset, &value, sizeof(T));
    }
    template<class T>
    T get(std::size_t offset) const {
        require(offset + sizeof(T) <= bytes_.size(), "get inside fake page");
        T value{};
        std::memcpy(&value, bytes_.data() + offset, sizeof(T));
        return value;
    }

    // ggtool::script::detail::Backend (write side)
    bool findModule(const std::string&, gg::detail::Module&, std::string& error) override {
        error = "not a library test";
        return false;
    }
    std::uintptr_t resolveExport(const gg::detail::Module&, const char*,
                                 std::string& error) override {
        error = "not a library test";
        return 0;
    }
    bool read(std::uintptr_t address, void* output, std::size_t size,
              std::string& error) override {
        if (address < base() || address - base() > bytes_.size()
                || size > bytes_.size() - static_cast<std::size_t>(address - base())) {
            error = "outside fake page";
            return false;
        }
        std::memcpy(output, reinterpret_cast<const void*>(address), size);
        error.clear();
        return true;
    }
    bool write(std::uintptr_t address, const void* input, std::size_t size,
               std::string& error) override {
        if (address < base() || address - base() > bytes_.size()
                || size > bytes_.size() - static_cast<std::size_t>(address - base())) {
            error = "outside fake page";
            return false;
        }
        std::memcpy(reinterpret_cast<void*>(address), input, size);
        ++writes;
        error.clear();
        return true;
    }

    // ggtool::search::detail::Backend (search side)
    gs::detail::ReadResult read(std::uintptr_t address, void* output,
                                std::size_t size) override {
        if (address < base() || address - base() > bytes_.size()
                || size > bytes_.size() - static_cast<std::size_t>(address - base()))
            return {0, EFAULT};
        std::memcpy(output, reinterpret_cast<const void*>(address), size);
        return {size, 0};
    }
    bool snapshot(std::vector<gs::Region>& regions, std::string& error) override {
        regions.clear();
        gs::Region region;
        region.start = base();
        region.end = base() + bytes_.size();
        region.fileOffset = 0x1000;
        region.permissions = "rw-p";
        region.path = "/fixture.so";
        region.inode = 1;
        region.kind = kind_;
        region.id = 1;
        regions.push_back(region);
        error.clear();
        return true;
    }
};

void testExampleA() {
    FakeMemory memory(0x1000);
    rt::Context runtime(memory, memory);
    runtime.notice("修改成功");
    FakeMemory& m = memory;
    m.put<float>(0x100, 165.0f);
    m.put<float>(0x104, 30.0f);
    m.put<float>(0x108, 30.0f);
    m.put<float>(0x200, 165.0f);
    m.put<float>(0x204, 30.0f);
    auto first = runtime.searchNumber("165;30", rt::kTypeFloat, false, rt::kSignEqual,
            0, -1, 0);
    require(first, "a: initial group search succeeds");
    require(runtime.getResultsCount() == 5, "a: group search reports all member addresses");
    auto refined = runtime.searchNumber("30", rt::kTypeFloat, false, rt::kSignEqual,
            0, -1, 0);
    require(refined, "a: searchNumber with existing results refines");
    require(runtime.getResultsCount() == 3, "a: refine leaves the three 30 values");
    auto rows = runtime.getResults(10);
    require(rows && rows.value().size() == 3, "a: getResults returns the loaded prefix");
    auto edited = runtime.editAll("0.1", rt::kTypeFloat);
    require(edited && edited.value() == 3, "a: editAll changes loaded results");
    require(m.get<float>(0x104) == 0.1f && m.get<float>(0x108) == 0.1f
            && m.get<float>(0x204) == 0.1f, "a: target values updated");
    require(m.get<float>(0x100) == 165.0f && m.get<float>(0x200) == 165.0f,
            "a: neighbouring feature values untouched");
    require(runtime.message() == "修改成功", "a: notice accumulates module output");
}

void testExampleBAndMixedRefine() {
    FakeMemory memory(0x1000);
    rt::Context runtime(memory, memory);
    memory.put<std::uint32_t>(0x100, 25);
    memory.put<std::uint32_t>(0x104, 3);
    memory.put<float>(0x108, 3.0f);
    memory.put<float>(0x10c, 0.0002f);
    auto group = runtime.searchNumber("25;3;3F;0.0002F", rt::kTypeDword, false,
            rt::kSignEqual, 0, -1, 0);
    require(group, "b: mixed group search succeeds");
    require(runtime.getResultsCount() == 4, "b: mixed group reports four members");
    auto refine = runtime.searchNumber("3", rt::kTypeFloat, false, rt::kSignEqual,
            0, -1, 0);
    require(refine, "b: refine mixed group with FLOAT condition");
    require(runtime.getResultsCount() == 1, "b: only the F32 3.0 member remains");
    auto load = runtime.getResults(10);
    require(load && load.value().size() == 1, "b: load refined result");
    require(load.value()[0].address == static_cast<double>(memory.base() + 0x108),
            "b: F32 member address loaded");
    require(load.value()[0].flags == static_cast<double>(rt::kTypeFloat),
            "b: row flags carry GG type code");
    auto edit = runtime.editAll("3000", rt::kTypeFloat);
    require(edit && edit.value() == 1, "b: edit F32 member");
    require(memory.get<float>(0x108) == 3000.0f, "b: F32 member written as 3000");
    require(memory.get<std::uint32_t>(0x100) == 25 && memory.get<std::uint32_t>(0x104) == 3,
            "b: DWORD members untouched");
    auto cleared = runtime.clearResults();
    require(cleared && runtime.getResultsCount() == 0, "b: clearResults empties candidates");
    auto editedAgain = runtime.editAll("1", rt::kTypeFloat);
    require(!editedAgain, "b: editAll after clear needs getResults again");
}

void testExampleC() {
    FakeMemory memory(0x1000);
    rt::Context runtime(memory, memory);
    memory.put<std::uint32_t>(0x100, static_cast<std::uint32_t>(-9999));
    memory.put<std::uint32_t>(0x200, static_cast<std::uint32_t>(-9999));
    auto search = runtime.searchNumber("-9999", rt::kTypeDword, false, rt::kSignEqual,
            0, -1, 0);
    require(search, "c: DWORD -9999 search succeeds");
    auto rows = runtime.getResults(20);
    require(rows && rows.value().size() == 2, "c: getResults returns two rows");
    std::vector<rt::WriteEntry> entries;
    for (const auto& row : rows.value())
        entries.push_back({row.address + 8.0, static_cast<double>(rt::kTypeDword), 99999999.0});
    auto written = runtime.setValues(entries);
    require(written && written.value() == 2, "c: table-driven setValues writes both entries");
    require(memory.get<std::uint32_t>(0x108) == 99999999u
            && memory.get<std::uint32_t>(0x208) == 99999999u, "c: address+8 fields written");
    require(memory.get<std::uint32_t>(0x100) == static_cast<std::uint32_t>(-9999),
            "c: source fields unchanged");
}

void testExampleD() {
    FakeMemory memory(0x1000, gs::RegionKind::Anonymous);
    rt::Context runtime(memory, memory);
    require(runtime.setRanges(rt::kRegionJavaHeap), "d: JAVA_HEAP range mask accepted");
    const float sequence[] = {360.0f, 0.0f, 0.0f, 1.0f, -1.0f, 1.0f, 2.0f, 2.0f, 0.0f};
    for (std::size_t i = 0; i < 9; ++i) memory.put<float>(0x100 + i * 4, sequence[i]);
    // Fill the rest with a value that cannot satisfy any token.
    for (std::size_t offset = 0; offset < memory.size(); offset += 4) {
        if (offset < 0x100 || offset >= 0x100 + 9 * 4)
            memory.put<float>(offset, 12345.0f);
    }
    auto group = runtime.searchNumber("360;0;0;1;-1;1;2;2;0", rt::kTypeFloat,
            false, rt::kSignEqual, 0, -1, 0);
    require(group, "d: nine-value group search succeeds");
    require(runtime.getResultsCount() == 9, "d: all nine members reported");
    require(runtime.searchNumber("1", rt::kTypeFloat, false, rt::kSignEqual, 0, -1, 0),
            "d: refine FLOAT 1");
    require(runtime.getResultsCount() == 2, "d: two F32 1 values remain");
    require(runtime.getResults(14), "d: getResults 14");
    auto up = runtime.editAll("1000", rt::kTypeFloat);
    require(up && up.value() == 2, "d: edit two members to 1000");
    require(memory.get<float>(0x10c) == 1000.0f && memory.get<float>(0x114) == 1000.0f,
            "d: both 1.0 slots written to 1000");
    // Same result set is now searched as 1000 (refine, not a new full scan).
    require(runtime.searchNumber("1000", rt::kTypeFloat, false, rt::kSignEqual, 0, -1, 0),
            "d: searchNumber 1000 refines edited results");
    require(runtime.getResultsCount() == 2, "d: both edited results still match");
    require(runtime.getResults(14), "d: reload edited results");
    auto restore = runtime.editAll("1", rt::kTypeFloat);
    require(restore && restore.value() == 2, "d: edit loaded results back to 1");
    require(memory.get<float>(0x10c) == 1.0f && memory.get<float>(0x114) == 1.0f,
            "d: values restored");
}

} // namespace

int main() {
    testExampleA();
    testExampleBAndMixedRefine();
    testExampleC();
    testExampleD();
    std::cout << "GGLUA RUNTIME TESTS PASS\n";
    return 0;
}
