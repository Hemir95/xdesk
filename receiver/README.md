# XDesk Receiver

Turns a device without video output (an old phone, a projector, a TV box) into a wireless display for XDesk. XDesk on
the phone streams one of its displays to it over the local network using H.264 or HEVC with Opus or PCM audio. The receiver shows
the picture and plays the sound. On a tablet or phone it can also control the phone: touch the picture, or use a
mouse and keyboard connected to it. The protocol is in [PROTOCOL.md](PROTOCOL.md).

## Install

Download `xdesk-receiver.apk` from the [releases](https://github.com/n2ray/xdesk/releases) and install it on the
receiving device, for example with `adb install -r xdesk-receiver.apk`. It runs on Android 5.0 (API 21) and later and
shows up in both phone and TV (leanback) launchers.

## Use

1. Open XDesk Receiver. It shows its name and its address, and waits (the port is always 47140).
2. Open XDesk on the phone, on the same network, and choose this display. It is found over mDNS
   (`_xdesk-display._tcp`); across subnets, type the address shown on the receiver.
3. The first time, the receiver shows a 4-digit code: type it on the phone. After 3 wrong codes the attempt is refused
   and the next one gets a new code. Paired phones connect without a code from then on.

Options (long-press the idle screen, or press Menu / hold OK on a remote): rename the receiver, forget paired phones,
enable input or switch Moonlight streaming on or off for the next connection. On compatible devices
Moonlight is enabled by default. It uses XDesk pairing and cannot connect to a standalone GameStream host.
Back exits; leaving the app stops the receiver and tells the phone.

## Controlling the phone

On by default where there is a touch screen; turn it on in the options for a TV box with an air mouse. While it is on:

- It follows the app's input mode on the phone. In **Mouse & keyboard** mode, and on the Linux desktop, the screen
  is a touchpad for the phone's cursor, as the phone's own: move with one finger, tap to click, tap with two fingers
  to right-click, move two fingers to scroll, tap and then press to drag. In **Touch** mode every finger goes to the app
  where it is, so games and pinching work with several fingers. The handle's Like a computer / Like a tablet
  shows the mode now; over an Android app it is the same choice as the phone's button for that app, so switching
  either switches both.
- Tapping a text box opens the phone's own input method on the picture, Chinese and all, and the app moves the text
  box above it. Its keys are pressed where the finger is in both modes, so a held Delete repeats.
- A mouse points and clicks where it is on the picture, and its wheel scrolls. A keyboard types on the phone, Esc and
  shortcuts included.
- The blue handle on the right edge opens Keyboard (this device's input method), Like a computer or Like a tablet, Back,
  Home and Disconnect. Back on this device is Back on the phone; to leave, use Disconnect or go home.
- Text copied on either side can be pasted on the other, and files sent from the phone with *Send to computer or
  tablet* go to Downloads (on Android 9 and earlier, to this app's own Download folder).
- Disconnecting here, or leaving the app, ends the stream; the phone connects here only when you choose this
  receiver in XDesk, and a Mac plugged into the phone meanwhile does not take the stream over.

## What is supported

- H.264 (H.265 is offered when the device decodes it at the same size), decoded with low latency and shown as soon
  as each frame is ready, aspect ratio kept.
- The receiver asks for its screen size, scaled down to fit its decoder and at most 1920 on the long side, and tells
  the phone when the screen changes (rotation, HDMI mode).
- UDP video with forward error correction and TCP fallback. Earlier protocol 2 peers can still use the
  original TCP video format and 16-bit PCM.
- Opus stereo at 48 kHz on supported wireless connections. Compatible Macs can forward AAC-ELD audio with
  their fullscreen picture. Linux audio can use the dedicated Opus path.
- One phone at a time; another phone gets "busy".

The pairing token travels unencrypted: it keeps other phones on the network from casting by accident, it does not
protect against someone who can read the network.

Run `CHECK_CADENCE=1 sh moonlight/check.sh` to sample the sender queue at 60, 90 and 120 Hz with a synthetic source and a no-op transport. This does not measure network throughput or displayed frames.
