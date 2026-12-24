// Minimal stand-in for inject_runtime.c's loader on a real Android device.
// Usage: host_probe_driver <libggtool_runtime.so> <libhost_probe.so> <action>...
// It loads the runtime and the module, brackets gg_module_run_v1 with the same
// ggtool_host_scope_enter/leave hooks the loader uses, and prints module output.

#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <dlfcn.h>
#include <string>

typedef int (*RunFn)(const char *, char **);
typedef void (*FreeFn)(char *);
typedef void (*ScopeFn)(const char *, std::uint64_t);
typedef void (*LeaveFn)(void);

int main(int argc, char **argv) {
    if (argc < 4) {
        std::fprintf(stderr, "usage: %s <runtime.so> <module.so> <action>...\n", argv[0]);
        return 2;
    }
    void *runtime = dlopen(argv[1], RTLD_NOW | RTLD_LOCAL);
    if (!runtime) {
        std::fprintf(stderr, "dlopen runtime failed: %s\n", dlerror());
        return 2;
    }
    ScopeFn scopeEnter = reinterpret_cast<ScopeFn>(dlsym(runtime, "ggtool_host_scope_enter"));
    LeaveFn scopeLeave = reinterpret_cast<LeaveFn>(dlsym(runtime, "ggtool_host_scope_leave"));
    if (!scopeEnter || !scopeLeave) {
        std::fprintf(stderr, "missing scope hooks in runtime\n");
        return 2;
    }
    void *module = dlopen(argv[2], RTLD_NOW | RTLD_LOCAL);
    if (!module) {
        std::fprintf(stderr, "dlopen module failed: %s\n", dlerror());
        return 2;
    }
    RunFn run = reinterpret_cast<RunFn>(dlsym(module, "gg_module_run_v1"));
    FreeFn release = reinterpret_cast<FreeFn>(dlsym(module, "gg_module_free_v1"));
    if (!run || !release) {
        std::fprintf(stderr, "missing module ABI symbols\n");
        return 2;
    }
    int failed = 0;
    for (int i = 3; i < argc; ++i) {
        char *output = nullptr;
        scopeEnter(argv[2], 1);
        int rc = run(argv[i], &output);
        scopeLeave();
        std::printf("[%s] rc=%d output=%s\n", argv[i], rc, output ? output : "(null)");
        if (rc != 0 || !output || std::strstr(output, "_ok") == nullptr) failed = 1;
        if (output) release(output);
    }
    return failed;
}
