#!/usr/bin/env bash
# Offline ARM64 resolver. M4 simulations start from an empty dpkg status.
set -euo pipefail
cd "$(dirname "$0")/.."
qemu=$(command -v "${QEMU_AARCH64:-qemu-aarch64}")
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
root=$tmp/debian
lib=$root/usr/lib/aarch64-linux-gnu
mkdir "$root"
python3 tools/unpack-base.py "$root"
release=build/debian/InRelease
gpgv --keyring "$root/usr/share/keyrings/debian-archive-keyring.pgp" "$release"
grep -qx 'Codename: trixie' "$release"
sha=$(awk 'length($1)==64 && $3=="main/binary-arm64/Packages.xz" {print $1}' "$release")
echo "$sha  build/debian/arm64.xz" | sha256sum -c -
lists=$root/var/lib/apt/lists
mkdir -p "$lists/partial" "$root/dev/shm"
prefix=$lists/mirrors.tuna.tsinghua.edu.cn_debian_dists_trixie
cp "$release" "${prefix}_InRelease"
xz -dc build/debian/arm64.xz > "${prefix}_main_binary-arm64_Packages"
cp app/build/runtime/assets/libddnatv-hook.so "$root/usr/lib/"
execfile=$PWD/app/build/runtime/jniLibs/arm64-v8a/libddexec.so
gcc -static -nostdlib -DQEMU_PATH="\"$qemu\"" -DLOADER_PATH="\"$execfile\"" tests/relay.S -o "$tmp/relay"
guest() {
    local name=$1
    shift
    env -i PATH=/usr/bin:/bin HOME=/root LANG=C TERM=dumb DDNATV_EXEC="$tmp/relay" DDNATV_ROOT="$root" \
        DDNATV_REAL_EXE="$root/usr/bin/$name" "$qemu" -E LD_PRELOAD="$root/usr/lib/libddnatv-hook.so" \
        "$lib/ld-linux-aarch64.so.1" --library-path "$lib:$root/usr/lib" --argv0 "$name" "$root/usr/bin/$name" "$@"
}
if [[ ${1:-} =~ ^(plasma68|m4|m4-addons|m4-sdk)$ ]]; then
    # Resolve only in a throwaway copy. Never add sid to a user's trixie apt sources.
    : >"$root/etc/apt/sources.list.d/debian.sources"
    for suite in sid experimental; do
        prefix=$lists/mirrors.tuna.tsinghua.edu.cn_debian_dists_$suite
        release=build/k68/$suite.release
        gpgv --keyring "$root/usr/share/keyrings/debian-archive-keyring.pgp" "$release"
        grep -qx "Codename: ${suite/experimental/rc-buggy}" "$release"
        sha=$(awk 'length($1)==64 && $3=="main/binary-arm64/Packages.xz" {print $1}' "$release")
        echo "$sha  build/k68/$suite.xz" | sha256sum -c -
        cp "$release" "${prefix}_InRelease"
        xz -dc "build/k68/$suite.xz" > "${prefix}_main_binary-arm64_Packages"
        echo "deb https://mirrors.tuna.tsinghua.edu.cn/debian $suite main" >>"$root/etc/apt/sources.list"
    done
    seeds=(
        plasma-workspace plasma-desktop kwin-wayland kwin-style-breeze breeze-cursor-theme
        plasma-keyboard kscreen systemsettings qt6-wayland dbus-daemon fonts-wqy-microhei
        qml-qt6 libgles2 libgl1-mesa-dri libegl-mesa0 libvulkan1 libglib2.0-bin
        kwrite dolphin gwenview firefox-esr krita/sid krita-data/sid libadwaita-1-0 libgtk-4-1 libonig5
        curl/sid libcurl4t64/sid libngtcp2-crypto-ossl0/sid wget git btop tree ncdu zoxide fzf fastfetch zsh zsh-autosuggestions zsh-syntax-highlighting
        neovim/sid ffmpeg/sid mpv/sid ripgrep jq fd-find
        less file ca-certificates shared-mime-info fonts-dejavu-mono qtwayland5
    )
    if [[ $1 != plasma68 ]]; then
        mkdir -p build/m4
        : > "$root/tmp/empty"
        # Allow only the reviewed Plasma subset from experimental.
        {
            echo "Package: $(xargs <desktop/m4-experimental.txt)"
            printf 'Pin: release a=experimental\nPin-Priority: 990\n\n'
            printf 'Package: *\nPin: release a=experimental\nPin-Priority: -1\n'
        } >"$root/etc/apt/preferences.d/estoile"
        sdk=(build-essential pkg-config python3-dev python3-venv python3-pip pipx rustc cargo nodejs npm)
        if [[ $1 == m4-sdk ]]; then
            sha256sum -c desktop/m4.sha256
            mapfile -t core < <(awk '{print $1 "=" $2}' desktop/m4-core.lock)
            guest apt-get -o Dir::State::status=/tmp/empty -s -qq --no-install-recommends install \
                "${core[@]}" "${sdk[@]}" >build/m4/sdk.txt
            awk '/^Inst / {print $2,substr($3,2)}' build/m4/sdk.txt | LC_ALL=C sort >build/m4/sdk.versions
            sha256sum -c desktop/m4-sdk.sha256
            exit 0
        fi
        if [[ $1 == m4-addons ]]; then
            sha256sum -c desktop/m4.sha256
            mapfile -t locked < <(awk '{print $1 "=" $4}' desktop/m4-system.lock)
            simulate() {
                local group=$1
                shift
                guest apt-get -o Dir::State::status=/tmp/empty -o Dir::Cache::pkgcache= -o Dir::Cache::srcpkgcache= \
                    -s -qq --no-install-recommends install "${locked[@]}" "$@" >"build/m4/$group.txt"
            }
            simulate dev "${sdk[@]}" &
            dev=$!
            simulate wine wine wine64 &
            wine=$!
            simulate flatpak flatpak bubblewrap &
            flatpak=$!
            rc=0
            for job in "$dev" "$wine" "$flatpak"; do wait "$job" || rc=1; done
            (( rc == 0 )) || exit "$rc"
            python3 tools/m4-addons.py
            sha256sum -c desktop/m4-addons.sha256
            exit 0
        fi
        awk '/^Package: / {p=$2} /^Essential: yes$|^Priority: required$/ {print p}' \
            "$lists/"*sid_main_binary-arm64_Packages | sort -u >build/m4/required
        mapfile -t base <build/m4/required
        guest apt-get -o Dir::State::status=/tmp/empty -s --no-install-recommends install \
            "${base[@]}" apt debian-archive-keyring ca-certificates >build/m4/core.txt
        guest apt-get -o Dir::State::status=/tmp/empty -s --no-install-recommends install \
            "${base[@]}" apt debian-archive-keyring "${seeds[@]%/sid}" >build/m4/apt.txt
        python3 tools/plasma-manifest.py m4
        awk '/^Inst / {print $2,substr($3,2)}' build/m4/core.txt | diff -u desktop/m4-core.lock -
        diff -u desktop/m4-system.lock build/m4/system.lock
        sha256sum -c desktop/m4.sha256
        exit 0
    fi
    guest apt-get -s -t experimental --no-install-recommends install "${seeds[@]}" \
        >build/k68/apt.txt
    grep '^Inst plasma-workspace ' build/k68/apt.txt
    exit 0
fi
guest dpkg --audit > "$tmp/audit"
if [[ -s $tmp/audit ]]; then cat "$tmp/audit"; exit 1; fi
guest apt-get check
guest apt-get -s --no-install-recommends install plasma-workspace plasma-desktop kwin-wayland \
    qt6-wayland dbus-daemon fonts-wqy-microhei breeze-cursor-theme kwin-style-breeze systemsettings kscreen kwrite dolphin firefox-esr \
    libadwaita-1-0 libgtk-4-1 libonig5 libglib2.0-bin \
    > "$tmp/simulation"
grep '^Inst plasma-workspace ' "$tmp/simulation"
cp "$tmp/simulation" build/plasma-apt.txt
python3 tools/plasma-manifest.py
{
    awk '{print $1,$2,$3}' build/plasma-packages.txt
    grep '^qml-qt6 ' desktop/quick.lock
} >build/plasma.lock
diff -u desktop/plasma.lock build/plasma.lock
