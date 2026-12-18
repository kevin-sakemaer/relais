#include <jni.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

#include <vpx/vp8cx.h>
#include <vpx/vp8dx.h>
#include <vpx/vpx_decoder.h>
#include <vpx/vpx_encoder.h>

typedef struct {
    vpx_codec_ctx_t codec;
    vpx_codec_enc_cfg_t cfg;
    vpx_image_t raw;
    int width;
    int height;
    int fps;
    int initialized;
} RelaisVpxEnc;

typedef struct {
    vpx_codec_ctx_t codec;
    int initialized;
} RelaisVpxDec;

static inline uint8_t clamp_u8(int v) {
    return (uint8_t)(v < 0 ? 0 : (v > 255 ? 255 : v));
}

static void rgb24_to_i420(const uint8_t *src, int w, int h, int is_bgr, vpx_image_t *dst) {
    uint8_t *y_plane = dst->planes[VPX_PLANE_Y];
    uint8_t *u_plane = dst->planes[VPX_PLANE_U];
    uint8_t *v_plane = dst->planes[VPX_PLANE_V];
    int y_stride = dst->stride[VPX_PLANE_Y];
    int u_stride = dst->stride[VPX_PLANE_U];
    int v_stride = dst->stride[VPX_PLANE_V];

    for (int y = 0; y < h; y++) {
        const uint8_t *row = src + y * w * 3;
        uint8_t *y_row = y_plane + y * y_stride;
        for (int x = 0; x < w; x++) {
            uint8_t c0 = row[x * 3 + 0];
            uint8_t c1 = row[x * 3 + 1];
            uint8_t c2 = row[x * 3 + 2];
            int r = is_bgr ? c2 : c0;
            int g = c1;
            int b = is_bgr ? c0 : c2;
            y_row[x] = clamp_u8(((66 * r + 129 * g + 25 * b + 128) >> 8) + 16);
        }
    }
    for (int y = 0; y < h; y += 2) {
        int y1 = (y + 1 < h) ? (y + 1) : y;
        const uint8_t *row0 = src + y * w * 3;
        const uint8_t *row1 = src + y1 * w * 3;
        uint8_t *u_row = u_plane + (y / 2) * u_stride;
        uint8_t *v_row = v_plane + (y / 2) * v_stride;
        for (int x = 0; x < w; x += 2) {
            int x1 = (x + 1 < w) ? (x + 1) : x;
            int idx[4] = { x * 3, x1 * 3, x * 3, x1 * 3 };
            const uint8_t *rows[4] = { row0, row0, row1, row1 };
            int r_sum = 0, g_sum = 0, b_sum = 0;
            for (int k = 0; k < 4; k++) {
                uint8_t c0 = rows[k][idx[k] + 0];
                uint8_t c1 = rows[k][idx[k] + 1];
                uint8_t c2 = rows[k][idx[k] + 2];
                r_sum += is_bgr ? c2 : c0;
                g_sum += c1;
                b_sum += is_bgr ? c0 : c2;
            }
            int r = r_sum >> 2;
            int g = g_sum >> 2;
            int b = b_sum >> 2;
            u_row[x / 2] = clamp_u8(((-38 * r - 74 * g + 112 * b + 128) >> 8) + 128);
            v_row[x / 2] = clamp_u8(((112 * r - 94 * g - 18 * b + 128) >> 8) + 128);
        }
    }
}

static void i420_to_rgba(const vpx_image_t *img, uint8_t *dst) {
    int w = (int)img->d_w;
    int h = (int)img->d_h;
    const uint8_t *y_plane = img->planes[VPX_PLANE_Y];
    const uint8_t *u_plane = img->planes[VPX_PLANE_U];
    const uint8_t *v_plane = img->planes[VPX_PLANE_V];
    int y_stride = img->stride[VPX_PLANE_Y];
    int u_stride = img->stride[VPX_PLANE_U];
    int v_stride = img->stride[VPX_PLANE_V];

    for (int y = 0; y < h; y++) {
        const uint8_t *y_row = y_plane + y * y_stride;
        const uint8_t *u_row = u_plane + (y >> 1) * u_stride;
        const uint8_t *v_row = v_plane + (y >> 1) * v_stride;
        uint8_t *out = dst + y * w * 4;
        for (int x = 0; x < w; x++) {
            int c = (int)y_row[x] - 16;
            int d = (int)u_row[x >> 1] - 128;
            int e = (int)v_row[x >> 1] - 128;
            int c298 = 298 * c;
            out[x * 4 + 0] = clamp_u8((c298 + 409 * e + 128) >> 8);
            out[x * 4 + 1] = clamp_u8((c298 - 100 * d - 208 * e + 128) >> 8);
            out[x * 4 + 2] = clamp_u8((c298 + 516 * d + 128) >> 8);
            out[x * 4 + 3] = 255;
        }
    }
}

