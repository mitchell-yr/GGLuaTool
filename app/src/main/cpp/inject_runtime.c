#include <dlfcn.h>
#include <jni.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "host_search.h"

typedef int (*gg_run_fn)(const char *, char **);
typedef void (*gg_free_fn)(char *);

typedef struct ModuleEntry {
    char *path;
    void *handle;
    gg_run_fn run;
    gg_free_fn release;
    /* Identity of this dlopen iteration, used as the host search owner key
     * together with path.  Never reused; a future unload/reload gets a new id. */
    uint64_t load_id;
    struct ModuleEntry *next;
} ModuleEntry;

static pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER;
static ModuleEntry *modules = NULL;
static uint64_t next_load_id = 0;

static void throw_io(JNIEnv *env, const char *message) {
    jclass type = (*env)->FindClass(env, "java/lang/IllegalStateException");
    if (type) (*env)->ThrowNew(env, type, message);
}

static int find_module(const char *path, gg_run_fn *run, gg_free_fn *release,
                       uint64_t *load_id, char *error, size_t error_size) {
    ModuleEntry *entry = NULL;
    pthread_mutex_lock(&lock);
    for (ModuleEntry *it = modules; it; it = it->next) {
        if (strcmp(it->path, path) == 0) {
            entry = it;
            break;
        }
    }
    if (!entry) {
        dlerror();
        void *handle = dlopen(path, RTLD_NOW | RTLD_LOCAL);
        if (!handle) {
            const char *why = dlerror();
            snprintf(error, error_size, "dlopen failed: %s", why ? why : "unknown");
            pthread_mutex_unlock(&lock);
            return 0;
        }
        void *run_symbol = dlsym(handle, "gg_module_run_v1");
        void *free_symbol = dlsym(handle, "gg_module_free_v1");
        if (!run_symbol || !free_symbol) {
            snprintf(error, error_size, "missing module ABI symbol (%s)",
                     !run_symbol ? "gg_module_run_v1" : "gg_module_free_v1");
            dlclose(handle);
            pthread_mutex_unlock(&lock);
            return 0;
        }
        entry = (ModuleEntry *)calloc(1, sizeof(ModuleEntry));
        if (!entry) {
            snprintf(error, error_size, "out of memory");
            dlclose(handle);
            pthread_mutex_unlock(&lock);
            return 0;
        }
        entry->path = strdup(path);
        if (!entry->path) {
            snprintf(error, error_size, "out of memory");
            free(entry);
            dlclose(handle);
            pthread_mutex_unlock(&lock);
            return 0;
        }
        memcpy(&entry->run, &run_symbol, sizeof(run_symbol));
        memcpy(&entry->release, &free_symbol, sizeof(free_symbol));
        entry->handle = handle;
        entry->load_id = ++next_load_id;
        entry->next = modules;
        modules = entry;
    }
    *run = entry->run;
    *release = entry->release;
    *load_id = entry->load_id;
    pthread_mutex_unlock(&lock);
    return 1;
}

JNIEXPORT jstring JNICALL
Java_com_ggtool_inject_ModuleRuntime_invoke(JNIEnv *env, jclass ignored,
                                           jstring path_value, jstring input_value) {
    (void)ignored;
    if (!path_value || !input_value) {
        throw_io(env, "module path and input are required");
        return NULL;
    }
    const char *path = (*env)->GetStringUTFChars(env, path_value, NULL);
    const char *input = (*env)->GetStringUTFChars(env, input_value, NULL);
    if (!path || !input) {
        if (path) (*env)->ReleaseStringUTFChars(env, path_value, path);
        if (input) (*env)->ReleaseStringUTFChars(env, input_value, input);
        throw_io(env, "cannot read JNI string");
        return NULL;
    }

    gg_run_fn run = NULL;
    gg_free_fn release = NULL;
    uint64_t load_id = 0;
    char error[512];
    error[0] = '\0';
    jstring result = NULL;
    int found = find_module(path, &run, &release, &load_id, error, sizeof(error));
    if (!found) {
        throw_io(env, error);
        goto done;
    }

    char *output = NULL;
    /* Attribute every host handle call made by this invocation to the module
     * load that is running.  The scope is thread-local and must be cleared on
     * every return path before this JNI call ends. */
    ggtool_host_scope_enter(path, load_id);
    int rc = run(input, &output);
    ggtool_host_scope_leave();
    if (rc != 0) {
        const char *reason = rc == 1 ? "invalid arguments"
                            : rc == 2 ? "C++ exception in gg_user_entry"
                            : rc == 3 ? "out of memory"
                            : "unknown module error";
        snprintf(error, sizeof(error), "module entry failed: %s (rc=%d)", reason, rc);
        if (output) release(output);
        throw_io(env, error);
    } else if (!output) {
        throw_io(env, "module returned no output");
    } else {
        result = (*env)->NewStringUTF(env, output);
        release(output);
    }

done:
    (*env)->ReleaseStringUTFChars(env, path_value, path);
    (*env)->ReleaseStringUTFChars(env, input_value, input);
    return result;
}

/* Host-side lifecycle hooks exposed to ModuleRuntime (revokeHostSearch is
 * called from the overlay stop path; shutdownHostSearch is an explicit final
 * teardown).  Module calls (begin/refine/page/cancel) do not use JNI at all. */

/* Drop every live host search handle of the currently loaded modules without
 * unloading them.  OFF is not an unload: callers decide whether a policy that
 * stops modules should also revoke their handles. */
JNIEXPORT void JNICALL
Java_com_ggtool_inject_ModuleRuntime_revokeHostSearch(JNIEnv *env, jclass ignored) {
    (void)env;
    (void)ignored;
    pthread_mutex_lock(&lock);
    /* Manager code never takes the loader lock, so loader -> manager is the
     * only lock order. */
    for (ModuleEntry *it = modules; it; it = it->next)
        ggtool_host_revoke_owner(it->path, it->load_id);
    pthread_mutex_unlock(&lock);
}

/* Final teardown of the current manager (cancel all, join worker/sweeper).
 * A later host search call lazily creates a fresh manager. */
JNIEXPORT void JNICALL
Java_com_ggtool_inject_ModuleRuntime_shutdownHostSearch(JNIEnv *env, jclass ignored) {
    (void)env;
    (void)ignored;
    ggtool_host_shutdown();
}
