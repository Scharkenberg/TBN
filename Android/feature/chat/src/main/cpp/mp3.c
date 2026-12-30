// JNI bridge to LAME: mono PCM16 in, MP3 frames out, through direct ByteBuffers (no array copies across JNI).
#include <jni.h>
#include <stdint.h>
#include "lame.h"

#define GF(h) ((lame_global_flags *) (intptr_t) (h))

JNIEXPORT jlong JNICALL Java_tbn_feature_chat_Mp3_open(JNIEnv *env, jclass cls, jint rate, jint kbps) {
    lame_global_flags *g = lame_init();
    if (!g) return 0;
    lame_set_num_channels(g, 1);
    lame_set_mode(g, MONO);
    // Same rate in and out: LAME does not resample.
    lame_set_in_samplerate(g, rate);
    lame_set_out_samplerate(g, rate);
    lame_set_VBR(g, vbr_off);
    lame_set_brate(g, kbps);
    // 7 = LAME's fast mode; voice gains nothing audible from the slower psychoacoustic search.
    lame_set_quality(g, 7);
    lame_set_write_id3tag_automatic(g, 0);
    // No Xing frame: it would be written as a silent first frame that is never rewritten.
    lame_set_bWriteVbrTag(g, 0);
    if (lame_init_params(g) < 0) {
        lame_close(g);
        return 0;
    }
    return (jlong) (intptr_t) g;
}

/** Returns the number of MP3 bytes written to out (from position 0), or a negative LAME error. */
JNIEXPORT jint JNICALL Java_tbn_feature_chat_Mp3_encode(JNIEnv *env, jclass cls, jlong h, jobject pcm, jint samples, jobject out) {
    short *in = (*env)->GetDirectBufferAddress(env, pcm);
    unsigned char *mp3 = (*env)->GetDirectBufferAddress(env, out);
    return lame_encode_buffer(GF(h), in, in, samples, mp3, (int) (*env)->GetDirectBufferCapacity(env, out));
}

JNIEXPORT jint JNICALL Java_tbn_feature_chat_Mp3_flush(JNIEnv *env, jclass cls, jlong h, jobject out) {
    unsigned char *mp3 = (*env)->GetDirectBufferAddress(env, out);
    return lame_encode_flush(GF(h), mp3, (int) (*env)->GetDirectBufferCapacity(env, out));
}

JNIEXPORT void JNICALL Java_tbn_feature_chat_Mp3_close(JNIEnv *env, jclass cls, jlong h) {
    lame_close(GF(h));
}
