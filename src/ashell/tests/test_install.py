from pathlib import Path
from tempfile import TemporaryDirectory
import json
import subprocess
import sys
import unittest
from urllib.request import Request, urlopen

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0,str(ROOT))
from install import install


def local(name):
    data = (ROOT / name).read_bytes()
    return data if name.endswith(".wasm") else data.replace(b"\r\n",b"\n")


class InstallTest(unittest.TestCase):
    def test_install_and_launch(self):
        with TemporaryDirectory() as root:
            home = Path(root)
            command = install(home, local)
            original = command.read_bytes()
            with self.assertRaises(ValueError):
                install(home, lambda name: b"broken" if name == "web/reader.wasm" else local(name))
            self.assertEqual(command.read_bytes(), original)
            self.assertEqual(command,install(home,local))
            with subprocess.Popen([sys.executable,str(command),"--no-open"],cwd=root,
                                  text=True,stdout=subprocess.PIPE) as proc:
                try:
                    url=proc.stdout.readline().strip()
                    self.assertTrue(url.startswith("http://127.0.0.1:"))
                    with urlopen(url+"sample",timeout=3) as response:
                        self.assertEqual(len(json.load(response)["names"]),8)
                    with urlopen(Request(url+"quit",headers={"X-Streak-Saver":"1"},data=b""),timeout=3) as response:
                        self.assertEqual(response.status,204)
                    self.assertEqual(proc.wait(timeout=5),0)
                finally:
                    if proc.poll() is None:
                        proc.terminate()

    def test_respects_existing_command(self):
        with TemporaryDirectory() as root:
            command = Path(root) / "bin" / "streaksaver"
            command.parent.mkdir()
            command.write_bytes(b"not ours")
            with self.assertRaises(ValueError):
                install(Path(root),local)
            self.assertEqual(command.read_bytes(),b"not ours")
