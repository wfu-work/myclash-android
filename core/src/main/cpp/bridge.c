#include <jni.h>
#include <pthread.h>
#include <stdlib.h>
#include <string.h>
#include <android/log.h>
#include "libmyclash.h"

#define LOG_TAG "MyClashJNI"

static JavaVM *g_jvm = NULL;
static jclass g_bridge_cls = NULL;
static jmethodID g_protect_mid = NULL;
static jmethodID g_query_uid_mid = NULL;
static pthread_key_t g_tls_detach_key;
static int g_tls_key_created = 0;

static void on_go_thread_exit(void *value) {
    if (value != NULL && g_jvm != NULL) {
        (*g_jvm)->DetachCurrentThread(g_jvm);
    }
}

static JNIEnv *get_env_for_go_thread(void) {
    if (g_jvm == NULL) {
        return NULL;
    }
    JNIEnv *env = NULL;
    jint status = (*g_jvm)->GetEnv(g_jvm, (void **)&env, JNI_VERSION_1_6);
    if (status == JNI_OK) {
        return env;
    }
    if (status == JNI_EDETACHED) {
        if ((*g_jvm)->AttachCurrentThreadAsDaemon(g_jvm, &env, NULL) == JNI_OK) {
            if (g_tls_key_created) {
                pthread_setspecific(g_tls_detach_key, (void *)1);
            }
            return env;
        }
    }
    return NULL;
}

static int c_protect_socket(int fd) {
    JNIEnv *env = get_env_for_go_thread();
    if (env == NULL || g_bridge_cls == NULL || g_protect_mid == NULL) {
        return 0;
    }
    jboolean ok = (*env)->CallStaticBooleanMethod(env, g_bridge_cls, g_protect_mid, (jint)fd);
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionClear(env);
        return 0;
    }
    return ok == JNI_TRUE ? 1 : 0;
}

static int c_query_socket_uid(int protocol, const char *source, const char *target) {
    JNIEnv *env = get_env_for_go_thread();
    if (env == NULL || g_bridge_cls == NULL || g_query_uid_mid == NULL) {
        return -1;
    }
    /* source and target are numeric IP:port ASCII strings */
    jstring jSrc = (*env)->NewStringUTF(env, source != NULL ? source : "");
    jstring jDst = (*env)->NewStringUTF(env, target != NULL ? target : "");
    jint uid = (*env)->CallStaticIntMethod(env, g_bridge_cls, g_query_uid_mid, (jint)protocol, jSrc, jDst);
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionClear(env);
        uid = -1;
    }
    if (jSrc != NULL) {
        (*env)->DeleteLocalRef(env, jSrc);
    }
    if (jDst != NULL) {
        (*env)->DeleteLocalRef(env, jDst);
    }
    return (int)uid;
}

/* Converts a jbyteArray (raw RFC 3629 UTF-8) into a NUL-terminated C string. */
static char *copy_utf8_bytes_to_cstring(JNIEnv *env, jbyteArray arr) {
    if (arr == NULL) {
        char *empty = (char *)malloc(1);
        if (empty != NULL) empty[0] = '\0';
        return empty;
    }
    jsize len = (*env)->GetArrayLength(env, arr);
    char *buf = (char *)malloc((size_t)len + 1);
    if (buf == NULL) {
        return NULL;
    }
    if (len > 0) {
        (*env)->GetByteArrayRegion(env, arr, 0, len, (jbyte *)buf);
    }
    buf[len] = '\0';
    return buf;
}

/* Copies a NUL-terminated Go UTF-8 string into a jbyteArray without Modified-UTF-8 conversion. */
static jbyteArray consume_go_utf8_bytes(JNIEnv *env, char *go_str) {
    if (go_str == NULL) {
        return (*env)->NewByteArray(env, 0);
    }
    size_t len = strlen(go_str);
    jbyteArray out = (*env)->NewByteArray(env, (jsize)len);
    if (out != NULL && len > 0) {
        (*env)->SetByteArrayRegion(env, out, 0, (jsize)len, (const jbyte *)go_str);
    }
    mcFreeString(go_str);
    return out;
}

JNIEXPORT jbyteArray JNICALL
Java_com_myclash_android_core_NativeBridge_nativeInit(JNIEnv *env, jclass clazz, jbyteArray work_dir, jbyteArray hex_key) {
    (void)clazz;
    char *c_dir = copy_utf8_bytes_to_cstring(env, work_dir);
    char *c_key = copy_utf8_bytes_to_cstring(env, hex_key);
    char *err = mcInit(c_dir, c_key);
    free(c_dir);
    free(c_key);
    return consume_go_utf8_bytes(env, err);
}

