#!/bin/sh
# Builds and runs every host test in this directory (plain C, no Android needed): lorie/tests/run.sh
set -eu
dir=$(cd "$(dirname "$0")" && pwd)
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
for source in "$dir"/*.c; do
    name=$(basename "$source" .c)
    cc -std=gnu11 -Wall -Wextra -Werror -o "$out/$name" "$source"
    "$out/$name"
    echo "ok $name"
done
