#include <jni.h>
#include <stdio.h>
#include <stdint.h>
#include <stdarg.h>
#include <string.h>

#include <libavformat/avformat.h>
#include <libavcodec/avcodec.h>
#include <libavutil/time.h>
#include <libavutil/pixdesc.h>

static int interrupted(void *opaque) {
    return av_gettime_relative() > *(int64_t *)opaque;
}

static void append(char *buf, size_t cap, const char *fmt, ...) {
    size_t used = strlen(buf);
    if (used >= cap - 1) return;
    va_list args;
    va_start(args, fmt);
    vsnprintf(buf + used, cap - used, fmt, args);
    va_end(args);
}

JNIEXPORT jstring JNICALL
Java_app_mpvnova_player_library_RzMediaProbe_nativeProbe(
    JNIEnv *env, jobject self, jstring input
) {
    const char *url = (*env)->GetStringUTFChars(env, input, NULL);
    if (!url) return NULL;

    char result[16384] = {0};

    int64_t deadline = av_gettime_relative() + 12000000;
    AVFormatContext *ctx = avformat_alloc_context();
    AVDictionary *opts = NULL;

    if (!ctx) {
        (*env)->ReleaseStringUTFChars(env, input, url);
        return NULL;
    }

    ctx->interrupt_callback.callback = interrupted;
    ctx->interrupt_callback.opaque = &deadline;

    av_dict_set(&opts, "probesize", "4194304", 0);
    av_dict_set(&opts, "analyzeduration", "3000000", 0);
    av_dict_set(&opts, "rw_timeout", "5000000", 0);
    av_dict_set(&opts, "protocol_whitelist",
                "file,http,https,tcp,tls", 0);

    int status = avformat_open_input(&ctx, url, NULL, &opts);
    av_dict_free(&opts);

    if (status >= 0) {
        avformat_find_stream_info(ctx, NULL);

        append(result, sizeof(result),
            "FORMAT=%s\nDURATION=%lld\nBITRATE=%lld\n",
            ctx->iformat ? ctx->iformat->name : "",
            (long long)(ctx->duration > 0 ?
                ctx->duration / AV_TIME_BASE : 0),
            (long long)ctx->bit_rate);

        for (unsigned int i = 0; i < ctx->nb_streams; i++) {
            AVStream *s = ctx->streams[i];
            AVCodecParameters *p = s->codecpar;

            const char *codec = avcodec_get_name(p->codec_id);
            AVDictionaryEntry *lang =
                av_dict_get(s->metadata, "language", NULL, 0);

            const char *language = lang ? lang->value : "und";

            if (p->codec_type == AVMEDIA_TYPE_VIDEO &&
                !(s->disposition & AV_DISPOSITION_ATTACHED_PIC)) {

                AVRational fps = av_guess_frame_rate(ctx, s, NULL);
                const AVPixFmtDescriptor *pix =
                    av_pix_fmt_desc_get(p->format);

                int depth = pix ? pix->comp[0].depth :
                    p->bits_per_raw_sample;

                const char *hdr = "UNKNOWN";

                if (p->color_trc == AVCOL_TRC_SMPTE2084)
                    hdr = "PQ";
                else if (p->color_trc == AVCOL_TRC_ARIB_STD_B67)
                    hdr = "HLG";
                else if (p->color_trc == AVCOL_TRC_BT709)
                    hdr = "SDR";

                append(result, sizeof(result),
                    "VIDEO=%s|%d|%d|%.3f|%d|%s\n",
                    codec, p->width, p->height,
                    fps.den ? av_q2d(fps) : 0.0,
                    depth, hdr);

            } else if (p->codec_type == AVMEDIA_TYPE_AUDIO) {

                append(result, sizeof(result),
                    "AUDIO=%s|%s|%d|%d\n",
                    codec, language,
                    p->ch_layout.nb_channels,
                    p->sample_rate);

            } else if (p->codec_type == AVMEDIA_TYPE_SUBTITLE) {

                append(result, sizeof(result),
                    "SUBTITLE=%s|%s\n",
                    codec, language);
            }
        }
    }

    if (ctx) avformat_close_input(&ctx);
    (*env)->ReleaseStringUTFChars(env, input, url);

    if (status < 0 || !result[0]) return NULL;
    return (*env)->NewStringUTF(env, result);
}
