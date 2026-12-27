#include <jni.h>

#include <cstdint>
#include <cstdio>
#include <cstring>
#include <fstream>
#include <sstream>
#include <string>
#include <sys/mman.h>
#include <vector>

#include "gglua_runtime.h"

// The device-side fixture for the GGLua -> C++ conversion test.
//
// Most values live in one mmap'd, anonymous page run (like a Java/native heap
// chunk as seen through GGTool's region approximation).  A second, identical
// nine-float sequence is kept in this DSO's file-backed writable .data so the
// REGION_JAVA_HEAP preflight can prove that the file-backed copy is excluded.
//
// The reset data is stored XOR-obfuscated.  reset() decodes one word at a time
// into the volatile mapping: no plaintext copy of a complete search pattern is
// kept on the stack or in .rodata for the process-wide search to find.
namespace {

namespace rt = ggtool::script::runtime;

constexpr std::size_t kMapSize = 0x30000;
constexpr std::uint32_t kKey = 0x5a5a5a5au;
constexpr std::uint32_t kSentinel = 0x4640e400u;  // float 12345.0

constexpr std::size_t kA1 = 0x01000;
constexpr std::size_t kA2 = 0x02000;
constexpr std::size_t kAX = 0x03000;
constexpr std::size_t kB1 = 0x04000;
constexpr std::size_t kB2 = 0x05000;
constexpr std::size_t kB3 = 0x06000;
constexpr std::size_t kBX1 = 0x07000;
constexpr std::size_t kBX2 = 0x08000;
constexpr std::size_t kBX3 = 0x09000;
constexpr std::size_t kC = 0x0a000;
constexpr std::size_t kCWords = 22u * 4u;
constexpr std::size_t kD = 0x10000;

static const volatile std::uint32_t ENC_A1[] =
        {0x197f5a5au, 0x1baa5a5au, 0x1baa5a5au};
static const volatile std::uint32_t ENC_A2[] =
        {0x197f5a5au, 0x1baa5a5au};
static const volatile std::uint32_t ENC_AX[] =
        {0x197f5a5au, 0x1ba25a5au, 0x1ba25a5au};
static const volatile std::uint32_t ENC_B1[] =
        {0x5a5a5a43u, 0x5a5a5a59u, 0x1a1a5a5au, 0x630bed4du};
static const volatile std::uint32_t ENC_B2[] =
        {0x5a5a5a43u, 0x5a5a5a59u, 0x5a5a5a56u, 0x630bed4du};
static const volatile std::uint32_t ENC_B3[] =
        {0x5a5a5aeeu, 0x5a5a5a6du};
static const volatile std::uint32_t ENC_BX1[] =
        {0x5a5a5a43u, 0x5a5a5a59u, 0x1a1a5a5au, 0x63c71308u};
static const volatile std::uint32_t ENC_BX2[] =
        {0x5a5a5a43u, 0x5a5a5a59u, 0x5a5a5a57u, 0x630bed4du};
static const volatile std::uint32_t ENC_BX3[] =
        {0x5a5a5aefu, 0x5a5a5a6du};
static const volatile std::uint32_t ENC_D[] =
        {0x19ee5a5au, 0x5a5a5a5au, 0x5a5a5a5au, 0x65da5a5au, 0xe5da5a5au,
         0x65da5a5au, 0x1a5a5a5au, 0x1a5a5a5au, 0x5a5a5a5au};
static const volatile std::uint32_t ENC_C[] = {
    0xa5a582abu, 0x4b4b5a5au, 0x78785a5au, 0x69695a5au,
    0xa5a582abu, 0x4b4b5a5bu, 0x78785a5bu, 0x69695a5bu,
    0xa5a582abu, 0x4b4b5a58u, 0x78785a58u, 0x69695a58u,
    0xa5a582abu, 0x4b4b5a59u, 0x78785a59u, 0x69695a59u,
    0xa5a582abu, 0x4b4b5a5eu, 0x78785a5eu, 0x69695a5eu,
    0xa5a582abu, 0x4b4b5a5fu, 0x78785a5fu, 0x69695a5fu,
    0xa5a582abu, 0x4b4b5a5cu, 0x78785a5cu, 0x69695a5cu,
    0xa5a582abu, 0x4b4b5a5du, 0x78785a5du, 0x69695a5du,
    0xa5a582abu, 0x4b4b5a52u, 0x78785a52u, 0x69695a52u,
    0xa5a582abu, 0x4b4b5a53u, 0x78785a53u, 0x69695a53u,
    0xa5a582abu, 0x4b4b5a50u, 0x78785a50u, 0x69695a50u,
    0xa5a582abu, 0x4b4b5a51u, 0x78785a51u, 0x69695a51u,
    0xa5a582abu, 0x4b4b5a56u, 0x78785a56u, 0x69695a56u,
    0xa5a582abu, 0x4b4b5a57u, 0x78785a57u, 0x69695a57u,
    0xa5a582abu, 0x4b4b5a54u, 0x78785a54u, 0x69695a54u,
    0xa5a582abu, 0x4b4b5a55u, 0x78785a55u, 0x69695a55u,
    0xa5a582abu, 0x4b4b5a4au, 0x78785a4au, 0x69695a4au,
    0xa5a582abu, 0x4b4b5a4bu, 0x78785a4bu, 0x69695a4bu,
    0xa5a582abu, 0x4b4b5a48u, 0x78785a48u, 0x69695a48u,
    0xa5a582abu, 0x4b4b5a49u, 0x78785a49u, 0x69695a49u,
    0xa5a582abu, 0x4b4b5a4eu, 0x78785a4eu, 0x69695a4eu,
    0xa5a582abu, 0x4b4b5a4fu, 0x78785a4fu, 0x69695a4fu,
};

// Deliberately file-backed writable memory.  Its contents are the same as D,
// but setRanges(REGION_JAVA_HEAP) must not select its module mapping.
__attribute__((used, visibility("default"), aligned(64)))
volatile std::uint32_t gGgluaFileDecoy[9] = {
        0x43b40000u, 0u, 0u, 0x3f800000u, 0xbf800000u,
        0x3f800000u, 0x40000000u, 0x40000000u, 0u,
};

void* gMap = nullptr;

void ensureMapping() {
    if (gMap != nullptr) return;
    void* p = ::mmap(nullptr, kMapSize, PROT_READ | PROT_WRITE,
                     MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    if (p == MAP_FAILED) {
        gMap = nullptr;
        return;
    }
    gMap = p;
}

volatile std::uint32_t* words() {
    return static_cast<volatile std::uint32_t*>(gMap);
}

__attribute__((noinline))
void writeEncoded(std::size_t offset, const volatile std::uint32_t* encoded,
                  std::size_t count) {
    volatile std::uint32_t* p = words() + offset / 4;
    for (std::size_t i = 0; i < count; ++i) p[i] = encoded[i] ^ kKey;
}

void writeFileDecoy() {
    for (std::size_t i = 0; i < 9; ++i)
        gGgluaFileDecoy[i] = ENC_D[i] ^ kKey;
}

void resetMemory() {
    ensureMapping();
    if (gMap == nullptr) return;
    volatile std::uint32_t* p = words();
    for (std::size_t i = 0; i < kMapSize / 4; ++i) p[i] = kSentinel;
    writeEncoded(kA1, ENC_A1, 3);
    writeEncoded(kA2, ENC_A2, 2);
    writeEncoded(kAX, ENC_AX, 3);
    writeEncoded(kB1, ENC_B1, 4);
    writeEncoded(kB2, ENC_B2, 4);
    writeEncoded(kB3, ENC_B3, 2);
    writeEncoded(kBX1, ENC_BX1, 4);
    writeEncoded(kBX2, ENC_BX2, 4);
    writeEncoded(kBX3, ENC_BX3, 2);
    writeEncoded(kC, ENC_C, kCWords);
    writeEncoded(kD, ENC_D, 9);
    writeFileDecoy();
}

void appendHex(std::string& out, std::uint32_t value) {
    char buffer[16];
    std::snprintf(buffer, sizeof(buffer), "%08x", value);
    out += buffer;
}

void appendWords(std::string& out, const volatile std::uint32_t* p, std::size_t count) {
    for (std::size_t i = 0; i < count; ++i) {
        if (i) out.push_back(',');
        appendHex(out, p[i]);
    }
}

std::string snapshotText() {
    if (gMap == nullptr) return "NO_MAPPING";
    const volatile std::uint32_t* p = words();
    std::string out;
    auto line = [&](const char* name, std::size_t offset, std::size_t count) {
        if (!out.empty()) out.push_back('\n');
        out += name;
        out.push_back('=');
        appendWords(out, p + offset / 4, count);
    };
    line("A1", kA1, 3);
    line("A2", kA2, 2);
    line("AX", kAX, 3);
    line("B1", kB1, 4);
    line("B2", kB2, 4);
    line("B3", kB3, 2);
    line("BX1", kBX1, 4);
    line("BX2", kBX2, 4);
    line("BX3", kBX3, 2);
    if (!out.empty()) out.push_back('\n');
    out += "C=";
    for (std::size_t i = 0; i < 22; ++i) {
        if (i) out.push_back(';');
        appendWords(out, p + kC / 4 + i * 4, 4);
    }
    line("D", kD, 9);
    if (!out.empty()) out.push_back('\n');
    out += "DF=";
    appendWords(out, &gGgluaFileDecoy[0], 9);
    return out;
}

struct Probe {
    std::string out;
    bool ok = true;

    void fail(const std::string& text) {
        ok = false;
        out += "FAIL " + text + "\n";
    }

    template<class T>
    bool require(const ggtool::script::ResultValue<T>& result, const char* label) {
        if (result) return true;
        fail(std::string(label) + ": " + result.error().message);
        return false;
    }

    bool requireResult(const ggtool::script::Result& result, const char* label) {
        if (result) return true;
        fail(std::string(label) + ": " + result.error().message);
        return false;
    }

    void checkRows(const char* label, const rt::ResultList& rows,
                   const std::vector<std::size_t>& offsets,
                   const std::vector<std::uint32_t>& flags,
                   std::size_t base) {
        bool same = rows.size() == offsets.size() && flags.size() == offsets.size();
        for (std::size_t i = 0; same && i < offsets.size(); ++i) {
            same = rows[i].address == static_cast<double>(base + offsets[i])
                    && rows[i].flags == static_cast<double>(flags[i]);
        }
        out += label;
        out += same ? " OK rows=" : " FAIL rows=";
        for (std::size_t i = 0; i < rows.size(); ++i) {
            if (i) out.push_back(',');
            const double address = rows[i].address;
            if (address >= static_cast<double>(base)
                    && address < static_cast<double>(base + kMapSize)) {
                char buffer[32];
                std::snprintf(buffer, sizeof(buffer), "+0x%llx/f%u/v%.9g",
                              static_cast<unsigned long long>(address - base),
                              static_cast<unsigned>(rows[i].flags), rows[i].value);
                out += buffer;
            } else {
                char buffer[64];
                std::snprintf(buffer, sizeof(buffer), "OUTSIDE:0x%llx/f%u/v%.9g",
                              static_cast<unsigned long long>(address),
                              static_cast<unsigned>(rows[i].flags), rows[i].value);
                out += buffer;
            }
        }
        if (!same) {
            ok = false;
            out += " expected=";
            for (std::size_t i = 0; i < offsets.size(); ++i) {
                if (i) out.push_back(',');
                char buffer[32];
                std::snprintf(buffer, sizeof(buffer), "+0x%zx/f%u", offsets[i], flags[i]);
                out += buffer;
            }
        }
        out.push_back('\n');
    }
};

std::vector<std::size_t> offsets(std::initializer_list<std::size_t> values) {
    return std::vector<std::size_t>(values);
}

std::vector<std::uint32_t> tags(std::initializer_list<std::uint32_t> values) {
    return std::vector<std::uint32_t>(values);
}

bool containsLineRange(std::uintptr_t address, std::uintptr_t size, bool file) {
    std::ifstream input("/proc/self/maps");
    std::string line;
    while (std::getline(input, line)) {
        unsigned long long start = 0, end = 0;
        if (std::sscanf(line.c_str(), "%llx-%llx", &start, &end) != 2) continue;
        if (address >= start && address + size <= end) {
            const bool hasSlash = line.find('/') != std::string::npos;
            return file ? hasSlash : !hasSlash;
        }
    }
    return false;
}

}  // namespace

extern "C" JNIEXPORT void JNICALL
Java_mituran_gglua_tool_cppstudio_GgLuaFixture_reset(JNIEnv*, jclass) {
    resetMemory();
}

extern "C" JNIEXPORT jstring JNICALL
Java_mituran_gglua_tool_cppstudio_GgLuaFixture_snapshot(JNIEnv* env, jclass) {
    const std::string text = snapshotText();
    return env->NewStringUTF(text.c_str());
}

extern "C" JNIEXPORT jstring JNICALL
Java_mituran_gglua_tool_cppstudio_GgLuaFixture_regionInfo(JNIEnv* env, jclass) {
    ensureMapping();
    char buffer[256];
    if (gMap == nullptr) {
        std::snprintf(buffer, sizeof(buffer), "mmap failed");
    } else {
        const std::uintptr_t base = reinterpret_cast<std::uintptr_t>(gMap);
        const std::uintptr_t file = reinterpret_cast<std::uintptr_t>(&gGgluaFileDecoy[0]);
        std::snprintf(buffer, sizeof(buffer),
                      "mmap=0x%llx size=0x%zx anonymous=%s file=0x%llx fileBacked=%s",
                      static_cast<unsigned long long>(base), kMapSize,
                      containsLineRange(base, kMapSize, false) ? "yes" : "no",
                      static_cast<unsigned long long>(file),
                      containsLineRange(file, sizeof(gGgluaFileDecoy), true) ? "yes" : "no");
    }
    return env->NewStringUTF(buffer);
}

extern "C" JNIEXPORT jstring JNICALL
Java_mituran_gglua_tool_cppstudio_GgLuaFixture_readCheck(JNIEnv* env, jclass) {
    namespace gs = ggtool::script::search;
    gs::detail::Backend& backend = gs::detail::defaultBackend();
    std::vector<gs::Region> regions;
    std::string error;
    std::string out;
    char line[768];
    if (!backend.ready(error) || !backend.snapshot(regions, error)) {
        return env->NewStringUTF(("readCheck setup failed: " + error).c_str());
    }
    std::vector<unsigned char> buffer(64 * 1024);
    std::size_t selected = 0, good = 0, failed = 0;
    std::uint64_t goodBytes = 0;
    for (const gs::Region& region : regions) {
        if (!gs::detail::isReadable(region) || !gs::detail::isWritable(region)) continue;
        const gs::RegionMask mask = gs::kRegionAnonymous | gs::kRegionAshmem;
        if (!gs::detail::regionMatchesMask(region, mask)) continue;
        ++selected;
        std::uintptr_t cursor = region.start;
        bool regionGood = true;
        while (cursor < region.end) {
            const std::size_t length = std::min<std::size_t>(buffer.size(), region.end - cursor);
            const gs::detail::ReadResult read = backend.read(cursor, buffer.data(), length);
            if (read.bytes != length || read.error != 0) {
                ++failed;
                regionGood = false;
                std::snprintf(line, sizeof(line),
                        "READFAIL errno=%d got=%zu/%zu at=+0x%llx base=0x%llx size=0x%zx perm=%s kind=%u path=%.250s\n",
                        read.error, read.bytes, length,
                        static_cast<unsigned long long>(cursor - region.start),
                        static_cast<unsigned long long>(region.start),
                        static_cast<std::size_t>(region.end - region.start),
                        region.permissions.c_str(), static_cast<unsigned>(region.kind),
                        region.path.c_str());
                out += line;
                break;
            }
            if (length > static_cast<std::size_t>(region.end - cursor)) break;
            cursor += length;
        }
        if (regionGood) {
            ++good;
            goodBytes += region.end - region.start;
        }
    }
    std::snprintf(line, sizeof(line), "READCHECK selected=%zu good=%zu failed=%zu goodBytes=%llu\n",
                  selected, good, failed, static_cast<unsigned long long>(goodBytes));
    out += line;

    // Also run the exact group-search read pattern through a logging backend.
    // A map can be readable in a direct pass and still disappear during a
    // multi-second scan because ART/GC threads are running.
    class LoggingBackend final : public gs::detail::Backend {
    public:
        gs::detail::Backend& inner;
        std::vector<gs::Region> regions;
        std::string failures;
        std::size_t failureCount = 0;
        explicit LoggingBackend(gs::detail::Backend& value) : inner(value) {}
        bool ready(std::string& errorText) override { return inner.ready(errorText); }
        bool snapshot(std::vector<gs::Region>& maps, std::string& errorText) override {
            return inner.snapshot(maps, errorText);
        }
        gs::detail::ReadResult read(std::uintptr_t address, void* output, std::size_t length) override {
            const gs::detail::ReadResult result = inner.read(address, output, length);
            if (result.bytes != length || result.error != 0) {
                ++failureCount;
                char item[600];
                const gs::Region* hit = nullptr;
                for (const gs::Region& region : regions) {
                    if (address >= region.start && address < region.end) { hit = &region; break; }
                }
                std::snprintf(item, sizeof(item),
                        "SEARCHFAIL errno=%d got=%zu/%zu at=0x%llx region=%.240s perm=%s\n",
                        result.error, result.bytes, length,
                        static_cast<unsigned long long>(address),
                        hit ? hit->path.c_str() : "missing",
                        hit ? hit->permissions.c_str() : "?");
                failures += item;
                if (failureCount > 64) return result;
            }
            return result;
        }
    };
    std::vector<gs::Region> fresh;
    if (backend.snapshot(fresh, error)) {
        std::vector<gs::Region> chosen;
        for (const gs::Region& region : fresh) {
            if (!gs::detail::isReadable(region) || !gs::detail::isWritable(region)) continue;
            if (!gs::detail::regionMatchesMask(region, gs::kRegionAnonymous | gs::kRegionAshmem))
                continue;
            chosen.push_back(region);
        }
        LoggingBackend wrapper(backend);
        wrapper.regions = chosen;
        gs::Limits limits;
        limits.maxHits = gs::kHardMaxHits;
        limits.maxBytes = gs::kHardMaxBytes;
        limits.deadline = std::chrono::milliseconds(gs::kHardMaxDeadlineMs);
        auto parsed = gs::parseGroup("165;30", gs::ValueType::F32);
        if (!parsed) {
            out += "SEARCHDIAG parse failed: " + parsed.error().message + "\n";
        } else {
            auto session = gs::detail::beginGroupWithBackend(
                    gs::SearchSpace::fromRegions(std::move(chosen)), parsed.value(),
                    gs::Alignment::Natural, limits, wrapper);
            if (!session) {
                out += "SEARCHDIAG begin failed: " + session.error().message + "\n";
            } else {
                const gs::SearchSummary s = session.value().summary();
                std::snprintf(line, sizeof(line),
                        "SEARCHDIAG stop=%s complete=%s candidates=%zu scanned=%zu/%zu read=%llu readErrors=%zu elapsedMs=%llu\n",
                        rt::detail::searchStopName(s.stopReason),
                        s.completeness == gs::Completeness::Complete ? "yes" : "no",
                        s.currentCount, s.regionsScanned, s.regionsSelected,
                        static_cast<unsigned long long>(s.bytesRead), s.readErrors,
                        static_cast<unsigned long long>(s.elapsedMicros / 1000));
                out += line;
            }
            out += wrapper.failures;
        }
    }
    return env->NewStringUTF(out.c_str());
}

extern "C" JNIEXPORT jstring JNICALL
Java_mituran_gglua_tool_cppstudio_GgLuaFixture_probe(JNIEnv* env, jclass) {
    resetMemory();
    if (gMap == nullptr) return env->NewStringUTF("FAIL mmap");
    const std::size_t base = reinterpret_cast<std::size_t>(gMap);
    Probe p;
    auto finish = [&]() -> jstring {
        p.out += p.ok ? "PREFLIGHT PASS" : "PREFLIGHT FAIL";
        return env->NewStringUTF(p.out.c_str());
    };

    {
        rt::Context runtime;
        if (p.requireResult(runtime.searchNumber("165;30", rt::kTypeFloat, false,
                rt::kSignEqual, 0, -1, 0), "a.group search")) {
            auto rows = runtime.getResults(0);
            if (p.require(rows, "a.group rows"))
                p.checkRows("a.group", rows.value(),
                    offsets({kA1, kA1 + 4, kA1 + 8, kA2, kA2 + 4}),
                    tags({16, 16, 16, 16, 16}), base);
        }
        if (p.requireResult(runtime.searchNumber("30", rt::kTypeFloat, false,
                rt::kSignEqual, 0, -1, 0), "a.refine search")) {
            auto rows = runtime.getResults(10);
            if (p.require(rows, "a.refine rows"))
                p.checkRows("a.refine", rows.value(),
                    offsets({kA1 + 4, kA1 + 8, kA2 + 4}),
                    tags({16, 16, 16}), base);
        }
    }
    if (!p.ok) return finish();

    {
        rt::Context runtime;
        if (p.requireResult(runtime.searchNumber("25;3;3F;0.0002F", rt::kTypeDword,
                false, rt::kSignEqual, 0, -1, 0), "b1.group search")) {
            auto rows = runtime.getResults(0);
            if (p.require(rows, "b1.group rows"))
                p.checkRows("b1.group", rows.value(),
                    offsets({kB1, kB1 + 4, kB1 + 8, kB1 + 12}),
                    tags({4, 4, 16, 16}), base);
        }
        if (p.requireResult(runtime.searchNumber("3", rt::kTypeFloat, false,
                rt::kSignEqual, 0, -1, 0), "b1.refine search")) {
            auto rows = runtime.getResults(10);
            if (p.require(rows, "b1.refine rows"))
                p.checkRows("b1.refine", rows.value(), offsets({kB1 + 8}),
                    tags({16}), base);
        }
        (void)runtime.clearResults();
        if (p.requireResult(runtime.searchNumber("25;3;12;0.0002F", rt::kTypeDword,
                false, rt::kSignEqual, 0, -1, 0), "b2.group search")) {
            auto rows = runtime.getResults(0);
            if (p.require(rows, "b2.group rows"))
                p.checkRows("b2.group", rows.value(),
                    offsets({kB2, kB2 + 4, kB2 + 8, kB2 + 12}),
                    tags({4, 4, 4, 16}), base);
        }
        if (p.requireResult(runtime.searchNumber("12", rt::kTypeDword, false,
                rt::kSignEqual, 0, -1, 0), "b2.refine search")) {
            auto rows = runtime.getResults(10);
            if (p.require(rows, "b2.refine rows"))
                p.checkRows("b2.refine", rows.value(), offsets({kB2 + 8}),
                    tags({4}), base);
        }
        (void)runtime.clearResults();
        if (p.requireResult(runtime.searchNumber("180;55", rt::kTypeDword, false,
                rt::kSignEqual, 0, -1, 0), "b3.group search")) {
            auto rows = runtime.getResults(0);
            if (p.require(rows, "b3.group rows"))
                p.checkRows("b3.group", rows.value(), offsets({kB3, kB3 + 4}),
                    tags({4, 4}), base);
        }
        if (p.requireResult(runtime.searchNumber("180", rt::kTypeDword, false,
                rt::kSignEqual, 0, -1, 0), "b3.refine search")) {
            auto rows = runtime.getResults(10);
            if (p.require(rows, "b3.refine rows"))
                p.checkRows("b3.refine", rows.value(), offsets({kB3}),
                    tags({4}), base);
        }
    }
    if (!p.ok) return finish();

    {
        rt::Context runtime;
        if (p.requireResult(runtime.searchNumber("-9999", rt::kTypeDword, false,
                rt::kSignEqual, 0, -1, 0), "c.search")) {
            std::vector<std::size_t> wanted;
            std::vector<std::uint32_t> types;
            for (std::size_t i = 0; i < 20; ++i) {
                wanted.push_back(kC + i * 16);
                types.push_back(4);
            }
            auto rows = runtime.getResults(20);
            if (p.require(rows, "c.rows"))
                p.checkRows("c.load20", rows.value(), wanted, types, base);
            const std::int64_t count = runtime.getResultsCount();
            if (count < 22) {
                p.fail("c.count expected at least 22 fixture candidates, actual="
                        + std::to_string(count));
            } else if (count > 22) {
                // Additional genuine occurrences elsewhere in the process are
                // fine as long as they sort after the fixture: getResults(20)
                // above proved that none of them occupy the loaded prefix.
                p.out += "c.extra_candidates=" + std::to_string(count - 22)
                        + " after fixture; not part of loaded first 20\n";
            }
        }
    }
    if (!p.ok) return finish();

    {
        rt::Context runtime;
        if (p.requireResult(runtime.setRanges(rt::kRegionJavaHeap), "d.setRanges")
                && p.requireResult(runtime.searchNumber("360;0;0;1;-1;1;2;2;0",
                        rt::kTypeFloat, false, rt::kSignEqual, 0, -1, 0), "d.group search")) {
            auto rows = runtime.getResults(0);
            if (p.require(rows, "d.group rows")) {
                std::vector<std::size_t> wanted;
                std::vector<std::uint32_t> types;
                for (std::size_t i = 0; i < 9; ++i) {
                    wanted.push_back(kD + i * 4);
                    types.push_back(16);
                }
                p.checkRows("d.group", rows.value(), wanted, types, base);
            }
        }
        if (p.requireResult(runtime.searchNumber("1", rt::kTypeFloat, false,
                rt::kSignEqual, 0, -1, 0), "d.refine search")) {
            auto rows = runtime.getResults(14);
            if (p.require(rows, "d.refine rows"))
                p.checkRows("d.refine", rows.value(),
                    offsets({kD + 12, kD + 20}), tags({16, 16}), base);
        }
    }
    if (!p.ok) return finish();

    return finish();
}

extern "C" JNIEXPORT void JNICALL
Java_mituran_gglua_tool_cppstudio_GgLuaFixture_release(JNIEnv*, jclass) {
    if (gMap != nullptr) {
        ::munmap(gMap, kMapSize);
        gMap = nullptr;
    }
}
