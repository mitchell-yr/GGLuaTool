// Read-only Android self-process throughput check for the public ggsearch API.
// Build with the NDK and run through adb; it prints only counts/timings, never
// candidate addresses or values from another process.
#include "ggsearch.h"

#include <algorithm>
#include <chrono>
#include <cerrno>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <fcntl.h>
#include <string>
#include <sys/mman.h>
#include <unistd.h>
#include <vector>

namespace gg = ggtool::script;

#if defined(__aarch64__)
#define GG_BENCH_ABI "arm64-v8a"
#elif defined(__x86_64__)
#define GG_BENCH_ABI "x86_64"
#else
#define GG_BENCH_ABI "unknown"
#endif

namespace {

std::string statusField(const char* wanted) {
    FILE* file = std::fopen("/proc/self/status", "r");
    if (!file) return "?";
    char line[256];
    std::string value = "?";
    while (std::fgets(line, sizeof(line), file)) {
        if (std::strncmp(line, wanted, std::strlen(wanted)) == 0) {
            value = line + std::strlen(wanted);
            while (!value.empty() && (value.front() == ' ' || value.front() == '\t')) value.erase(value.begin());
            while (!value.empty() && (value.back() == '\n' || value.back() == '\r')) value.pop_back();
            break;
        }
    }
    std::fclose(file);
    return value;
}

void report(const char* name, const gg::search::SearchSummary& summary, std::uint64_t wallMicros) {
    const double seconds = std::max(1.0, static_cast<double>(wallMicros)) / 1000000.0;
    const double mib = static_cast<double>(summary.bytesRead) / (1024.0 * 1024.0);
    std::printf("BENCH name=%s complete=%s stop=%u candidates=%zu bytes=%llu "
                "wall_us=%llu session_us=%llu mib_per_sec=%.2f read_errors=%zu\n",
                name, summary.completeness == gg::search::Completeness::Complete ? "yes" : "no",
                static_cast<unsigned>(summary.stopReason), summary.currentCount,
                static_cast<unsigned long long>(summary.bytesRead),
                static_cast<unsigned long long>(wallMicros),
                static_cast<unsigned long long>(summary.elapsedMicros), mib / seconds,
                summary.readErrors);
}

} // namespace

int main() {
    const std::size_t size = 64ull * 1024ull * 1024ull;
    void* raw = ::mmap(nullptr, size, PROT_READ | PROT_WRITE,
                       MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    if (raw == MAP_FAILED) { std::printf("BENCH FAIL mmap errno=%d\n", errno); return 1; }
    std::memset(raw, 0, size);
    const std::uintptr_t start = reinterpret_cast<std::uintptr_t>(raw);
    constexpr std::uint32_t kNeedle = 0x6A09E667u;
    const std::size_t offset = size - 8;
    std::memcpy(static_cast<unsigned char*>(raw) + offset, &kNeedle, sizeof(kNeedle));
    std::printf("BENCH device_abi=" GG_BENCH_ABI " mapping_bytes=%zu alignment_base=%llu\n", size,
                static_cast<unsigned long long>(start % 16));
    std::printf("BENCH rss_before_kib=%s hwm_before_kib=%s\n",
                statusField("VmRSS:").c_str(), statusField("VmHWM:").c_str());
    bool ok = true;
    const char* names[] = {"natural_u32", "byte_u32", "masked_bytes"};
    for (const char* name : names) {
        auto space = gg::search::SearchSpace::addresses({{start, start + size}});
        if (!space) { std::printf("BENCH FAIL space: %s\n", space.error().message.c_str()); return 1; }
        gg::search::SearchSpec spec;
        spec.type = gg::search::ValueType::U32;
        spec.condition.compare = gg::search::Compare::Eq;
        spec.condition.first = gg::search::Value(kNeedle);
        spec.alignment = gg::Alignment::Natural;
        spec.limits.maxHits = 64;
        // Chunk overlap is real read work and counts in maxBytes.
        spec.limits.maxBytes = size + 4096;
        spec.limits.deadline = std::chrono::milliseconds(60000);
        if (std::strcmp(name, "byte_u32") == 0) spec.alignment = gg::Alignment::Byte;
        const auto wallStart = std::chrono::steady_clock::now();
        gg::search::ResultValue<gg::search::Session> result = std::strcmp(name, "masked_bytes") == 0
                ? gg::search::Session::beginBytes(std::move(space).value(),
                        gg::search::BytePattern{{0x67, 0xE6, 0x09, 0x6A}, {0xFF, 0xFF, 0x0F, 0xFF}},
                        gg::Alignment::Byte, spec.limits)
                : gg::search::Session::begin(std::move(space).value(), spec);
        const auto wallMicros = static_cast<std::uint64_t>(
                std::chrono::duration_cast<std::chrono::microseconds>(
                        std::chrono::steady_clock::now() - wallStart).count());
        if (!result) {
            std::printf("BENCH FAIL name=%s code=%d message=%s\n", name,
                        static_cast<int>(result.error().code), result.error().message.c_str());
            ok = false;
            continue;
        }
        gg::search::Session session = std::move(result).value();
        const gg::search::SearchSummary summary = session.summary();
        report(name, summary, wallMicros);
        ok = ok && summary.completeness == gg::search::Completeness::Complete
                && summary.currentCount == 1 && summary.bytesRead >= size
                && summary.readErrors == 0;
        const auto page = session.page(0, 4);
        if (!page || page.value().hits.size() != 1
                || page.value().hits.front().address != start + offset) {
            std::printf("BENCH FAIL %s hit mismatch\n", name);
            ok = false;
        }
    }
    std::printf("BENCH rss_after_kib=%s hwm_after_kib=%s\n",
                statusField("VmRSS:").c_str(), statusField("VmHWM:").c_str());
    ::munmap(raw, size);
    std::printf("BENCH RESULT=%s\n", ok ? "PASS" : "FAIL");
    return ok ? 0 : 1;
}
