#!/bin/sh
# Host checks for interrupted installs. Only load predicates, never run apt or modify host drivers.
set -eu
cd "$(dirname "$0")/.."
update=lorie-app/src/main/assets/linux/xdesk-update
gpu=linux/packages/xdesk-core/usr/lib/xdesk/xdesk-gpu
NEED=$(awk '/^Version:/{print $2}' linux/packages/xdesk-core/DEBIAN/control)
grep -q "^NEED=$NEED " "$update"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
sed -n '/^core_ok()/p' "$update" > "$tmp/checks"
sed -n '/^normalize_icd()/,/^}/p; /^drivers_ready()/,/^}/p' "$gpu" >> "$tmp/checks"
. "$tmp/checks"
dpkg() { [ "$1" = --compare-versions ] && [ "$3" = ge ] && [ "$2" -ge "$4" ]; }
core_ok "installed $NEED"
core_ok "installed $((NEED+1))"
for bad in "" "installed $((NEED-1))" "unpacked $NEED" "half-configured $NEED"; do
    if core_ok "$bad"; then echo "accepted incomplete core: $bad"; exit 1; fi
done
ICD=$tmp/icd L=$tmp/lib VA_DIR=$tmp/va VA_ID=test
mkdir -p "$ICD" "$L/dri" "$VA_DIR"
for f in "$L/libvulkan_freedreno.so" "$L/dri/kgsl_dri.so" "$L/libGLX_mesa.so.0" \
         "$VA_DIR/termuxva_drv_video.so" "$ICD/freedreno_icd.aarch64.json"; do
    echo test > "$f"
done
echo "$VA_ID" > "$VA_DIR/revision"
normalize_icd
normalize_icd
[ ! -e "$ICD/freedreno_icd.aarch64.json" ]
drivers_ready
for f in "$ICD/freedreno_icd.json" "$L/dri/kgsl_dri.so" "$VA_DIR/revision" "$VA_DIR/termuxva_drv_video.so"; do
    : > "$f"
    if drivers_ready; then echo "accepted incomplete driver: $f"; exit 1; fi
    echo test > "$f"
done
echo "ok core and driver recovery"
