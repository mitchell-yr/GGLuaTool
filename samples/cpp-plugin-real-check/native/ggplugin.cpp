#include <jni.h>

#include <android/log.h>
#include <string>
#include <unistd.h>

namespace {
constexpr const char *TAG = "GGToolBridge";

// This stands in for the wrapper the compiler service will generate around
// user code. It deliberately returns data so the full chain is observable.
int gg_user_entry(const std::string &input, std::string &output) {
    output = "native-cpp-ok pid=" + std::to_string(getpid()) + " input=" + input;
    return 0;
}

jstring native_run(JNIEnv *env, jclass, jstring input) {
    if (input == nullptr) return nullptr;
    const char *utf = env->GetStringUTFChars(input, nullptr);
    if (utf == nullptr) return nullptr;
    std::string result;
    try {
        int rc = gg_user_entry(utf, result);
        result += " rc=" + std::to_string(rc);
        __android_log_print(ANDROID_LOG_INFO, TAG, "native_run result=%s", result.c_str());
    } catch (...) {
        env->ReleaseStringUTFChars(input, utf);
        return env->NewStringUTF("native-cpp-error");
    }
    env->ReleaseStringUTFChars(input, utf);
    return env->NewStringUTF(result.c_str());
}

JNINativeMethod kMethods[] = {
        {const_cast<char *>("run"),
         const_cast<char *>("(Ljava/lang/String;)Ljava/lang/String;"),
         reinterpret_cast<void *>(native_run)},
};
}  // namespace

extern "C" __attribute__((visibility("default"))) jint JNI_OnLoad(JavaVM *vm, void *) {
    JNIEnv *env = nullptr;
    if (vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) != JNI_OK || env == nullptr) {
        return JNI_ERR;
    }
    jclass bridge = env->FindClass("com/ggtool/bridge/NativeBridge");
    if (bridge == nullptr) return JNI_ERR;
    if (env->RegisterNatives(bridge, kMethods, 1) != 0) return JNI_ERR;
    __android_log_print(ANDROID_LOG_INFO, TAG, "JNI_OnLoad registered NativeBridge.run");
    return JNI_VERSION_1_6;
}
