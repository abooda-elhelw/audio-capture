
#include <jni.h>
#include <stdlib.h>
#include <string.h>
#include "lame.h"

static lame_global_flags *g_gfp = NULL;

JNIEXPORT jboolean JNICALL
Java_com_abooda_audiocapture_Mp3Encoder_open(JNIEnv *env, jclass clazz,
                                             jint sampleRate, jint channels, jint bitrate) {
    if (g_gfp) { lame_close(g_gfp); g_gfp = NULL; }
    g_gfp = lame_init();
    if (!g_gfp) return JNI_FALSE;
    lame_set_in_samplerate(g_gfp, sampleRate);
    lame_set_num_channels(g_gfp, channels);
    lame_set_mode(g_gfp, channels == 1 ? MONO : JOINT_STEREO);
    lame_set_brate(g_gfp, bitrate);
    lame_set_quality(g_gfp, 2);
    lame_set_VBR(g_gfp, vbr_off);
    if (lame_init_params(g_gfp) < 0) { lame_close(g_gfp); g_gfp = NULL; return JNI_FALSE; }
    return JNI_TRUE;
}

JNIEXPORT jint JNICALL
Java_com_abooda_audiocapture_Mp3Encoder_encode(JNIEnv *env, jclass clazz,
                                               jshortArray pcm, jint samplesPerChannel,
                                               jbyteArray out) {
    if (!g_gfp || !pcm || !out) return -1;
    jshort *in = (*env)->GetShortArrayElements(env, pcm, NULL);
    if (!in) return -1;
    jsize outLen = (*env)->GetArrayLength(env, out);
    jbyte *outBuf = (*env)->GetByteArrayElements(env, out, NULL);
    if (!outBuf) { (*env)->ReleaseShortArrayElements(env, pcm, in, JNI_ABORT); return -1; }
    int written = lame_encode_buffer_interleaved(g_gfp, in, samplesPerChannel,
                                                 (unsigned char *) outBuf, outLen);
    (*env)->ReleaseShortArrayElements(env, pcm, in, JNI_ABORT);
    if (written < 0) { (*env)->ReleaseByteArrayElements(env, out, outBuf, JNI_ABORT); return -1; }
    (*env)->ReleaseByteArrayElements(env, out, outBuf, 0);
    return written;
}

JNIEXPORT jint JNICALL
Java_com_abooda_audiocapture_Mp3Encoder_flush(JNIEnv *env, jclass clazz, jbyteArray out) {
    if (!g_gfp || !out) return -1;
    jsize outLen = (*env)->GetArrayLength(env, out);
    jbyte *outBuf = (*env)->GetByteArrayElements(env, out, NULL);
    if (!outBuf) return -1;
    int written = lame_encode_flush(g_gfp, (unsigned char *) outBuf, outLen);
    (*env)->ReleaseByteArrayElements(env, out, outBuf, 0);
    return written < 0 ? -1 : written;
}

JNIEXPORT void JNICALL
Java_com_abooda_audiocapture_Mp3Encoder_close(JNIEnv *env, jclass clazz) {
    if (g_gfp) { lame_close(g_gfp); g_gfp = NULL; }
}
