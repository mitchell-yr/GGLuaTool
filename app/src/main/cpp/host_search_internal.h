#ifndef GGTOOL_HOST_SEARCH_INTERNAL_H
#define GGTOOL_HOST_SEARCH_INTERNAL_H

// Internal seams of the host search manager.  Not shipped in the module SDK.
// Host tests include this header and compile host_search.cpp with
// -DGGHOST_TESTING; production builds do not include it from module code.

#include "gghost.h"

#include <cstddef>
#include <cstdint>
#include <string>
#include <vector>

namespace gghost {

namespace gs = ggtool::search;

// Serializable equivalent of a SearchSpace description (see gghost.h).
struct SpaceRequest {
    std::uint32_t kind = 0;
    bool includeReadOnly = false;
    std::string moduleName;
    std::uint32_t mask = 0;
    std::uint32_t excludeMask = 0;
    std::vector<gs::AddressRange> ranges;
    std::vector<gs::AddressRange> excludeRanges;
};

// The manager talks to memory only through this interface.  Production binds
// the real M1 Android backend (detail::defaultBackend) and the Android
// SearchSpace constructors; host tests bind a synthetic Backend and clock.
class Environment {
public:
    virtual ~Environment() = default;
    virtual gs::ResultValue<gs::SearchSpace> buildSpace(const SpaceRequest &request) = 0;
    virtual gs::detail::Backend &backend() = 0;
    virtual std::uint64_t nowMs() = 0;
};

// Manager defaults.  These are host safety limits, independent of the M1
// per-search Limits (which the M1 core clamps itself).
struct ManagerLimits {
    std::size_t maxHandlesPerOwner = 4;
    std::size_t maxHandlesTotal = 16;
    std::uint64_t maxMemoryPerOwner = 32ull * 1024 * 1024;
    std::uint64_t maxMemoryTotal = 64ull * 1024 * 1024;
    std::uint64_t idleTtlMs = 60ull * 1000;
    std::uint64_t absoluteTtlMs = 10ull * 60ull * 1000;
    std::uint64_t sweepIntervalMs = 200;
    std::size_t maxTombstones = 1024;
};

inline ManagerLimits defaultManagerLimits() { return ManagerLimits{}; }

namespace testing {

struct Stats {
    std::uint64_t handles = 0;
    std::uint64_t queued = 0;
    std::uint64_t activeJobs = 0;
    std::uint64_t memoryUsed = 0;
    std::uint64_t owners = 0;
    std::uint64_t tombstones = 0;
};

// Test-only hooks, implemented only when host_search.cpp is compiled with
// -DGGHOST_TESTING.  reset() destroys the current manager (if any) and makes
// the next call construct one bound to env and limits; env is owned by the
// caller and must outlive the manager.  Pass env == nullptr to only tear down.
void reset(Environment *env, const ManagerLimits &limits = defaultManagerLimits());
void sweep();
Stats stats();
void shutdown();
// True when a manager instance currently exists (including a created-but-idle
// one).  Lifecycle hooks must not make this true by themselves.
bool exists();

} // namespace testing
} // namespace gghost

#endif // GGTOOL_HOST_SEARCH_INTERNAL_H
