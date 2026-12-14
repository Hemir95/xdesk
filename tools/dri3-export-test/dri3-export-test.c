// Checks DRI3 export (BuffersFromPixmap) against a running XDesk X server: redirects a window with Composite,
// draws a known pattern into it, names its pixmap, asks for the pixmap's dma-buf, maps it and compares the pixels.
//
// Build: cc -std=gnu11 -Wall -Werror -o dri3-export-test dri3-export-test.c $(pkg-config --cflags --libs xcb xcb-composite xcb-dri3)
// Run:   DISPLAY=:0 ./dri3-export-test            (export on: the pixels must match)
//        DISPLAY=:0 ./dri3-export-test --refused  (export off, e.g. TERMUX_X11_DRI3_EXPORT=0 or no glamor: must be refused cleanly)
// Exit status 0 when the expectation held.
#define _GNU_SOURCE
#include <errno.h>
#include <linux/dma-buf.h>
#include <stdbool.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/mman.h>
#include <unistd.h>
#include <xcb/composite.h>
#include <xcb/dri3.h>
#include <xcb/xcb.h>

#define WIDTH 200
#define HEIGHT 120

#define die(...) do { fprintf(stderr, "FAIL: " __VA_ARGS__); fputc('\n', stderr); exit(1); } while (0)

static const struct { int16_t x, y; uint16_t w, h; uint32_t rgb; } PATTERN[] = {
    {   0,   0, WIDTH / 2, HEIGHT / 2, 0xff0000 },   // red top left
    { WIDTH / 2,   0, WIDTH / 2, HEIGHT / 2, 0x00ff00 },   // green top right
    {   0, HEIGHT / 2, WIDTH / 2, HEIGHT / 2, 0x0000ff },   // blue bottom left
    { WIDTH / 2, HEIGHT / 2, WIDTH / 2, HEIGHT / 2, 0xffffff },   // white bottom right
    {  10,  10, 30, 5, 0x123456 },   // an odd colour near the corner, to tell a swapped red and blue
};

static uint32_t expectedRgb(int x, int y) {
    uint32_t rgb = 0;
    for (unsigned i = 0; i < sizeof(PATTERN) / sizeof(*PATTERN); i++)
        if (x >= PATTERN[i].x && x < PATTERN[i].x + PATTERN[i].w && y >= PATTERN[i].y && y < PATTERN[i].y + PATTERN[i].h)
            rgb = PATTERN[i].rgb;
    return rgb;
}

