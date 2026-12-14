`arm64-v8a/libburrow.so` is Burrow, the container runtime of XDesk's built-in Linux (GPL-3.0), built from
https://github.com/n2ray/burrow/commit/4a896394391047fe7b94a20a90c15a8268a20555 with `make` (Ubuntu 24.04 arm64, clang and LLD 18.1.3).
SHA-256 `1f259fce2d2baaa992afc311e616c2115172117781d5614644afa17c7fd32bfd` matches the xdesx 1.0.0 runtime.
It is a program, not a library: the `lib*.so` name puts it in the app's native library directory, the one place
an app may run a program from.
