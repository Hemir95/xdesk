// SPDX-License-Identifier: GPL-3.0-only
// One native queue per verified socket. Only the UDP consumer calls these methods.
#include "Limelight-internal.h"
#include <jni.h>
#include <opus.h>

#define JNI(name) Java_io_github_rasulnurmamedow_moonlighthost_Moonlight_##name
#include "receiver.h"

JNIEXPORT jlong JNICALL JNI(openQueue)(JNIEnv* env, jclass cls) {
    return (jlong)(intptr_t)xd_new();
}
JNIEXPORT void JNICALL JNI(closeQueue)(JNIEnv* env, jclass cls, jlong ptr) {
    xd_free((Receiver*)(intptr_t)ptr);
}
JNIEXPORT jint JNICALL JNI(push)(JNIEnv* env, jclass cls, jlong ptr, jbyteArray src, jbyteArray dst) {
    Receiver* r = (Receiver*)(intptr_t)ptr;
    uint8_t packet[16 + ML_PACKET];
    if (!r || (*env)->GetArrayLength(env,src) < sizeof(packet)) return 0;
    (*env)->GetByteArrayRegion(env,src,0,sizeof(packet),(jbyte*)packet);
    int n = xd_push(r, packet, sizeof(packet), NULL, (*env)->GetArrayLength(env,dst));
    if (n > 1) (*env)->SetByteArrayRegion(env,dst,0,n,(const jbyte*)xd_frame(r));
    return n;
}
JNIEXPORT jint JNICALL JNI(repaired)(JNIEnv* env, jclass cls, jlong ptr) {
    return xd_repaired((Receiver*)(intptr_t)ptr);
}

JNIEXPORT jlong JNICALL JNI(openAudio)(JNIEnv* env, jclass cls) {
    int err;
    OpusDecoder* d = opus_decoder_create(48000, 2, &err);
    return (jlong)(intptr_t)d;
}
JNIEXPORT void JNICALL JNI(closeAudio)(JNIEnv* env, jclass cls, jlong ptr) {
    if (ptr) opus_decoder_destroy((OpusDecoder*)(intptr_t)ptr);
}
JNIEXPORT jboolean JNICALL JNI(decode)(JNIEnv* env, jclass cls, jlong ptr, jbyteArray data, jint len, jbyteArray pcm) {
    unsigned char packet[1275];
    opus_int16 samples[480];
    if (!ptr || len < 1 || len > 1275 || (*env)->GetArrayLength(env,data) < len ||
        (*env)->GetArrayLength(env,pcm) < sizeof(samples)) return JNI_FALSE;
    (*env)->GetByteArrayRegion(env,data,0,len,(jbyte*)packet);
    if (opus_decode((OpusDecoder*)(intptr_t)ptr,packet,len,samples,240,0) != 240) return JNI_FALSE;
    (*env)->SetByteArrayRegion(env,pcm,0,sizeof(samples),(jbyte*)samples);
    return JNI_TRUE;
}
