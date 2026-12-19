# Guest-side offline checks, each run in a fresh throwaway HOME.
set -ex
cd /home/celestia
test "$(id -u)" != 0
export HOME=$PWD
mkdir -p work
cd work
python3 -m venv py
py/bin/python -c 'import ssl, sqlite3, sys; assert sys.prefix != sys.base_prefix; print(sys.version)'
py/bin/python -m pip --version
node -e 'if (process.arch !== "arm64") process.exit(1); console.log(process.version)'
py/bin/python -m pip install --no-index --no-deps /usr/share/python-wheels/setuptools-*.whl
py/bin/python -c 'import setuptools; print(setuptools.__version__)'
npm --version
npx --version
printf '%s\n' '{"name":"estoile-test","version":"1.0.0","scripts":{"test":"node check.js"}}' >package.json
printf '%s\n' 'if (process.arch !== "arm64") process.exit(1); console.log(process.arch)' >check.js
npm --offline test
python3 -c 'import os; p=os.posix_spawn("/usr/bin/npm", ["npm","--version"], os.environ); assert os.waitpid(p, 0)[1] == 0'
printf '%s\n' 'int main(void) { return 0; }' > hello.c
cc hello.c -o hello
./hello
rustc --version
cargo --version
test -f demo/Cargo.toml || cargo new --vcs none --bin demo
cd demo
touch src/main.rs
cargo run --offline
