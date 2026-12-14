// Host regression test: cc -std=c11 -Wall -Werror dri3-export.c -o dri3-export && ./dri3-export
#include "../src/main/cpp/lorie/dri3-export.h"
#include <assert.h>

static void formats(void) {
    uint32_t fourcc = 0;
    assert(lorieDri3ExportFormat(32, 32, &fourcc) && fourcc == DRM_FORMAT_ARGB8888);
    assert(lorieDri3ExportFormat(24, 32, &fourcc) && fourcc == DRM_FORMAT_XRGB8888);
    assert(DRM_FORMAT_ARGB8888 == ('A' | 'R' << 8 | '2' << 16 | (uint32_t) '4' << 24));
    assert(DRM_FORMAT_XRGB8888 == ('X' | 'R' << 8 | '2' << 16 | (uint32_t) '4' << 24));
    // Not exported: other depths, and a 24 bit depth packed in 24 bits per pixel
    assert(!lorieDri3ExportFormat(24, 24, &fourcc));
    for (unsigned depth = 0; depth < 256; depth++)
        if (depth != 24 && depth != 32)
            assert(!lorieDri3ExportFormat((uint8_t) depth, 32, &fourcc));
}

static void layout(void) {
    // A row must hold the width, and the stride must keep rows 4 byte aligned
    assert(lorieDri3ExportStrideValid(100, 10, 512));
    assert(lorieDri3ExportStrideValid(100, 10, 400));
    assert(!lorieDri3ExportStrideValid(100, 10, 396));
    assert(!lorieDri3ExportStrideValid(100, 10, 402));
    // Empty images are not exported
    assert(!lorieDri3ExportStrideValid(0, 10, 400));
    assert(!lorieDri3ExportStrideValid(100, 0, 400));
    // Wide images do not wrap in 32 bits
    assert(!lorieDri3ExportStrideValid(0x40000001u, 1, 4));
}

static void nativeHandle(void) {
    struct { struct lorie_native_handle h; int rest[3]; } good = { { LORIE_NATIVE_HANDLE_VERSION, 2, 1 }, { 7, 8, 9 } };
    int fd = -1;
    assert(lorieNativeHandleDmaBufFd(&good.h, &fd) && fd == 7);
    good.h.numFds = 0;
    assert(!lorieNativeHandleDmaBufFd(&good.h, &fd));
    good.h.numFds = 2;
    good.h.version = 16;
    assert(!lorieNativeHandleDmaBufFd(&good.h, &fd));
    good.h.version = LORIE_NATIVE_HANDLE_VERSION;
    good.rest[0] = -1;
    assert(!lorieNativeHandleDmaBufFd(&good.h, &fd));
    assert(!lorieNativeHandleDmaBufFd(NULL, &fd));
}

int main(void) {
    formats();
    layout();
    nativeHandle();
    return 0;
}