JNIEXPORT jbyteArray JNICALL
Java_com_myclash_android_core_NativeBridge_nativeStart(JNIEnv *env, jclass clazz, jbyteArray options_json) {
    (void)clazz;
    char *c_opts = copy_utf8_bytes_to_cstring(env, options_json);
    char *err = mcStart(c_opts);
    free(c_opts);
    return consume_go_utf8_bytes(env, err);
}

JNIEXPORT jbyteArray JNICALL
Java_com_myclash_android_core_NativeBridge_nativeStop(JNIEnv *env, jclass clazz) {
    (void)clazz;
    char *err = mcStop();
    return consume_go_utf8_bytes(env, err);
}

JNIEXPORT jbyteArray JNICALL
Java_com_myclash_android_core_NativeBridge_nativeDispatchJson(JNIEnv *env, jclass clazz, jbyteArray action_json) {
    (void)clazz;
    char *c_act = copy_utf8_bytes_to_cstring(env, action_json);
    char *err = mcDispatchJson(c_act);
    free(c_act);
    return consume_go_utf8_bytes(env, err);
}

JNIEXPORT jbyteArray JNICALL
Java_com_myclash_android_core_NativeBridge_nativeGetSnapshotJson(JNIEnv *env, jclass clazz) {
    (void)clazz;
    char *snap = mcGetSnapshotJson();
    return consume_go_utf8_bytes(env, snap);
}

JNIEXPORT jlong JNICALL
Java_com_myclash_android_core_NativeBridge_nativeQueryTrafficPacked(JNIEnv *env, jclass clazz) {
    (void)env;
    (void)clazz;
    return (jlong)mcQueryTrafficPacked();
}

JNIEXPORT jlongArray JNICALL
Java_com_myclash_android_core_NativeBridge_nativeRuntimeStats(JNIEnv *env, jclass clazz) {
    (void)clazz;
    long long flags, up, down;
    mcRuntimeStats(&flags, &up, &down);
    jlong values[] = {flags, up, down};
    jlongArray result = (*env)->NewLongArray(env, 3);
    if (result) (*env)->SetLongArrayRegion(env, result, 0, 3, values);
    return result;
}

JNIEXPORT void JNICALL
Java_com_myclash_android_core_NativeBridge_nativeSuspend(JNIEnv *env, jclass clazz, jboolean suspended) {
    (void)env;
    (void)clazz;
    mcSuspend(suspended == JNI_TRUE ? 1 : 0);
}

JNIEXPORT void JNICALL
Java_com_myclash_android_core_NativeBridge_nativeNotifyDnsChanged(JNIEnv *env, jclass clazz, jbyteArray dns_csv) {
    (void)clazz;
    char *c_csv = copy_utf8_bytes_to_cstring(env, dns_csv);
    mcNotifyDnsChanged(c_csv);
    free(c_csv);
}

JNIEXPORT void JNICALL
Java_com_myclash_android_core_NativeBridge_nativeForceGc(JNIEnv *env, jclass clazz) {
    (void)env;
    (void)clazz;
    mcForceGc();
}

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *reserved) {
    (void)reserved;
    g_jvm = vm;
    if (pthread_key_create(&g_tls_detach_key, on_go_thread_exit) == 0) {
        g_tls_key_created = 1;
    }

    JNIEnv *env = NULL;
    if ((*vm)->GetEnv(vm, (void **)&env, JNI_VERSION_1_6) != JNI_OK) {
        return JNI_ERR;
    }
    jclass local_cls = (*env)->FindClass(env, "com/myclash/android/core/NativeBridge");
    if (local_cls == NULL) {
        __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, "Failed to find NativeBridge class");
        return JNI_ERR;
    }
    g_bridge_cls = (jclass)(*env)->NewGlobalRef(env, local_cls);
    (*env)->DeleteLocalRef(env, local_cls);

    g_protect_mid = (*env)->GetStaticMethodID(env, g_bridge_cls, "onProtectSocket", "(I)Z");
    g_query_uid_mid = (*env)->GetStaticMethodID(
        env,
        g_bridge_cls,
        "onQuerySocketUid",
        "(ILjava/lang/String;Ljava/lang/String;)I"
    );
    if (g_protect_mid == NULL || g_query_uid_mid == NULL) {
        __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, "Failed to resolve NativeBridge callbacks");
        return JNI_ERR;
    }

    mcRegisterCallbacks(c_protect_socket, c_query_socket_uid);
    return JNI_VERSION_1_6;
}

JNIEXPORT jbyteArray JNICALL
Java_com_myclash_android_core_NativeBridge_nativeGetPulseJson(JNIEnv *env, jclass clazz,
                                                             jboolean connections, jboolean logs) {
    (void)clazz;
    return consume_go_utf8_bytes(env, mcGetPulseJson(connections, logs));
}
