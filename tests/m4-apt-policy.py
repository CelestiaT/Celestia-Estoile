"""Offline tests for the candidate's hook input and command line policy."""
from pathlib import Path
import subprocess
import tempfile
import unittest

apt = Path("desktop/m4/apt")


class Policy(unittest.TestCase):
    def test_check(self):
        script = (apt / "sudo").read_text().replace('exec "/usr/bin/$tool"', 'exec echo "$tool"')
        for tool in ("apt", "apt-get"):
            output = subprocess.check_output(["bash", "-c", script, "sudo", tool, "-s", "check"], text=True)
            self.assertEqual(output.split()[0], "apt-get")
            self.assertEqual(output.split()[-1], "check")

    def hook(self, data):
        with tempfile.TemporaryDirectory() as tmp:
            protected = Path(tmp) / "protected"
            protected.write_text("bash\nlibkwin6\nestoile-runtime\n")
            script = (apt / "guard").read_text().replace("/usr/share/estoile/protected", str(protected))
            return subprocess.run(["bash", "-c", script], text=True, input=data,
                                  capture_output=True).returncode

    def test_hook(self):
        header = "VERSION 2\nAPT::Architecture=arm64\n\n"
        actions = "hello - < 1 /tmp/hello.deb\nhello 1 = 1 **CONFIGURE**\n"
        self.assertEqual(self.hook(header + actions), 0)
        self.assertEqual(self.hook(header + "hello 1 > - **REMOVE**\n"), 0)
        for action in ["bash 1 = 1 /tmp/bash.deb", "libkwin6:arm64 2 > - **REMOVE**",
                       "estoile-runtime 1 < 2 /tmp/upgrade.deb", "broken"]:
            with self.subTest(action=action):
                self.assertNotEqual(self.hook(header + actions + action + "\n"), 0)
        self.assertNotEqual(self.hook("VERSION 1\n"), 0)

    def test_unsupported(self):
        # Do not run any host apt command even if option parsing regresses.
        script = (apt / "sudo").read_text().split("if ((simulate))")[0] + "exit 0"
        for args in ["apt -o x=y install hello", "apt-get remove -c /tmp/apt hello",
                     "apt install --allow-remove-essential bash", "dpkg -i a.deb"]:
            self.assertEqual(subprocess.run(["bash", "-c", script, "sudo", *args.split()],
                                            capture_output=True).returncode, 2)

    def test_low_space_and_pending(self):
        with tempfile.TemporaryDirectory() as tmp:
            transaction = (apt / "transaction").read_text()
            transaction = transaction.replace("/var/lib/estoile", tmp).replace(
                "/etc/apt/apt.conf.d/96estoile-snapshot", tmp + "/absent")
            transaction = transaction.replace('"/usr/bin/$tool"', "unexpected")
            script = """
id() { echo 0; }
dpkg() { return 0; }
apt-get() { [[ $1 == check ]]; }
stat() { echo '32768 4096'; }
unexpected() { exit 99; }
""" + transaction
            def invoke():
                return subprocess.run(["bash", "-c", script, "test", "apt-get", "install", "hello"],
                                      capture_output=True, text=True)
            result = invoke()
            self.assertEqual(result.returncode, 1)
            self.assertIn("256 MiB", result.stderr)
            (Path(tmp) / "pending").write_text("hello - < 1\n")
            self.assertEqual(invoke().returncode, 75)


if __name__ == "__main__":
    unittest.main()
