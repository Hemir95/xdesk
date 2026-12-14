# Core 41 graphics and video

XDesk uses the xdesx 1.0.0 Mesa xdesk26 source series from commit 7c535784. The 33 patches in build-mesa.sh apply to lfdevs b84f02a451. The guest installer xdesk-gpu pins the archive digest, checks dynamic dependencies and repairs damaged aliases. GL and both VA-API driver names resolve to the same Gallium library. Turnip provides Vulkan and Zink provides GL on Adreno.

DriBindings and prepare-dri.sh present the KGSL render node to Linux clients. The guest libdrm wrapper forwards to Ubuntu's libdrm and avoids duplicate devices. The Android helper is built from n2ray/termux-va faf10039, listens under /tmp/termux-va in the guest and submits compressed frames to MediaCodec. Linux clients use the system VA driver. The session keeps the legacy Chrome setup for older cores.

Use check-mesa-filelist.sh and mesa-needs-packages.sh on the exact archive, then compare the latter's output to DEBIAN/control with check-mesa-depends.sh. The isolated va-client-check.sh uses a non-responding test daemon to verify access-unit submission, a bounded wait and streaming without per-frame waits. The software buffer backend in a VM cannot validate physical KGSL, Android decoding or display timing. Run linux/check/shm-check.sh inside the phone desktop for MIT-SHM.
