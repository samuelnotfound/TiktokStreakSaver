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
    "streaksaver.py": "66f22f3b4229da7985d63a2b6173f5a2f159e1306ba1703216aebe01b28e259b",
    "tiktok.py": "b169ddcc456cd540b0b4304698b9b4015d487aa41e908635f2bab991a285a39d",
    "web/index.html": "33f08ed3a2b2e121ca5405f6d759f589bf67bcea8ac0b5fc33c196efae795294",
    "web/style.css": "69f95117bc2b6ea2bbabd2a0264d740978448ecd229ce1dccc96b5fdc7e84164",
    "web/app.js": "f6199cc048fe7e8389bec0073746b3883d268271dca9644d3ef8e59f27b94b20",
    "web/reader.wasm": "9a98a653c85e6fe38a89c1d29e8d4e082246b70444620412d89b437dffea3056",
}
MARKER = "# Streak Saver a-Shell launcher"
FILES = ("streaksaver.py","tiktok.py","web/index.html","web/style.css","web/app.js","web/reader.wasm")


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