int main(int argc, char **argv) {
    const bool expectRefused = argc > 1 && !strcmp(argv[1], "--refused");
    xcb_connection_t *c = xcb_connect(NULL, NULL);
    if (xcb_connection_has_error(c))
        die("can not connect to the X server");
    xcb_screen_t *screen = xcb_setup_roots_iterator(xcb_get_setup(c)).data;

    xcb_window_t win = xcb_generate_id(c);
    // Override-redirect: mapped at once, without waiting for a window manager to place it
    uint32_t values[] = { screen->white_pixel, 1, XCB_EVENT_MASK_EXPOSURE };
    xcb_create_window(c, XCB_COPY_FROM_PARENT, win, screen->root, 20, 20, WIDTH, HEIGHT, 0, XCB_WINDOW_CLASS_INPUT_OUTPUT,
                      screen->root_visual, XCB_CW_BACK_PIXEL | XCB_CW_OVERRIDE_REDIRECT | XCB_CW_EVENT_MASK, values);
    free(xcb_composite_query_version_reply(c, xcb_composite_query_version(c, 0, 4), NULL));
    xcb_generic_error_t *redirectError =
        xcb_request_check(c, xcb_composite_redirect_window_checked(c, win, XCB_COMPOSITE_REDIRECT_MANUAL));
    // BadAccess: a compositing window manager already redirects every window, so ours is redirected too and its
    // pixmap can still be named
    if (redirectError && redirectError->error_code != XCB_ACCESS) {
        fprintf(stderr, "FAIL: RedirectWindow failed (error %d)\n", redirectError->error_code);
        return 1;
    }
    free(redirectError);
    xcb_map_window(c, win);
    xcb_flush(c);
    // Viewable once the server sends its first Expose; NameWindowPixmap needs a viewable window
    for (xcb_generic_event_t *ev; (ev = xcb_wait_for_event(c));) {
        int expose = (ev->response_type & 0x7f) == XCB_EXPOSE;
        free(ev);
        if (expose)
            break;
    }

    xcb_gcontext_t gc = xcb_generate_id(c);
    xcb_create_gc(c, gc, win, 0, NULL);
    for (unsigned i = 0; i < sizeof(PATTERN) / sizeof(*PATTERN); i++) {
        uint32_t fg = PATTERN[i].rgb;
        xcb_change_gc(c, gc, XCB_GC_FOREGROUND, &fg);
        xcb_rectangle_t r = { PATTERN[i].x, PATTERN[i].y, PATTERN[i].w, PATTERN[i].h };
        xcb_poly_fill_rectangle(c, win, gc, 1, &r);
    }
    xcb_pixmap_t pixmap = xcb_generate_id(c);
    xcb_generic_error_t *nameError = xcb_request_check(c, xcb_composite_name_window_pixmap_checked(c, win, pixmap));
    if (nameError) {
        fprintf(stderr, "FAIL: NameWindowPixmap failed (error %d)\n", nameError->error_code);
        return 1;
    }

    // The reply to the round trip leaves the server after its drawing was waited for (the coherence rule):
    // the buffer must be right by the time it arrives.
    free(xcb_get_input_focus_reply(c, xcb_get_input_focus(c), NULL));

    xcb_generic_error_t *error = NULL;
    xcb_dri3_buffers_from_pixmap_reply_t *reply =
        xcb_dri3_buffers_from_pixmap_reply(c, xcb_dri3_buffers_from_pixmap(c, pixmap), &error);
    if (!reply) {
        if (expectRefused && error && error->error_code == XCB_PIXMAP) {
            printf("OK: export refused with BadPixmap, as expected\n");
            return 0;
        }
        die("BuffersFromPixmap failed (error %d)", error ? error->error_code : -1);
    }
    if (expectRefused)
        die("export was expected to be refused but returned a buffer");

    int *fds = xcb_dri3_buffers_from_pixmap_reply_fds(c, reply);
    uint32_t *strides = xcb_dri3_buffers_from_pixmap_strides(reply);
    uint32_t *offsets = xcb_dri3_buffers_from_pixmap_offsets(reply);
    printf("exported: %ux%u depth %u bpp %u, %u plane(s), modifier 0x%llx, stride %u, offset %u\n", reply->width, reply->height,
           reply->depth, reply->bpp, reply->nfd, (unsigned long long) reply->modifier, strides[0], offsets[0]);
    if (reply->nfd != 1)
        die("%u planes, expected 1", reply->nfd);
    if (reply->modifier != 0)
        die("modifier 0x%llx, expected LINEAR (0)", (unsigned long long) reply->modifier);
    if (reply->width != WIDTH || reply->height != HEIGHT || reply->bpp != 32)
        die("unexpected size %ux%u bpp %u", reply->width, reply->height, reply->bpp);
    if (offsets[0] != 0 || strides[0] < WIDTH * 4)
        die("unexpected layout, stride %u offset %u", strides[0], offsets[0]);

    size_t length = (size_t) strides[0] * (HEIGHT - 1) + WIDTH * 4;
    uint8_t *map = mmap(NULL, length, PROT_READ, MAP_SHARED, fds[0], 0);
    if (map == MAP_FAILED)
        die("mmap of the dma-buf: %s", strerror(errno));
    struct dma_buf_sync sync = { DMA_BUF_SYNC_START | DMA_BUF_SYNC_READ };
    if (ioctl(fds[0], DMA_BUF_IOCTL_SYNC, &sync))
        die("DMA_BUF_IOCTL_SYNC start: %s", strerror(errno));

    unsigned bad = 0;
    for (int y = 0; y < HEIGHT; y++)
        for (int x = 0; x < WIDTH; x++) {
            uint32_t pixel = *(uint32_t *) (map + (size_t) y * strides[0] + (size_t) x * 4) & 0xffffff;   // ARGB8888, alpha ignored
            if (pixel != expectedRgb(x, y) && bad++ < 5)
                fprintf(stderr, "pixel %d,%d is %06x, expected %06x\n", x, y, pixel, expectedRgb(x, y));
        }
    sync.flags = DMA_BUF_SYNC_END | DMA_BUF_SYNC_READ;
    ioctl(fds[0], DMA_BUF_IOCTL_SYNC, &sync);
    if (bad)
        die("%u of %d pixels differ", bad, WIDTH * HEIGHT);
    printf("OK: all %d pixels match\n", WIDTH * HEIGHT);
    return 0;
}
