# dri3-export-test

Needs a running XDesk X server on a device (it connects to its `DISPLAY`); it can not run on a desktop X server.

Checks DRI3 export (`BuffersFromPixmap`) of an XDesk X server running with glamor: the client creates an override-redirect
window and redirects it with Composite (if a compositing window manager already redirected it, that is fine), draws a known pattern, names the window pixmap, asks for its dma-buf, maps it and compares every pixel.

Build (Debian/Ubuntu packages: `libxcb1-dev libxcb-dri3-dev libxcb-composite0-dev`, plus `pkg-config` and a C compiler;
the Termux equivalents are `libxcb`, `xcb-proto`):

    cc -std=gnu11 -Wall -Werror -o dri3-export-test dri3-export-test.c $(pkg-config --cflags --libs xcb xcb-composite xcb-dri3)

Run against the server (export is on by default):

    DISPLAY=:0 ./dri3-export-test

It prints the exported size, modifier (expected LINEAR, 0) and stride, then `OK: all N pixels match`. The pattern
uses pure red, green, blue, white and an odd colour (0x123456) at known places, and the expected pixel is the
X colour as a 32 bit ARGB8888 word (blue in the lowest byte): a swapped red and blue (RGBA instead of BGRA byte
order) fails on the first pixel. The exit status is 0 when everything matched.

With the server started with `TERMUX_X11_DRI3_EXPORT=0` (a line in `~/.config/xdesk/x11-env`, like `TERMUX_X11_GLAMOR=0`) (or without glamor), the request must be refused cleanly:

    DISPLAY=:0 ./dri3-export-test --refused

which succeeds when `BuffersFromPixmap` answers BadPixmap and the server keeps running.