JNIEXPORT jlong JNICALL
Java_fr_sakemaer_relais_desktop_video_DesktopVpxJni_nativeCreateEncoder(
    JNIEnv *env, jclass cls, jint width, jint height, jint fps, jint bitrateKbps) {
    (void)env; (void)cls;
    if (width <= 0 || height <= 0 || (width & 1) != 0 || (height & 1) != 0) return 0;

    RelaisVpxEnc *enc = (RelaisVpxEnc *)calloc(1, sizeof(RelaisVpxEnc));
    if (!enc) return 0;

    if (vpx_codec_enc_config_default(vpx_codec_vp8_cx(), &enc->cfg, 0) != VPX_CODEC_OK) {
        free(enc);
        return 0;
    }
    enc->cfg.g_w = (unsigned int)width;
    enc->cfg.g_h = (unsigned int)height;
    enc->cfg.g_timebase.num = 1;
    enc->cfg.g_timebase.den = 90000;
    enc->cfg.rc_target_bitrate = (unsigned int)(bitrateKbps > 20 ? bitrateKbps : 150);
    enc->cfg.rc_end_usage = VPX_CBR;
    enc->cfg.g_error_resilient = VPX_ERROR_RESILIENT_DEFAULT;
    enc->cfg.g_lag_in_frames = 0;
    enc->cfg.kf_mode = VPX_KF_AUTO;
    enc->cfg.kf_max_dist = (unsigned int)((fps > 0 ? fps : 15) * 4);
    enc->cfg.g_threads = 2;

    if (vpx_codec_enc_init(&enc->codec, vpx_codec_vp8_cx(), &enc->cfg, 0) != VPX_CODEC_OK) {
        free(enc);
        return 0;
    }
    vpx_codec_control(&enc->codec, VP8E_SET_CPUUSED, 6);
    vpx_codec_control(&enc->codec, VP8E_SET_STATIC_THRESHOLD, 100);
    if (!vpx_img_alloc(&enc->raw, VPX_IMG_FMT_I420, (unsigned int)width, (unsigned int)height, 16)) {
        vpx_codec_destroy(&enc->codec);
        free(enc);
        return 0;
    }
    enc->width = width;
    enc->height = height;
    enc->fps = fps > 0 ? fps : 15;
    enc->initialized = 1;
    return (jlong)(intptr_t)enc;
}

