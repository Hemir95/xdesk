#!/bin/bash
# Test the packaged playback path with a private bus, runtime and simulated Android DAC.
set -eu
root=$(realpath "${1:?pass an extracted core package root}")
here=$(cd "$(dirname "$0")" && pwd)
if [ "${2:-}" != --isolated ]; then
    exec dbus-run-session -- bash "$0" "$root" --isolated
fi
export XDG_RUNTIME_DIR=$(mktemp -d)
export XDG_CONFIG_HOME=$XDG_RUNTIME_DIR/config XDG_STATE_HOME=$XDG_RUNTIME_DIR/state
mkdir -p "$XDG_CONFIG_HOME/pipewire/pipewire.conf.d"
cp "$root/etc/pipewire/pipewire.conf.d/xdesk.conf" "$XDG_CONFIG_HOME/pipewire/pipewire.conf.d/"
unset PULSE_SERVER
# Source the real startup script with its own path as $0 so cleanup owns every process.
exec bash -eu -c '
    trap '\''jobs -p | xargs -r kill 2>/dev/null || true; wait || true; rm -rf "$XDG_RUNTIME_DIR"'\'' EXIT
    source "$0"
    [ "$(pactl get-default-sink)" = xdesk ]
    [ -S xdesk-audio.sock ] && [ ! -S xdesk-mic.sock ]
    XDESK_TEST_SOCKET="$XDG_RUNTIME_DIR/xdesk-audio.sock" timeout 10 python3 "$1/fake-audio.py" --seconds 4 --out received.wav &
    dac=$!
    sleep 0.4
    python3 - <<"PY"
import math, struct, wave
with wave.open("tone.wav","wb") as w:
    w.setparams((2,2,48000,0,"NONE",""))
    w.writeframes(b"".join(struct.pack("<hh",x,-x) for i in range(48000)
                           for x in [round(10000*math.sin(2*math.pi*440*i/48000))]))
PY
    timeout 8 paplay --device=xdesk tone.wav
    timing=0; wait "$dac" || timing=$?
    [ "$timing" -lt 2 ] || exit "$timing"
    python3 - <<"PY"
import array, wave
with wave.open("received.wav","rb") as w:
    assert (w.getframerate(), w.getnchannels(), w.getsampwidth()) == (48000,2,2)
    a=array.array("h",w.readframes(w.getnframes()))
left=a[::2]
cycles=sum(x<=0<y for x,y in zip(left,left[1:]))
assert 435 <= cycles <= 445, cycles
assert max(left)>1000 and max(abs(x+y) for x,y in zip(left,a[1::2])) < 10
print("ok playback, opposite stereo channels, cycles",cycles)

PY
    if [ "$timing" -ne 0 ]; then
        echo "Playback data verified, simulated DAC timing exceeded the 2 ms limit" >&2
        exit "$timing"
    fi
' "$root/usr/lib/xdesk/start-audio" "$here"
