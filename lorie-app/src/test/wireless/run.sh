#!/bin/sh
set -eu
here=$(cd "$(dirname "$0")" && pwd)
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -d "$out" "$here/../../main/java/com/termux/x11/WirelessRate.java" "$here/WirelessRateCheck.java"
java -ea -cp "$out" com.termux.x11.WirelessRateCheck
