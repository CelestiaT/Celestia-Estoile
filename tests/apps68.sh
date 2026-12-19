#!/usr/bin/env bash
# Exercise the interactive runner through a guest PTY with legacy btop settings.
set -euo pipefail
cd "$(dirname "$0")/.."
mode=session68
if [[ -n ${M4_CANDIDATE:-} ]]; then mode=session-candidate; fi
tools/plasma-guest.sh "${1:?ADB serial required}" "$mode" <<'GUEST'
cd ~
export TERM=xterm-256color
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
for exe in /usr/local/bin/btop /usr/bin/btop; do
    printf 'shown_boxes = "cpu mem net proc"\n' >"$tmp/btop.conf"
    (sleep 1; printf '\033[B'; sleep 1; printf q) |
        timeout 8 script -qec "stty rows 40 cols 130; $exe --config $tmp/btop.conf -u 500" /dev/null >"$tmp/screen" 2>&1 ||
        { tail -c 350 "$tmp/screen"; exit 1; }
    test "$(wc -c <"$tmp/screen")" -gt 1000
    if grep -qF 'Failed to parse /proc/stat' "$tmp/screen"; then exit 1; fi
    echo "$exe PTY OK"
done
timeout 10 nvim --headless -u NONE -i NONE -n +'lua vim.api.nvim_buf_set_lines(0,0,-1,false,{"ok"})' +"w $tmp/nvim.txt" +qa!
rg -qx ok "$tmp/nvim.txt"
fdfind -F nvim.txt "$tmp" | grep -q nvim.txt
ffmpeg -loglevel error -f lavfi -i testsrc2=s=160x90:r=12 -t 1 -c:v ffv1 "$tmp/sample.mkv"
ffprobe -v error -show_entries stream=codec_name,width,height -of json "$tmp/sample.mkv" |
    jq -e '.streams[0] == {"codec_name":"ffv1","width":160,"height":90}'
timeout 10 mpv --no-config --vo=null --ao=null --no-terminal "$tmp/sample.mkv"
echo "Editor, CLI and video decode OK"
GUEST
