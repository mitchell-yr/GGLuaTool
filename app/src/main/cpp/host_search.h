#ifndef GGTOOL_HOST_SEARCH_H
#define GGTOOL_HOST_SEARCH_H

// Loader <-> host-search-manager hooks.  This header is C and C++ compatible;
// the module-facing ABI lives in app/src/main/assets/cpp_sdk/gghost.h.

#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

// Bracket a gg_module_run_v1 invocation.  The manager attributes begin/refine/
// page/cancel calls made on this thread to (module_path, load_id).  The path
// must stay valid for the duration of the invocation; the loader owns it in
// ModuleEntry.  Calls must be paired on the same thread.
void ggtool_host_scope_enter(const char *module_path, uint64_t load_id);
void ggtool_host_scope_leave(void);

// Drop every handle owned by one module load (cancel queued/running jobs).
// Tokens of that owner become invalid immediately; workers never execute
// module code, so this is safe before dlclose.  No-op when the owner has no
// handles.  Called by the loader before a future unload; harmless otherwise.
void ggtool_host_revoke_owner(const char *module_path, uint64_t load_id);

// Drop every handle of every owner but keep the manager usable (cancels all
// queued/running jobs).  Intended for a host-side reset/teardown control.
void ggtool_host_clear_all(void);

// Final teardown of the current manager: cancel everything and join the
// worker/sweeper threads.  A later host-search call lazily creates a fresh
// manager.  Call only from a thread that is not a search worker and not while
// a module invocation is in progress.  Process exit deliberately does not call
// this (the manager is leaked so no static destructor joins threads at exit).
void ggtool_host_shutdown(void);

#ifdef __cplusplus
}
#endif

#endif // GGTOOL_HOST_SEARCH_H
