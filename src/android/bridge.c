#include <jni.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include "Messaging.h"

// The app uses standard UTF-8 (including emoji), not JNI modified UTF-8.
#define JNI(name) Java_com_samuelnotfound_tiktokstreaksaver_Native_##name
#define SESSION ((StreakSession *)(intptr_t)ptr)

static char *text(JNIEnv *env, jbyteArray bytes) {
    jsize n = (*env)->GetArrayLength(env, bytes);
    char *s = calloc((size_t)n + 1, 1);
    if (!s) return NULL;
    (*env)->GetByteArrayRegion(env, bytes, 0, n, (jbyte*)s);
    if (memchr(s, 0, n)) { free(s); return NULL; }
    return s;
}
static jbyteArray result(JNIEnv *env, const char *s) {
    if (!s) return NULL;
    jsize len = (jsize)strlen(s);
    jbyteArray a = (*env)->NewByteArray(env, len);
    if (a) (*env)->SetByteArrayRegion(env, a, 0, len, (const jbyte*)s);
    return a;
}
JNIEXPORT jlong JNICALL JNI(open)(JNIEnv *env, jobject obj, jbyteArray cookie) {
    char *s = text(env,cookie);
    StreakSession *session = s ? streak_open(s) : NULL;
    free(s);
    return (jlong)(intptr_t)session;
}
JNIEXPORT void JNICALL JNI(close)(JNIEnv *env, jobject obj, jlong ptr) { streak_close(SESSION); }
JNIEXPORT jbyteArray JNICALL JNI(counts)(JNIEnv *env, jobject obj, jlong ptr, jbyteArray ids) {
    char *s = text(env,ids);
    const char *r = s ? streak_counts(SESSION,s) : NULL;
    free(s);
    return result(env,r);
}
JNIEXPORT jbyteArray JNICALL JNI(profile)(JNIEnv *env, jobject obj, jlong ptr, jbyteArray name, jint fallback) {
    char *s = text(env,name);
    const char *r = s ? streak_profile(SESSION,s,fallback) : NULL;
    free(s);
    return result(env,r);
}
JNIEXPORT jbyteArray JNICALL JNI(directory)(JNIEnv *env, jobject obj, jlong ptr) {
    return result(env, streak_directory(SESSION));
}
JNIEXPORT jbyteArray JNICALL JNI(prepare)(JNIEnv *env, jobject obj, jlong ptr, jbyteArray name, jbyteArray id, jint group, jlong midnight, jint mode, jbyteArray savedDm) {
    char *s = text(env,name), *pin = text(env,id), *dm = text(env,savedDm);
    const char *r = (s && pin && dm) ? streak_prepare(SESSION,s,pin,group,midnight,mode,dm) : NULL;
    free(s); free(pin); free(dm);
    return result(env,r);
}
JNIEXPORT jbyteArray JNICALL JNI(send)(JNIEnv *env,jobject obj,jlong ptr,jbyteArray message) {
    char *s = text(env,message);
    const char *r = s ? streak_send(SESSION,s) : NULL;
    free(s);
    return result(env,r);
}
// Android-only API. Keep the iOS bridging header unchanged.
extern const char *streak_web_target(StreakSession *);
extern const char *streak_confirm_web(StreakSession *, const char *, int64_t);
JNIEXPORT jbyteArray JNICALL JNI(webTarget)(JNIEnv *env,jobject obj,jlong ptr) {
    return result(env, streak_web_target(SESSION));
}
JNIEXPORT jbyteArray JNICALL JNI(confirmWeb)(JNIEnv *env,jobject obj,jlong ptr,jbyteArray message,jlong started) {
    char *s = text(env,message);
    const char *r = s ? streak_confirm_web(SESSION,s,started) : NULL;
    free(s);
    return result(env,r);
}
JNIEXPORT jbyteArray JNICALL JNI(restore)(JNIEnv *env,jobject obj,jlong ptr,jlong id,jlong end) {
    return result(env,streak_restore(SESSION,id,end));
}
