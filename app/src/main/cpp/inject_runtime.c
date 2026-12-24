#include <dlfcn.h>
#include <jni.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

typedef int (*gg_run_fn)(const char *, char **);
typedef void (*gg_free_fn)(char *);

typedef struct ModuleEntry {
    char *path;
    void *handle;
    gg_run_fn run;
    gg_free_fn release;
    struct ModuleEntry *next;
} ModuleEntry;

static pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER;
static ModuleEntry *modules = NULL;

static void throw_io(JNIEnv *env, const char *message) {
    jclass type = (*env)->FindClass(env, "java/lang/IllegalStateException");
    if (type) (*env)->ThrowNew(env, type, message);
}

static int find_module(const char *path, gg_run_fn *run, gg_free_fn *release,
                       char *error, size_t error_size) {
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
        entry->next = modules;
        modules = entry;
    }
    *run = entry->run;
    *release = entry->release;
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
    char error[512];
    error[0] = '\0';
    jstring result = NULL;
    int found = find_module(path, &run, &release, error, sizeof(error));
    if (!found) {
        throw_io(env, error);
        goto done;
    }

    char *output = NULL;
    int rc = run(input, &output);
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
