#!/usr/bin/env python3
"""Build the bundled shell-UID soft-passthrough capture server asset.

Compiles tools/capture-server/com/interviewassistant/capture/SoftPassthroughServer.java
with javac (Java 8 bytecode) and d8, then writes the dex jar to
app/src/main/assets/ia-capture-server.jar.

Run:
    python tools/build_capture_server.py [--output PATH]
    python tools/build_capture_server.py --verify [PATH]
"""

from __future__ import annotations

import argparse
import hashlib
import os
import shutil
import struct
import subprocess
import sys
import tempfile
import zipfile
import zlib
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SOURCE = ROOT / "tools/capture-server/com/interviewassistant/capture/SoftPassthroughServer.java"
DEFAULT_OUTPUT = ROOT / "app/src/main/assets/ia-capture-server.jar"
REQUIRED_STRINGS = (
    "com/interviewassistant/capture/SoftPassthroughServer",
    "USAGE_VOICE_COMMUNICATION",
    "ROUTE_FLAG_LOOP_BACK",
    "ROUTE_FLAG_LOOP_BACK_RENDER",
    "MIX_ROLE_PLAYERS",
    "excludeMixRule",
    "RULE_MATCH_UID",
    "registerAudioPolicyStatic",
    "unregisterAudioPolicyAsyncStatic",
    "mix1_voice_loop_back_exclude_uid",
    "mix2_media_loop_back_render_exclude_uid",
    "watchdog_mix1_read_stall_",
    "PLAYBACK_TRACK_RELEASED",
    "ROUTE_SETTLE_BEGIN",
    "PLAYBACK_TRACK_REBUILT",
    "PLAYBACK_TRACK_REBUILD_REQUESTED",
    "playback_track_rebuild_exhausted_",
    "STATS_FINAL",
    "trackRebuilds",
    "TEST_DEAD_TRACK_INJECTED",
    "getMode",
    "VOIP_MEETING",
    "RINGTONE_YIELD",
    "CELLULAR_CALL",
    "VOIP_DEBOUNCE",
    "VOICE_DOWNLINK",
    "VOICE_CALL",
    "ERROR_DEAD_OBJECT",
    "MODE_TRANSITION",
    "modeTransitions",
    "captureMode",
    "inputSource",
    "audioMode",
    "CELLULAR_CAPTURE_UNAVAILABLE",
    "RINGTONE_YIELD audioMode=",
    "VOIP_REACTIVATED",
)


def find_sdk() -> Path:
    for key in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        value = os.environ.get(key)
        if value and Path(value).is_dir():
            return Path(value)
    local = os.environ.get("LOCALAPPDATA")
    if local:
        candidate = Path(local) / "Android" / "Sdk"
        if candidate.is_dir():
            return candidate
    raise SystemExit("Android SDK not found; set ANDROID_HOME")


def find_android_jar(sdk: Path) -> Path:
    platforms = sdk / "platforms"
    candidates = sorted(platforms.glob("android-*/android.jar"), key=lambda p: p.parent.name, reverse=True)
    if not candidates:
        raise SystemExit(f"android.jar not found under {platforms}")
    return candidates[0]


def find_d8(sdk: Path) -> Path:
    candidates = sorted((sdk / "build-tools").glob("*/d8.bat"), reverse=True)
    if not candidates:
        candidates = sorted((sdk / "build-tools").glob("*/d8"), reverse=True)
    if not candidates:
        raise SystemExit("d8 not found under build-tools")
    return candidates[0]


def sha256(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def build(output: Path) -> None:
    if not SOURCE.is_file():
        raise SystemExit(f"Missing source: {SOURCE}")
    sdk = find_sdk()
    android_jar = find_android_jar(sdk)
    d8 = find_d8(sdk)
    javac = shutil.which("javac")
    if not javac:
        raise SystemExit("javac not found on PATH")
    with tempfile.TemporaryDirectory(prefix="ia-capture-server-") as tmp:
        tmp_path = Path(tmp)
        classes = tmp_path / "classes"
        classes.mkdir()
        subprocess.run(
            [javac, "--release", "8", "-Xlint:-options", "-cp", str(android_jar), "-d", str(classes), str(SOURCE)],
            check=True,
        )
        class_files = sorted(str(p) for p in classes.rglob("*.class"))
        if not class_files:
            raise SystemExit("javac produced no class files")
        out_jar = tmp_path / "ia-capture-server.jar"
        command = [str(d8), "--lib", str(android_jar), "--output", str(out_jar), *class_files]
        if d8.suffix.lower() == ".bat":
            command = ["cmd", "/c", *command]
        subprocess.run(command, check=True)
        if not out_jar.is_file():
            raise SystemExit("d8 did not produce an output jar")
        output.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(out_jar, output)
    verify(output)
    print(f"built {output}")
    print(f"asset sha256: {sha256(output)}")


def verify(path: Path) -> None:
    if not path.is_file():
        raise SystemExit(f"Missing capture server asset: {path}")
    with zipfile.ZipFile(path, "r") as archive:
        if archive.testzip() is not None:
            raise SystemExit(f"{path}: zip CRC check failed")
        names = archive.namelist()
        if names != ["classes.dex"]:
            raise SystemExit(f"{path}: unexpected zip entries {names}")
        dex = archive.read("classes.dex")
    if len(dex) < 112 or dex[:8] != b"dex\n035\x00":
        raise SystemExit("Unexpected dex header/magic")
    file_size = struct.unpack_from("<I", dex, 32)[0]
    if file_size != len(dex):
        raise SystemExit(f"Dex size mismatch: header={file_size} actual={len(dex)}")
    stored_checksum = struct.unpack_from("<I", dex, 8)[0]
    actual_checksum = zlib.adler32(dex[12:]) & 0xFFFFFFFF
    if stored_checksum != actual_checksum:
        raise SystemExit("Dex checksum mismatch")
    if dex[12:32] != hashlib.sha1(dex[32:]).digest():
        raise SystemExit("Dex SHA-1 signature mismatch")
    for required in REQUIRED_STRINGS:
        if required.encode("utf-8") not in dex:
            raise SystemExit(f"Required string missing from dex: {required}")
    for forbidden in ("com/genymobile/scrcpy/Server", "requestAudioFocus", "setMode", "setSpeakerphoneOn", "setCommunicationDevice", "startBluetoothSco", "setBluetoothScoOn"):
        if forbidden.encode("utf-8") in dex:
            raise SystemExit(f"Forbidden symbol found in dex: {forbidden}")
    print(f"verified {path}")
    print(f"asset sha256: {sha256(path)}")
    print(f"classes.dex sha256: {hashlib.sha256(dex).hexdigest()}")


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--verify", action="store_true", help="verify an existing asset without rebuilding")
    parser.add_argument("--output", default=str(DEFAULT_OUTPUT), help="output jar path")
    args = parser.parse_args(argv)
    output = Path(args.output)
    if args.verify:
        verify(output)
    else:
        build(output)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
