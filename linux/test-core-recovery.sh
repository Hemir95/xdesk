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
sed -n '/^unduplicate()/p; /^drivers_ready()/,/^}/p' "$gpu" >> "$tmp/checks"
. "$tmp/checks"
dpkg() { [ "$1" = --compare-versions ] && [ "$3" = ge ] && [ "$2" -ge "$4" ]; }
core_ok "installed $NEED"
core_ok "installed $((NEED+1))"
for bad in "" "installed $((NEED-1))" "unpacked $NEED" "half-configured $NEED"; do
    if core_ok "$bad"; then echo "accepted incomplete core: $bad"; exit 1; fi
done
ICD=$tmp/icd L=$tmp/lib
mkdir -p "$ICD" "$L/dri"
for f in "$L/libvulkan_freedreno.so" "$L/dri/kgsl_dri.so" "$L/libGLX_mesa.so.0" \
         "$L/libgallium-27.0.0-devel.so" "$ICD/freedreno_icd.aarch64.json"; do
    echo test > "$f"
done
ln -s ../libgallium-27.0.0-devel.so "$L/dri/termuxva_drv_video.so"
ln -s termuxva_drv_video.so "$L/dri/kgsl_drv_video.so"
unduplicate
unduplicate
[ ! -e "$ICD/freedreno_icd.aarch64.json" ]
drivers_ready
for f in "$ICD/freedreno_icd.json" "$L/dri/kgsl_dri.so" "$L/libGLX_mesa.so.0" "$L/libvulkan_freedreno.so" "$gallium"; do
    : > "$f"
    if drivers_ready; then echo "accepted incomplete driver: $f"; exit 1; fi
    echo test > "$f"
done
ln -sf kgsl_dri.so "$L/dri/kgsl_drv_video.so"
if drivers_ready; then echo "accepted unrelated VA driver"; exit 1; fi
echo "ok core and driver recovery"
