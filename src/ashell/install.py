#!/usr/bin/env python3
"""Install Streak Saver in a-Shell's Documents folder. No third-party packages."""
import hashlib
import os
from pathlib import Path
import sys
import tempfile
from urllib.request import urlopen

BASE = "https://raw.githubusercontent.com/samuelnotfound/TiktokStreakSaver/a-shell/src/ashell/"
# Run python3 install.py --update-hashes from the source tree after rebuilding.
HASHES = {
    "streaksaver.py": "dea54efcb4cc05d9b1c2cf2395e428f5a4eecd6e74fde4cd3fba9dce0630ac8b",
    "tiktok.py": "b169ddcc456cd540b0b4304698b9b4015d487aa41e908635f2bab991a285a39d",
    "session_keychain.py": "5f2e8e1e1734cf53919c5b8545332a983261fd079753b03ed2283bc8782adb85",
    "web/index.html": "33f08ed3a2b2e121ca5405f6d759f589bf67bcea8ac0b5fc33c196efae795294",
    "web/style.css": "cc011468d65ae136134e72509586dfeebad55243292158e346ec3fcb64871146",
    "web/app.js": "4c6d1f7e7acc018e0528f8f7b94329b2d886e13c741a9705bdd5cbe370d78d62",
    "web/reader.wasm": "9a98a653c85e6fe38a89c1d29e8d4e082246b70444620412d89b437dffea3056",
}
MARKER = "# Streak Saver a-Shell launcher"
FILES = ("streaksaver.py","tiktok.py","session_keychain.py","web/index.html","web/style.css","web/app.js","web/reader.wasm")


def digest(data):
    return hashlib.sha256(data).hexdigest()


def fetch(name):
    with urlopen(BASE + name, timeout=20) as response:
        return response.read(1024 * 1024)


def install(documents, read=fetch):
    if set(HASHES) != set(FILES):
        raise ValueError("Incomplete installer manifest")
    command = documents / "bin" / "streaksaver"
    if command.is_symlink() or (command.exists() and MARKER.encode() not in command.read_bytes()[:128]):
        raise ValueError("An unrelated streaksaver command already exists. No changes made.")
    version = digest("".join(HASHES.values()).encode())[:16]
    location = Path(".streak-saver") / version
    folder = documents / location
    checked = {}
    for name, expected in HASHES.items():
        content = read(name)
        if digest(content) != expected:
            raise ValueError("Download did not match the installer. Download the latest installer and retry.")
        checked[name] = content
    for name, content in checked.items():
        target = folder / name
        target.parent.mkdir(parents=True,exist_ok=True)
        replace(target,content)
    launcher = f"""#!/usr/bin/env python3
{MARKER}
from pathlib import Path
import runpy, sys
folder = Path(__file__).resolve().parent.parent / {location.as_posix()!r}
sys.path.insert(0, str(folder))
runpy.run_path(str(folder / "streaksaver.py"), run_name="__main__")
"""
    command.parent.mkdir(parents=True,exist_ok=True)
    replace(command,launcher.encode(),executable=True)
    return command


def replace(path, content, executable=False):
    with tempfile.NamedTemporaryFile(dir=path.parent,delete=False) as out:
        temporary = Path(out.name)
        try:
            out.write(content)
            out.close()
            if executable:
                temporary.chmod(0o755)
            os.replace(temporary,path)
        finally:
            temporary.unlink(missing_ok=True)


def update():
    path = Path(__file__).resolve()
    before, tail = path.read_text(encoding="utf-8").split("\nHASHES = {\n",1)
    after = tail.split("\n}\n",1)[-1] if not tail.startswith("}\n") else tail[2:]
    rows = []
    for name in FILES:
        content = (path.parent/name).read_bytes()
        if not name.endswith(".wasm"):
            content = content.replace(b"\r\n", b"\n")
        rows.append(f'    "{name}": "{digest(content)}",')
    path.write_text(before+"\nHASHES = {\n"+"\n".join(rows)+"\n}\n"+after, encoding="utf-8", newline="\n")


if __name__ == "__main__":
    if sys.argv[1:] == ["--update-hashes"]:
        update()
    else:
        try:
            install(Path.home() / "Documents")
        except (OSError,ValueError) as error:
            sys.exit("Installation failed. " + str(error))
        print("Installed. Type streaksaver to open the app.")
