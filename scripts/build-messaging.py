"""Build the native sender for MAUI Android or the SwiftUI host."""
import argparse
import os
from pathlib import Path
import platform
import shutil
import subprocess

ROOT = Path(__file__).resolve().parents[1] / "src" / "streak-dm"
ANDROID = {
    "android-arm64": ("aarch64-linux-android", "arm64-v8a"),
    "android-arm": ("armv7-linux-androideabi", "armeabi-v7a"),
    "android-x64": ("x86_64-linux-android", "x86_64"),
    "android-x86": ("i686-linux-android", "x86"),
}
IOS = {"iphoneos": ["aarch64-apple-ios"], "iphonesimulator": ["aarch64-apple-ios-sim", "x86_64-apple-ios"]}


def build(triple, ndk=None):
    env = os.environ.copy()
    env.setdefault("CARGO_TARGET_DIR", str(ROOT / "target"))
    if ndk:
        system = {"Darwin": "darwin", "Linux": "linux", "Windows": "windows"}[platform.system()]
        tools = ndk / "toolchains/llvm/prebuilt" / (system + "-x86_64") / "bin"
        compiler = triple.replace("armv7-", "armv7a-") + "24-clang"
        clang = tools / (compiler + (".cmd" if system == "windows" else ""))
        if not clang.is_file():
            raise SystemExit(f"Missing Android NDK compiler at {clang}")
        suffix = triple.replace("-", "_")
        env["CC_" + suffix] = str(clang)
        env["AR_" + suffix] = str(tools / ("llvm-ar.exe" if system == "windows" else "llvm-ar"))
        env["CARGO_TARGET_" + suffix.upper() + "_LINKER"] = str(clang)
        env["CARGO_TARGET_" + suffix.upper() + "_RUSTFLAGS"] = "-C link-arg=-Wl,-z,max-page-size=16384"
    else:
        env["IPHONEOS_DEPLOYMENT_TARGET"] = "17.0"
    subprocess.run(["cargo", "rustc", "--locked", "--release", "--target", triple,
                    "--crate-type", "cdylib" if ndk else "staticlib"], cwd=ROOT, env=env, check=True)
    name = "libstreak_dm.so" if ndk else "libstreak_dm.a"
    return Path(env["CARGO_TARGET_DIR"]) / triple / "release" / name


def main():
    args = argparse.ArgumentParser()
    args.add_argument("platform", choices=["android", "ios"])
    args.add_argument("--ndk", default=os.getenv("ANDROID_NDK_HOME") or os.getenv("ANDROID_NDK_ROOT"))
    args.add_argument("--sdk", default=os.getenv("ANDROID_HOME") or os.getenv("ANDROID_SDK_ROOT"))
    args.add_argument("--rids", default="")
    opts = args.parse_args()
    if opts.platform == "android":
        ndk = Path(opts.ndk) if opts.ndk else None
        if not ndk and opts.sdk:
            versions = [p for p in (Path(opts.sdk) / "ndk").glob("*") if p.is_dir() and p.name.replace(".", "").isdigit()]
            ndk = max(versions, key=lambda p: tuple(map(int, p.name.split("."))), default=None)
        if not ndk:
            args.error("Set ANDROID_NDK_HOME to an Android NDK directory.")
        for rid in (opts.rids.strip(";").split(";") if opts.rids.strip(";") else ANDROID):
            triple, abi = ANDROID[rid]
            lib = build(triple, ndk.resolve())
            out = ROOT / "artifacts/android" / abi
            out.mkdir(parents=True, exist_ok=True)
            shutil.copy2(lib, out / lib.name)
    else:
        for sdk, triples in IOS.items():
            if sdk == "iphonesimulator" and os.getenv("DEVICE_ONLY") == "1":
                continue
            out = ROOT / "artifacts" / sdk
            out.mkdir(parents=True, exist_ok=True)
            libs = [build(triple) for triple in triples]
            subprocess.run(["xcrun", "lipo", "-create", *libs, "-output", out / "libstreak_dm.a"], check=True)


if __name__ == "__main__":
    main()
