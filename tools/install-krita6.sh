#!/bin/bash
# Run as celestia in Estoile. Optional first argument: directory with verified .debs.
set -euo pipefail
[[ $HOME == /home/celestia && $(uname -m) == aarch64 ]] || exit 2
base=$HOME/.local/opt/estoile-krita6
apps=$HOME/.local/share/applications
mkdir -p "${base%/*}" "$apps"
work=$(mktemp -d "${base%/*}/.krita6.XXXXXXXX")
trap 'rm -rf -- "$work"' EXIT
prefix=$base/6.0.5
if [[ ! -x $prefix/usr/bin/krita ]]; then
    mkdir "$work/tree"
    while read -r digest path; do
        file=$work/${path##*/}
        if [[ -n ${1:-} ]]; then
            file=$1/${path##*/}
        else
            curl -fSL --retry 2 "https://mirrors.tuna.tsinghua.edu.cn/debian/$path" -o "$file" ||
                curl -fSL --retry 2 "https://deb.debian.org/debian/$path" -o "$file"
        fi
        echo "$digest  $file" | sha256sum -c -
        dpkg-deb -x "$file" "$work/tree"
    done <<'PACKAGES'
663b0f054b0b9bc742d1431634dd646b6c2e7bf9f499e9cbd2ffb9f359c0d041 pool/main/k/krita/krita_6.0.5+dfsg-1_arm64.deb
6806ab523e554ce4dadcb5e53da4f7bbccd18c5e3f9a5b020248a8b24c9b3f22 pool/main/k/krita/krita-data_6.0.5+dfsg-1_all.deb
0e41eaaf84ef2a935351e11388838741727900055c2680364f0e221f476ef8f6 pool/main/libq/libquazip1/libquazip1-qt6-1.7_1.7.2-1_arm64.deb
PACKAGES
    mkdir -p "$base"
    mv -T "$work/tree" "$prefix"
fi
cat > "$work/krita6" <<'LAUNCH'
#!/bin/bash
set -eu
base=$HOME/.local/opt/estoile-krita6
usr=$base/6.0.5/usr
lib=$usr/lib/aarch64-linux-gnu
export XDG_CONFIG_HOME=$HOME/.config/estoile-krita6
export XDG_DATA_HOME=$HOME/.local/share/estoile-krita6
export XDG_CACHE_HOME=$HOME/.cache/estoile-krita6
mkdir -p "$XDG_CONFIG_HOME" "$XDG_DATA_HOME" "$XDG_CACHE_HOME"
export XDG_DATA_DIRS=$usr/share:/usr/share
export LD_LIBRARY_PATH=$lib${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}
export QT_PLUGIN_PATH=$lib:/usr/lib/aarch64-linux-gnu/qt6/plugins
export QML_IMPORT_PATH=$lib/qt6/qml:/usr/lib/aarch64-linux-gnu/qt6/qml
export QT_QPA_PLATFORM=xcb
export VK_DRIVER_FILES=/usr/lib/turnip.json VK_ICD_FILENAMES=/usr/lib/turnip.json
export MESA_LOADER_DRIVER_OVERRIDE=zink GALLIUM_DRIVER=zink LIBGL_KOPPER_DRI2=true
export MESA_VK_WSI_DEBUG=sw LIBGL_KOPPER_DISABLE=true
exec "$usr/bin/krita" "$@"
LAUNCH
chmod 755 "$work/krita6"
mv -f "$work/krita6" "$base/krita6"
cat > "$apps/org.celestia.Krita6.desktop" <<DESKTOP
[Desktop Entry]
Name=Krita 6 (GPU)
Type=Application
Exec=$base/krita6 %F
Icon=$prefix/usr/share/icons/hicolor/256x256/apps/krita.png
Categories=Graphics;2DGraphics;RasterGraphics;
StartupWMClass=krita
MimeType=application/x-krita;image/openraster;
DESKTOP
