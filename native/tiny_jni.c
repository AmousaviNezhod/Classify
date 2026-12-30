#include <jni.h>
#include <stdlib.h>
#include <string.h>
#include "tinyasr.h"

typedef struct {
    tinyasr_models *models;
    tinyasr_session *session;
} Engine;

static void dispose(Engine *engine) {
    if (!engine) return;
    tinyasr_session_free(engine->session);
    tinyasr_free(engine->models);
    free(engine);
}

JNIEXPORT jlong JNICALL Java_com_example_lecture_TinyAsr_open(
        JNIEnv *env, jobject self, jstring model, jstring vad) {
    Engine *engine = calloc(1, sizeof(Engine));
    if (!engine) return 0;
    const char *path = (*env)->GetStringUTFChars(env, model, NULL);
    const char *voice = (*env)->GetStringUTFChars(env, vad, NULL);
    char error[512] = {0};
    if (path && voice) engine->models = tinyasr_load_file(path, voice, error, sizeof(error));
    if (path) (*env)->ReleaseStringUTFChars(env, model, path);
    if (voice) (*env)->ReleaseStringUTFChars(env, vad, voice);
    if (engine->models) {
        tinyasr_set_threads(engine->models, 2);
        engine->session = tinyasr_session_new(engine->models, "fa", NULL, 1, 1, error, sizeof(error));
    }
    if (!engine->session) {
        dispose(engine);
        (*env)->ThrowNew(env, (*env)->FindClass(env, "java/io/IOException"), error);
        return 0;
    }
    return (jlong)(intptr_t)engine;
}

JNIEXPORT jbyteArray JNICALL Java_com_example_lecture_TinyAsr_events(
        JNIEnv *env, jobject self, jlong handle, jfloatArray samples, jint count) {
    Engine *engine = (Engine *)(intptr_t)handle;
    if (!engine || count < 0 || count > (*env)->GetArrayLength(env, samples)) return NULL;
    const char *json;
    if (count) {
        jfloat *pcm = (*env)->GetFloatArrayElements(env, samples, NULL);
        if (!pcm) return NULL;
        json = tinyasr_session_push(engine->session, pcm, count);
        (*env)->ReleaseFloatArrayElements(env, samples, pcm, JNI_ABORT);
    } else {
        json = tinyasr_session_finish(engine->session);
    }
    if (!json) return NULL;
    jsize n = (jsize)strlen(json);
    jbyteArray output = (*env)->NewByteArray(env, n);
    if (output) (*env)->SetByteArrayRegion(env, output, 0, n, (const jbyte *)json);
    return output;
}

JNIEXPORT void JNICALL Java_com_example_lecture_TinyAsr_release(
        JNIEnv *env, jobject self, jlong handle) {
    dispose((Engine *)(intptr_t)handle);
}
