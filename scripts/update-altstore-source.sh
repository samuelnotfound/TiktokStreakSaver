#!/usr/bin/env bash
# Updates dist/altstore/source.json from an IPA file and GitHub release tag.
# Version fields are read from the IPA Info.plist (must match for AltStore).
#
# Usage: ./scripts/update-altstore-source.sh path/to/StreakSaver.ipa ios-v1.0.0 [asset-name.ipa]
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
JSON="$ROOT/dist/altstore/source.json"
IPA="${1:?IPA path required}"
TAG="${2:?Release tag required (e.g. ios-v1.0.0)}"

if [ ! -f "$IPA" ]; then
  echo "IPA not found: $IPA" >&2
  exit 1
fi

read_version_from_ipa() {
  python3 - "$IPA" <<'PY'
import plistlib, sys, zipfile

ipa_path = sys.argv[1]
with zipfile.ZipFile(ipa_path) as zf:
    plist_path = next(
        n for n in zf.namelist()
        if n.startswith("Payload/") and n.endswith(".app/Info.plist") and n.count("/") == 2
    )
    data = zf.read(plist_path)

plist = plistlib.loads(data)
version = plist.get("CFBundleShortVersionString", "")
build = str(plist.get("CFBundleVersion", ""))
if not version or not build:
    raise SystemExit("Could not read CFBundleShortVersionString/CFBundleVersion from IPA")
print(version)
print(build)
print(plist["CFBundleIdentifier"])
print(plist["MinimumOSVersion"])
PY
}

{ read -r VERSION; read -r BUILD_VERSION; read -r BUNDLE_ID; read -r MIN_OS; } < <(read_version_from_ipa)

SIZE=$(stat -f%z "$IPA" 2>/dev/null || stat -c%s "$IPA")
REPO="${GITHUB_REPOSITORY:-samuelnotfound/TiktokStreakSaver-iOS-Android}"
ASSET="${3:-StreakSaver.ipa}"
DOWNLOAD_URL="https://github.com/${REPO}/releases/download/${TAG}/${ASSET}"
VERSION_DATE=$(date -u +"%Y-%m-%dT%H:%M:%SZ")
SOURCE_URL="https://raw.githubusercontent.com/${REPO}/main/dist/altstore/source.json"

read_app_permissions_from_ipa() {
  python3 - "$IPA" <<'PY'
import json, plistlib, subprocess, sys, zipfile, tempfile
from pathlib import Path

ipa_path = sys.argv[1]
scratch = tempfile.TemporaryDirectory()
tmpdir = scratch.name
with zipfile.ZipFile(ipa_path) as zf:
    zf.extractall(tmpdir)

skip = {"application-identifier", "com.apple.developer.team-identifier"}
entitlements = set()
privacy = {}

def executable(bundle: Path):
    info = plistlib.loads((bundle / "Info.plist").read_bytes())
    name = info.get("CFBundleExecutable")
    if not name:
        return None
    exe = bundle / name
    return exe if exe.exists() else None

for info_plist in (Path(tmpdir) / "Payload").rglob("Info.plist"):
    bundle = info_plist.parent
    if bundle.suffix not in (".app", ".appex"):
        continue
    info = plistlib.loads(info_plist.read_bytes())
    for key, value in info.items():
        if "UsageDescription" in key and isinstance(value, str):
            privacy[key] = value
    exe = executable(bundle)
    if not exe:
        raise SystemExit(f"Missing executable in {bundle.name}")
    xml = subprocess.check_output(["codesign", "-d", "--entitlements", ":-", str(exe)])
    if xml:
        entitlements.update(set(plistlib.loads(xml)) - skip)

scratch.cleanup()
print(json.dumps({
    "entitlements": sorted(entitlements),
    "privacy": privacy,
}))
PY
}

APP_PERMISSIONS=$(read_app_permissions_from_ipa)

python3 - "$JSON" "$REPO" "$BUNDLE_ID" "$VERSION" "$BUILD_VERSION" "$VERSION_DATE" \
  "$DOWNLOAD_URL" "$SIZE" "$MIN_OS" "$APP_PERMISSIONS" "$SOURCE_URL" "$TAG" <<'PY'
import json, sys
from pathlib import Path

_, filename, repo, bundle, version, build, date, url, size, minimum, permissions, source, tag = sys.argv
path = Path(filename)
data = json.loads(path.read_text())
data["sourceURL"] = source
data["identifier"] = f"{bundle}.altstore"
data["website"] = f"https://github.com/{repo}"
data["iconURL"] = f"https://raw.githubusercontent.com/{repo}/main/docs/imgs/icon.png"
app = data["apps"][0]
previous = app.get("versions", []) if app["bundleIdentifier"] == bundle else []
app["bundleIdentifier"] = bundle
app["developerName"] = repo.split("/")[0]
app["iconURL"] = data["iconURL"]
app.pop("marketplaceID", None)  # AltStore Classic rejects notarized/PAL apps
latest = dict(version=version, buildVersion=build, date=date, downloadURL=url,
              size=int(size), minOSVersion=minimum)
# A rolling URL always serves one build. Never advertise old sizes at that URL.
if tag == "nightly":
    latest["marketingVersion"] = f"{version} Nightly ({build})"
    app["versions"] = [latest]
else:
    app["versions"] = [latest] + [item for item in previous
        if "/download/nightly/" not in item["downloadURL"]
        and (item["version"], item.get("buildVersion")) != (version, build)]
# Keep older clients on the same IPA as the first entry in versions.
app.update(version=version, buildVersion=build, downloadURL=url, size=int(size), versionDate=date)
app["appPermissions"] = json.loads(permissions)
app.pop("permissions", None)
path.write_text(json.dumps(data, indent=2) + "\n")
print(f"Updated {path}")
print(f"  version:       {version}")
print(f"  buildVersion:  {build}")
print(f"  size:          {size} bytes")
print(f"  downloadURL:   {url}")
perms = app["appPermissions"]
print(f"  entitlements:  {', '.join(perms.get('entitlements', []))}")
print(f"  privacy keys:  {', '.join(perms.get('privacy', {}).keys())}")
PY
