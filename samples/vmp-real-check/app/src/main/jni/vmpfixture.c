#include <jni.h>
#include <stdint.h>
#include "com_ggtool_vmpfixture_NativeFixture.h"

/*
 * These two arrays live in the loaded library's writable .data segment.
 * Keep the target and shadow values independent; reset() must not introduce
 * a static initializer copy elsewhere in the .so.
 *
 * Target: 1121;555;79;888;2468;1357 (0x4f == 79)
 * Shadow: 1100;600;100;900;2500;1400
 * For 8-bit buckets every shadow value is in the SAME bucket as the target
 * value at that position, but none of those tuples exactly equals the target.
 */
__attribute__((used, visibility("default"), aligned(64)))
volatile uint32_t ggs_vmp_target[6] = {1121u, 555u, 79u, 888u, 2468u, 1357u};

__attribute__((used, visibility("default"), aligned(64)))
volatile uint32_t ggs_vmp_shadow[6] = {1100u, 600u, 100u, 900u, 2500u, 1400u};

JNIEXPORT jint JNICALL Java_com_ggtool_vmpfixture_NativeFixture_read
  (JNIEnv *env, jclass type, jint index)
{
    (void)env;
    (void)type;
    if (index >= 0 && index < 6) return (jint)ggs_vmp_target[index];
    if (index >= 6 && index < 12) return (jint)ggs_vmp_shadow[index - 6];
    return 0;
}

JNIEXPORT void JNICALL Java_com_ggtool_vmpfixture_NativeFixture_reset
  (JNIEnv *env, jclass type)
{
    (void)env;
    (void)type;
    ggs_vmp_target[0] = 1121u;
    ggs_vmp_target[1] = 555u;
    ggs_vmp_target[2] = 79u;
    ggs_vmp_target[3] = 888u;
    ggs_vmp_target[4] = 2468u;
    ggs_vmp_target[5] = 1357u;
    ggs_vmp_shadow[0] = 1100u;
    ggs_vmp_shadow[1] = 600u;
    ggs_vmp_shadow[2] = 100u;
    ggs_vmp_shadow[3] = 900u;
    ggs_vmp_shadow[4] = 2500u;
    ggs_vmp_shadow[5] = 1400u;
}

JNIEXPORT jlong JNICALL Java_com_ggtool_vmpfixture_NativeFixture_targetAddress
  (JNIEnv *env, jclass type)
{
    (void)env;
    (void)type;
    return (jlong)(uintptr_t)&ggs_vmp_target[0];
}

JNIEXPORT jlong JNICALL Java_com_ggtool_vmpfixture_NativeFixture_shadowAddress
  (JNIEnv *env, jclass type)
{
    (void)env;
    (void)type;
    return (jlong)(uintptr_t)&ggs_vmp_shadow[0];
}
