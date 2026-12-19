# Sourced by isolated ARM64 host tests. Requires tmp, root, lib and qemu.
if [[ -f $root/var/lib/dpkg/info/estoile-runtime.list ]]; then
    cmp app/build/runtime/assets/libddnatv-hook.so "$root/usr/lib/libddnatv-hook.so"
else
    cp app/build/runtime/assets/libddnatv-hook.so "$root/usr/lib/"
fi
execfile=$PWD/app/build/runtime/jniLibs/arm64-v8a/libddexec.so
gcc -static -nostdlib -DQEMU_PATH="\"$qemu\"" -DLOADER_PATH="\"$execfile\"" tests/relay.S -o "$tmp/relay"
guest() {
    local name=$1
    shift
    env -i "${guest_env[@]}" PATH=/usr/sbin:/usr/bin:/sbin:/bin DEBIAN_FRONTEND=noninteractive HOME=/root LANG=C TERM=dumb DDNATV_EXEC="$tmp/relay" DDNATV_ROOT="$root" \
        DDNATV_REAL_EXE="$root/usr/bin/$name" "$qemu" -E LD_PRELOAD="$root/usr/lib/libddnatv-hook.so" \
        "$lib/ld-linux-aarch64.so.1" --library-path "$lib:$root/usr/lib" --argv0 "$name" "$root/usr/bin/$name" "$@"
}
