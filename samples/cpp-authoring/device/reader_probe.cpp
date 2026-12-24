#include "ggsearch.h"

#include <cerrno>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <string>
#include <sys/mman.h>
#include <unistd.h>
#include <vector>

namespace gg = ggtool::script;

int main() {
    auto& backend = gg::search::detail::defaultBackend();
    std::string error;
    if (!backend.ready(error)) {
        std::printf("READER FAIL ready: %s\n", error.c_str());
        return 1;
    }
    int ok = 1;
    const long pageValue = ::sysconf(_SC_PAGESIZE);
    const std::size_t page = pageValue > 0 ? static_cast<std::size_t>(pageValue) : 4096ul;
    void* raw = ::mmap(nullptr, page * 3, PROT_READ | PROT_WRITE,
                       MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    if (raw == MAP_FAILED) {
        std::printf("READER FAIL mmap errno=%d\n", errno);
        return 1;
    }
    const std::uintptr_t start = reinterpret_cast<std::uintptr_t>(raw);
    auto* bytes = static_cast<unsigned char*>(raw);
    constexpr std::uint32_t kValue = 0x8A5C39E7u;
    std::memcpy(bytes + 4, &kValue, sizeof(kValue));
    gg::search::SearchSpec spec;
    spec.type = gg::search::ValueType::U32;
    spec.condition = gg::search::Condition{gg::search::Compare::Eq, gg::search::Value(kValue), std::nullopt};
    spec.limits.maxHits = 16;
    spec.limits.maxBytes = page;
    spec.limits.deadline = std::chrono::milliseconds(2000);
    auto space = gg::search::SearchSpace::addresses({{start, start + page}});
    if (!space) {
        std::printf("READER FAIL addresses: %s\n", space.error().message.c_str());
        return 1;
    }
    auto found = gg::search::Session::begin(std::move(space).value(), spec);
    if (!found) {
        std::printf("READER FAIL anon begin: %s\n", found.error().message.c_str());
        return 1;
    }
    gg::search::Session session = std::move(found).value();
    const auto summary = session.summary();
    const auto hit = session.page(0, 4);
    const bool anonOk = summary.completeness == gg::search::Completeness::Complete
            && summary.currentCount == 1 && hit && hit.value().hits.size() == 1
            && hit.value().hits.front().address == start + 4;
    std::printf("READER anon=%s count=%zu bytes=%llu regions=%zu/%zu\n",
                anonOk ? "PASS" : "FAIL", summary.currentCount,
                static_cast<unsigned long long>(summary.bytesRead),
                summary.regionsScanned, summary.regionsSelected);
    ok = ok && anonOk;

    std::memset(raw, 0, page);
    std::memcpy(bytes + 12, &kValue, sizeof(kValue));
    if (::mprotect(raw, page, PROT_READ) != 0) {
        std::printf("READER FAIL mprotect: errno=%d\n", errno);
        return 1;
    }
    gg::search::SearchSpec readOnlySpec = spec;
    readOnlySpec.limits.maxBytes = page;
    auto roSpace = gg::search::SearchSpace::addresses({{start, start + page}});
    if (!roSpace) {
        std::printf("READER FAIL ro addresses: %s\n", roSpace.error().message.c_str());
        return 1;
    }
    auto roFound = gg::search::Session::begin(std::move(roSpace).value(), readOnlySpec);
    if (!roFound) {
        std::printf("READER FAIL ro begin: %s\n", roFound.error().message.c_str());
        return 1;
    }
    const auto roSummary = roFound.value().summary();
    const auto roHit = roFound.value().page(0, 4);
    const bool roOk = roSummary.completeness == gg::search::Completeness::Complete
            && roSummary.currentCount == 1 && roHit && roHit.value().hits.size() == 1
            && roHit.value().hits.front().address == start + 12;
    std::printf("READER read_only=%s count=%zu\n", roOk ? "PASS" : "FAIL", roSummary.currentCount);
    ok = ok && roOk;

    unsigned char scratch[16] = {};
    auto before = backend.read(start + 12, scratch, sizeof(scratch));
    bool beforeOk = before.bytes == sizeof(scratch) && std::memcmp(scratch, bytes + 12, 16) == 0;
    if (::munmap(raw, page * 3) != 0) {
        std::printf("READER FAIL munmap: errno=%d\n", errno);
        return 1;
    }
    auto after = backend.read(start + 12, scratch, sizeof(scratch));
    bool afterOk = after.bytes == 0 && after.error != 0;
    std::printf("READER stale_pre_munmap=%s stale_post_munmap=%s bytes=%zu errno=%d\n",
                beforeOk ? "PASS" : "FAIL", afterOk ? "PASS" : "FAIL",
                after.bytes, after.error);
    ok = ok && beforeOk && afterOk;

    std::vector<gg::search::Region> maps;
    if (!backend.snapshot(maps, error)) {
        std::printf("READER FAIL maps: %s\n", error.c_str());
        return 1;
    }
    std::size_t readable = 0, writable = 0, executable = 0, anonymous = 0, stack = 0;
    for (const auto& region : maps) {
        if (gg::search::detail::isReadable(region)) ++readable;
        if (gg::search::detail::isWritable(region)) ++writable;
        if (gg::search::detail::isExecutable(region)) ++executable;
        if (region.kind == gg::search::RegionKind::Anonymous) ++anonymous;
        if (region.kind == gg::search::RegionKind::Stack) ++stack;
    }
    std::printf("READER maps=%s total=%zu readable=%zu writable=%zu executable=%zu anonymous=%zu stack=%zu\n",
                maps.empty() ? "FAIL" : "PASS", maps.size(), readable, writable, executable, anonymous, stack);
    ok = ok && !maps.empty() && readable > 0 && stack > 0;
    std::printf("READER RESULT=%s\n", ok ? "PASS" : "FAIL");
    return ok ? 0 : 1;
}
