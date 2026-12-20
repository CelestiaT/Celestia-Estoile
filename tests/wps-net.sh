#!/usr/bin/env bash
set -eu
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
cc -Wall -Werror -shared -fPIC runtime/wps-net.c -ldl -o "$tmp/net.so"
cc -Wall -Werror -shared -fPIC -DPROVIDER tests/wps-net.c -o "$tmp/provider.so"
cc -Wall -Werror tests/wps-net.c -o "$tmp/check"
LD_PRELOAD="$tmp/net.so:$tmp/provider.so" "$tmp/check"
echo 'WPS interface enumeration and glibc ownership passed'
