"""Build, test, and publish com.identixia:face-sdk-core, face-kit, and face-ui.

    python scripts/publish.py [--registry local|github] [--offline]

The core AAR comes from the SDK release with its bundled models removed: apps bundle the models that
their config.yaml names. `local` publishes to packages/dist/maven; `github` to GitHub Packages with
IDENTIXIA_MAVEN_USER and IDENTIXIA_MAVEN_TOKEN from packages/credentials.yaml.
"""
import argparse
import os
import subprocess
import sys
import zipfile
from pathlib import Path

HERE = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(HERE.parent / "scripts"))
from credentials import apply as apply_credentials  # noqa: E402

STEP = HERE.parents[1]
VERSION = (HERE / "VERSION").read_text().strip()
_SDK_ROOT = STEP.parent / "5_release/sdk"
_SDK = _SDK_ROOT / f"identixia-facesdk-{VERSION}"
if not _SDK.is_dir():
    _found = sorted(path for path in _SDK_ROOT.glob("identixia-facesdk-*") if path.is_dir())
    _SDK = _found[0] if len(_found) == 1 else _SDK
RELEASE_AAR = _SDK / "lib/android/identixia-facesdk-android-core.aar"
CORE = HERE / "face-sdk-core/build/face-sdk-core.aar"


def gradle():
    found = list((Path.home() / ".gradle/wrapper/dists").glob("gradle-8.*-all/*/gradle-8.*/bin/gradle"))
    if os.name == "nt":
        found = [path.with_name("gradle.bat") for path in found if path.with_name("gradle.bat").is_file()] or found
    if not found:
        raise SystemExit("No Gradle 8 distribution in ~/.gradle/wrapper/dists")
    def version_key(path: Path):
        name = path.parents[1].name  # gradle-8.10.2
        return tuple(int(part) for part in name.split("-")[1].split("."))
    return str(sorted(found, key=version_key)[-1])


def strip_core():
    """The release AAR without assets/identixia (models and grant)."""
    CORE.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(RELEASE_AAR) as source, zipfile.ZipFile(CORE, "w", zipfile.ZIP_DEFLATED) as target:
        for item in source.infolist():
            if item.filename.startswith("assets/identixia"):
                continue
            target.writestr(item, source.read(item.filename))
    print(f"core {CORE.stat().st_size / 1e6:.1f} MB (release {RELEASE_AAR.stat().st_size / 1e6:.1f} MB)")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--registry", choices=["local", "github"], default="local")
    parser.add_argument("--offline", action="store_true")
    args = parser.parse_args()
    apply_credentials()
    local = HERE / "local.properties"
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT") or str(Path.home() / "Library/Android/sdk")
    sdk_path = Path(sdk)
    if not local.is_file() or not Path(local.read_text().split("=", 1)[-1].strip()).is_dir():
        local.write_text(f"sdk.dir={sdk_path.as_posix()}\n")
    strip_core()
    repository = "Local" if args.registry == "local" else "Github"
    base = [gradle(), "--console=plain", *(["--offline"] if args.offline else [])]
    subprocess.run([*base, ":face-sdk-core:publishCorePublicationToLocalRepository"], cwd=HERE, check=True)
    if args.registry != "local":
        published = subprocess.run([*base, f":face-sdk-core:publishCorePublicationTo{repository}Repository"], cwd=HERE)
        if published.returncode:
            print("face-sdk-core is already on GitHub Packages for this version; continuing")
    subprocess.run([*base, ":face-kit:testReleaseUnitTest", f":face-kit:publishReleasePublicationTo{repository}Repository",
                    f":face-ui:publishReleasePublicationTo{repository}Repository"], cwd=HERE, check=True)
    print(f"published com.identixia:face-sdk-core, face-kit, face-ui {(HERE / 'VERSION').read_text().strip()} to {args.registry}")


if __name__ == "__main__":
    main()
