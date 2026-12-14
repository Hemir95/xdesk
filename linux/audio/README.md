# XDesk built-in Ubuntu audio

Core 41 installs the guest bridge in /usr/lib/xdesk. The session runs start-audio inside its own D-Bus session. PipeWire, WirePlumber and pipewire-pulse serve native and Pulse clients. The desktop and apps-only mode share the graph. The in-app AudioSink connects to runtime-xdesk/xdesk-audio.sock in the guest tmp directory. AudioTrack grants 256-frame periods at 48 kHz, stereo S16LE, using the XA1 protocol. Android controls output routing and privacy mute.

The session passes --playback to xdesk-audiod. This mode exposes no microphone or recording socket. Images without the bridge retain the earlier PulseAudio path. The standard APK does not contain the Debian package. An offline test needs core 41 and the matching Mesa archive in the guest.

Run `bash linux/audio/test-playback.sh EXTRACTED_DEB_ROOT` on an ARM64 Ubuntu host with the guest dependencies installed. The test creates a private bus and runtime, plays a one-second stereo tone and checks the samples received by a simulated phone. It reports late wakeups separately from the time between a credit and its PCM response. Any arrival more than 2 ms late fails the timing check even when the data is correct. The Android buffer tests run with `sh lorie-app/src/test/audio/run.sh`.
