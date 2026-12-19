# Only for a dedicated M4e test system with the local fixture.
set -eu
export PATH=/usr/local/bin:$PATH
state=/var/lib/estoile
test ! -e "$state/pending"
test ! -e /tmp/allow-configuration
test ! -e /var/lib/dpkg/info/estoile-recovery-test.list
cp "$state/added" /tmp/added.before
if sudo apt-get -y install /tmp/fixture.deb </dev/null; then exit 1; fi
grep '^estoile-recovery-test ' "$state/pending"
if sudo apt-get -y install hello </dev/null; then exit 1; else test "$?" = 75; fi
sudo apt recover </dev/null
test -s "$state/pending"
if sudo apt recover apply </dev/null; then exit 1; fi
test -s "$state/pending"
touch /tmp/allow-configuration
sudo apt recover apply </dev/null
test ! -e "$state/pending"
test ! -s "$state/audit"
grep -Fx estoile-recovery-test "$state/added"
sudo apt-get -y purge estoile-recovery-test </dev/null
cmp "$state/added" /tmp/added.before
rm /tmp/allow-configuration /tmp/added.before
echo 'Recovery passed'