JNIEXPORT jboolean JNICALL
Java_fr_sakemaer_relais_desktop_video_DesktopVpxJni_nativeUpdateBitrate(
    JNIEnv *env, jclass cls, jlong handle, jint bitrateKbps) {
    (void)env; (void)cls;
    RelaisVpxEnc *enc = (RelaisVpxEnc *)(intptr_t)handle;
    if (!enc || !enc->initialized) return JNI_FALSE;
    enc->cfg.rc_target_bitrate = (unsigned int)(bitrateKbps > 20 ? bitrateKbps : 150);
    return vpx_codec_enc_config_set(&enc->codec, &enc->cfg) == VPX_CODEC_OK ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jbyteArray JNICALL
Java_fr_sakemaer_relais_desktop_video_DesktopVpxJni_nativeEncodeRgb24(
    JNIEnv *env, jclass cls, jlong handle, jbyteArray rgbBytes, jboolean isBgr, jlong pts90k, jboolean forceKey) {
    (void)cls;
    RelaisVpxEnc *enc = (RelaisVpxEnc *)(intptr_t)handle;
    if (!enc || !enc->initialized || !rgbBytes) return NULL;
    jsize expected = enc->width * enc->height * 3;
    if ((*env)->GetArrayLength(env, rgbBytes) < expected) return NULL;

    jbyte *ptr = (*env)->GetByteArrayElements(env, rgbBytes, NULL);
    if (!ptr) return NULL;
    rgb24_to_i420((const uint8_t *)ptr, enc->width, enc->height, isBgr ? 1 : 0, &enc->raw);
    (*env)->ReleaseByteArrayElements(env, rgbBytes, ptr, JNI_ABORT);

    vpx_enc_frame_flags_t flags = forceKey ? VPX_EFLAG_FORCE_KF : 0;
    unsigned long dur = (unsigned long)(90000 / enc->fps);
    if (vpx_codec_encode(&enc->codec, &enc->raw, (vpx_codec_pts_t)pts90k, dur, flags, VPX_DL_REALTIME) != VPX_CODEC_OK) {
        return NULL;
    }

    vpx_codec_iter_t iter = NULL;
    const vpx_codec_cx_pkt_t *pkt = NULL;
    while ((pkt = vpx_codec_get_cx_data(&enc->codec, &iter)) != NULL) {
        if (pkt->kind == VPX_CODEC_CX_FRAME_PKT && pkt->data.frame.sz > 0) {
            jbyteArray out = (*env)->NewByteArray(env, (jsize)pkt->data.frame.sz);
            if (out) {
                (*env)->SetByteArrayRegion(env, out, 0, (jsize)pkt->data.frame.sz, (const jbyte *)pkt->data.frame.buf);
            }
            return out;
        }
    }
    return NULL;
}

JNIEXPORT void JNICALL
Java_fr_sakemaer_relais_desktop_video_DesktopVpxJni_nativeDestroyEncoder(
    JNIEnv *env, jclass cls, jlong handle) {
    (void)env; (void)cls;
    RelaisVpxEnc *enc = (RelaisVpxEnc *)(intptr_t)handle;
    if (!enc) return;
    if (enc->initialized) {
        vpx_img_free(&enc->raw);
        vpx_codec_destroy(&enc->codec);
    }
    free(enc);
}

JNIEXPORT jlong JNICALL
Java_fr_sakemaer_relais_desktop_video_DesktopVpxJni_nativeCreateDecoder(
    JNIEnv *env, jclass cls) {
    (void)env; (void)cls;
    RelaisVpxDec *dec = (RelaisVpxDec *)calloc(1, sizeof(RelaisVpxDec));
    if (!dec) return 0;
    vpx_codec_dec_cfg_t cfg = { .threads = 2, .w = 0, .h = 0 };
    if (vpx_codec_dec_init(&dec->codec, vpx_codec_vp8_dx(), &cfg, 0) != VPX_CODEC_OK) {
        free(dec);
        return 0;
    }
    dec->initialized = 1;
    return (jlong)(intptr_t)dec;
}

JNIEXPORT jbyteArray JNICALL
Java_fr_sakemaer_relais_desktop_video_DesktopVpxJni_nativeDecodeToRgba(
    JNIEnv *env, jclass cls, jlong handle, jbyteArray vp8Bytes, jintArray outDims) {
    (void)cls;
    RelaisVpxDec *dec = (RelaisVpxDec *)(intptr_t)handle;
    if (!dec || !dec->initialized || !vp8Bytes || !outDims) return NULL;
    jsize len = (*env)->GetArrayLength(env, vp8Bytes);
    if (len <= 0 || (*env)->GetArrayLength(env, outDims) < 2) return NULL;

    jbyte *ptr = (*env)->GetByteArrayElements(env, vp8Bytes, NULL);
    if (!ptr) return NULL;
    vpx_codec_err_t err = vpx_codec_decode(&dec->codec, (const uint8_t *)ptr, (unsigned int)len, NULL, 0);
    (*env)->ReleaseByteArrayElements(env, vp8Bytes, ptr, JNI_ABORT);
    if (err != VPX_CODEC_OK) return NULL;

    vpx_codec_iter_t iter = NULL;
    vpx_image_t *img = vpx_codec_get_frame(&dec->codec, &iter);
    if (!img || img->d_w == 0 || img->d_h == 0) return NULL;

    jint dims[2] = { (jint)img->d_w, (jint)img->d_h };
    (*env)->SetIntArrayRegion(env, outDims, 0, 2, dims);

    jsize outLen = (jsize)(img->d_w * img->d_h * 4);
    uint8_t *rgba = (uint8_t *)malloc((size_t)outLen);
    if (!rgba) return NULL;
    i420_to_rgba(img, rgba);

    jbyteArray out = (*env)->NewByteArray(env, outLen);
    if (out) {
        (*env)->SetByteArrayRegion(env, out, 0, outLen, (const jbyte *)rgba);
    }
    free(rgba);
    return out;
}

JNIEXPORT void JNICALL
Java_fr_sakemaer_relais_desktop_video_DesktopVpxJni_nativeDestroyDecoder(
    JNIEnv *env, jclass cls, jlong handle) {
    (void)env; (void)cls;
    RelaisVpxDec *dec = (RelaisVpxDec *)(intptr_t)handle;
    if (!dec) return;
    if (dec->initialized) {
        vpx_codec_destroy(&dec->codec);
    }
    free(dec);
}
