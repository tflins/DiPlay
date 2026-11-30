#include <android/bitmap.h>
#include <errno.h>
#include <fcntl.h>
#include <jni.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <unistd.h>

// Field layouts follow the public Qualcomm HAB userspace ABI.
struct channel_request { int32_t channel; uint32_t endpoint, timeout_ms, flags; };
struct channel_close { int32_t channel; uint32_t flags; };
struct memory_export { uint64_t address; int32_t channel; uint32_t bytes, id, flags; };
struct memory_release { int32_t channel; uint32_t id, flags; };
struct message { uint64_t address; int32_t channel; uint32_t bytes, flags, padding; };

enum { WIDTH = 1920, HEIGHT = 720, STRIDE = WIDTH * 4, SLOTS = 3,
       FRAME_BYTES = (STRIDE * HEIGHT + 4095) / 4096 * 4096, TOTAL = FRAME_BYTES * SLOTS };

#define VC_OPEN _IOWR(0x0a, 4, struct channel_request)
#define EXPORT _IOWR(0x0a, 6, struct memory_export)
#define SEND _IOW(0x0a, 2, struct message)
#define UNEXPORT _IOW(0x0a, 8, struct memory_release)
#define VC_CLOSE _IOW(0x0a, 5, struct channel_close)

_Static_assert(VC_OPEN == 0xc0100a04u && EXPORT == 0xc0180a06u && SEND == 0x40180a02u,
               "HAB ABI mismatch");

struct sender {
    int fd;
    int32_t channel;
    uint32_t export_id, counter;
    int connected, exported;
    uint8_t *pixels;
};

static void fail(JNIEnv *env, const char *stage, int error) {
    char detail[100];
    snprintf(detail, sizeof(detail), "%s errno=%d (%s)", stage, error, strerror(error));
    jclass type = (*env)->FindClass(env, "java/io/IOException");
    if (type) (*env)->ThrowNew(env, type, detail);
}

static int send_payload(struct sender *s, const uint32_t *words, uint32_t bytes) {
    struct message request = {.address = (uintptr_t) words, .channel = s->channel,
                              .bytes = bytes, .flags = 1};
    return ioctl(s->fd, SEND, &request);
}

static void release(JNIEnv *env, struct sender *s) {
    int error = 0;
    const char *stage = "close";
    if (s->exported) {
        struct memory_release req = {.channel = s->channel, .id = s->export_id};
        if (ioctl(s->fd, UNEXPORT, &req) < 0) { error = errno; stage = "UNEXPORT"; }
    }
    if (s->connected) {
        struct channel_close req = {.channel = s->channel};
        if (ioctl(s->fd, VC_CLOSE, &req) < 0 && !error) { error = errno; stage = "VC_CLOSE"; }
    }
    if (s->fd >= 0 && close(s->fd) < 0 && !error) error = errno;
    free(s->pixels);
    free(s);
    if (error && !(*env)->ExceptionCheck(env)) fail(env, stage, error);
}

JNIEXPORT jlong JNICALL Java_com_shilapi_xcertplay_HabHudSender_open(
        JNIEnv *env, jobject self, jint endpoint) {
    (void) self;
    struct sender *s = calloc(1, sizeof(*s));
    if (!s) { fail(env, "allocate", ENOMEM); return 0; }
    s->fd = open("/dev/hab", O_RDWR | O_CLOEXEC);
    if (s->fd < 0) { fail(env, "open", errno); goto bad; }
    struct channel_request channel = {.endpoint = (uint32_t)endpoint, .timeout_ms = 1000};
    if (ioctl(s->fd, VC_OPEN, &channel) < 0) { fail(env, "VC_OPEN", errno); goto bad; }
    s->channel = channel.channel;
    s->connected = 1;

    void *memory = NULL;
    int error = posix_memalign(&memory, 4096, TOTAL);
    if (error) { fail(env, "allocate slots", error); goto bad; }
    s->pixels = memory;
    memset(memory, 0, TOTAL);
    struct memory_export buffer = {.address = (uintptr_t)memory, .channel = s->channel, .bytes = TOTAL};
    if (ioctl(s->fd, EXPORT, &buffer) < 0) { fail(env, "EXPORT", errno); goto bad; }
    s->exported = 1;
    s->export_id = buffer.id;
    uint32_t header[] = {0x31484258u, buffer.id, WIDTH, HEIGHT, STRIDE, SLOTS, FRAME_BYTES};
    if (send_payload(s, header, sizeof(header)) < 0) { fail(env, "send header", errno); goto bad; }
    return (jlong)(uintptr_t)s;
bad:
    release(env, s);
    return 0;
}

JNIEXPORT void JNICALL Java_com_shilapi_xcertplay_HabHudSender_submit(
        JNIEnv *env, jobject self, jlong handle, jobject bitmap) {
    (void) self;
    struct sender *s = (struct sender *)(uintptr_t)handle;
    uint32_t slot = s->counter % SLOTS;
    uint8_t *dst = s->pixels + FRAME_BYTES * slot;
    if (!bitmap) {
        memset(dst, 0, FRAME_BYTES);
    } else {
        AndroidBitmapInfo info;
        if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS ||
                info.format != ANDROID_BITMAP_FORMAT_RGBA_8888 || info.width != WIDTH ||
                info.height != HEIGHT || info.stride < STRIDE) {
            fail(env, "bitmap format", EINVAL); return;
        }
        void *src = NULL;
        if (AndroidBitmap_lockPixels(env, bitmap, &src) != ANDROID_BITMAP_RESULT_SUCCESS) {
            fail(env, "lock bitmap", EIO); return;
        }
        for (size_t y = 0; y < HEIGHT; ++y)
            memcpy(dst + y * STRIDE, (uint8_t *)src + y * info.stride, STRIDE);
        if (AndroidBitmap_unlockPixels(env, bitmap) != ANDROID_BITMAP_RESULT_SUCCESS) {
            fail(env, "unlock bitmap", EIO); return;
        }
    }
    uint32_t frame[] = {slot, s->counter};
    if (send_payload(s, frame, sizeof(frame)) < 0) { fail(env, "submit", errno); return; }
    ++s->counter;
}

JNIEXPORT void JNICALL Java_com_shilapi_xcertplay_HabHudSender_close(
        JNIEnv *env, jobject self, jlong handle) {
    (void) self;
    release(env, (struct sender *)(uintptr_t)handle);
}
