`arm64-v8a/libburrow.so` is Burrow, the container runtime of XDesk's built-in Linux (GPL-3.0), built from
https://github.com/n2ray/burrow/commit/cf0b3107e72ac978808f7edb57ec71901c630879 with `make` (Ubuntu 24.04 arm64, clang and LLD 18.1.3).
SHA-256 `45557bca770b61671490bccf513b218358f182585e3ca4f3275218863f175061` matches the xdesx Burrow lock for Ubuntu 26.04 compatibility.
It is a program, not a library: the `lib*.so` name puts it in the app's native library directory, the one place
an app may run a program from.
