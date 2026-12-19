# Sourced by interactive Ghostty/Zsh in a debug-only candidate.
setopt err_exit pipe_fail
exec 3>/tmp/apt-progress
exec 2> >(tee /tmp/apt-errors >&2)
trap 'print -u3 "exit $?"' EXIT
[[ -t 0 && -t 1 && $USER == celestia && $(id -u) != 0 ]]
print -u3 "tty $(tty) uid $(id -u)"
check_menu() {
    local -a caches
    caches=($HOME/.cache/ksycoca6_*(.N))
    (( ${#caches} > 0 )) || return 2
    python3 - "${caches[@]}" <<'PY'
from pathlib import Path
import sys
data = [Path(p).read_bytes() for p in sys.argv[1:]]
def indexed(app):
    return any((app + ".desktop").encode("utf-16-be") in cache for cache in data)
if not indexed("org.kde.dolphin"):
    sys.exit(2)
sys.exit(0 if indexed("org.kde.kcalc") else 1)
PY
}
case $1 in
    install)
        print -u3 update
        sudo apt update
        apt show hello | cat
        print -u3 install
        sudo apt -y install hello kcalc
        grep -Fx hello /var/lib/estoile/added
        grep -Fx kcalc /var/lib/estoile/added
        ;;
    restart)
        print -u3 persisted
        hello
        check_menu
        print -u3 reinstall
        sudo apt-get -y reinstall hello kcalc
        ;;
    remove)
        print -u3 remove
        sudo apt-get -y remove hello kcalc
        [[ ! -e /usr/bin/hello && ! -e /usr/share/applications/org.kde.kcalc.desktop ]]
        if check_menu; then exit 3; else [[ $? == 1 ]]; fi
        if grep -Ex 'hello|kcalc' /var/lib/estoile/added; then exit 4; fi
        ;;
    *) exit 2 ;;
esac
if [[ $1 != remove ]]; then
    print -u3 launch
    hello
    check_menu
    kioclient exec /usr/share/applications/org.kde.kcalc.desktop
fi
[[ $(id -u) != 0 && ! -s /var/lib/estoile/audit ]]
print -u3 "success $1"
sleep 10
