#!/usr/bin/env python3
"""Patch the pinned scrcpy 5.0.1 server asset for Android 13 shell-UID capture.

The bundled scrcpy 5.0.1 server registers an AudioPolicy with route flag
ROUTE_FLAG_LOOP_BACK_RENDER (when audio_dup=true) and a matching-usage rule
that includes USAGE_VOICE_COMMUNICATION (2). On Android 13+
AudioService.isPolicyRegisterAllowed() requires the system permission
CAPTURE_VOICE_COMMUNICATION_OUTPUT for that combination. The shell uid (2000)
used by embedded Wireless ADB and Shizuku does not hold that permission, so
registerAudioPolicy() returns -1 and capture fails before any PCM frame.

This patch keeps audio_dup=true and ROUTE_FLAG_LOOP_BACK_RENDER intact, and
only replaces the USAGE_VOICE_COMMUNICATION entry in
AudioPlaybackCapture.createAudioRecord()'s matching-usage array with a
duplicate of an already present non-voice usage (USAGE_UNKNOWN, 0). Android's
AudioMixingRule.Builder de-duplicates identical usage rules, so the resulting
rule contains every original non-voice usage and never asks to capture voice
communication. Playback stays audible on the device; USAGE_MEDIA, USAGE_GAME
and the other non-voice usages remain capturable. Android 13 does not allow a
non-system shell uid to both capture USAGE_VOICE_COMMUNICATION and render it
locally through this API, so call audio of that usage is audible on the phone
but is not captured by this legacy path.

Run:
    python tools/patch_scrcpy_server.py <upstream-scrcpy-server> <output>
    python tools/patch_scrcpy_server.py --verify <patched-scrcpy-server>
"""

from __future__ import annotations

import argparse
import hashlib
import struct
import sys
import zipfile
import zlib
from pathlib import Path

DEX_NAME = "classes.dex"
ORIGINAL_ASSET_SHA256 = "764eb6f79811d5211fe9df341120882ba9994c7a61b897d7bf3fb662e53bc536"
ORIGINAL_USAGES = (4, 11, 12, 13, 16, 14, 1, 5, 10, 6, 0, 2, 3)
# 2 = AudioAttributes.USAGE_VOICE_COMMUNICATION; 0 = USAGE_UNKNOWN (already present)
VOICE_COMMUNICATION = 2
SAFE_REPLACEMENT = 0
ARRAY_PAYLOAD = struct.pack("<HHI", 0x0300, 4, len(ORIGINAL_USAGES)) + struct.pack(
    "<%di" % len(ORIGINAL_USAGES), *ORIGINAL_USAGES
)
PATCHED_USAGES = ORIGINAL_USAGES[:11] + (SAFE_REPLACEMENT,) + ORIGINAL_USAGES[12:]
PATCHED_PAYLOAD = struct.pack("<HHI", 0x0300, 4, len(PATCHED_USAGES)) + struct.pack(
    "<%di" % len(PATCHED_USAGES), *PATCHED_USAGES
)
EOCD_SIGNATURE = b"PK\x05\x06"
CD_SIGNATURE = b"PK\x01\x02"
LOCAL_SIGNATURE = b"PK\x03\x04"


def _read_zip(path: Path) -> tuple[list[zipfile.ZipInfo], dict[str, bytes]]:
    with zipfile.ZipFile(path, "r") as archive:
        if archive.testzip() is not None:
            raise SystemExit(f"{path}: zip CRC check failed")
        infos = archive.infolist()
        contents = {info.filename: archive.read(info) for info in infos}
    if DEX_NAME not in contents:
        raise SystemExit(f"{path}: missing {DEX_NAME}")
    if len(infos) != len(contents):
        raise SystemExit(f"{path}: duplicate zip entries are not allowed")
    return infos, contents


def _validate_dex_header(dex: bytes) -> None:
    if len(dex) < 112 or dex[:8] != b"dex\n035\x00":
        raise SystemExit("Unexpected dex header/magic")
    file_size = struct.unpack_from("<I", dex, 32)[0]
    if file_size != len(dex):
        raise SystemExit(f"Dex size mismatch: header={file_size} actual={len(dex)}")
    stored_checksum = struct.unpack_from("<I", dex, 8)[0]
    actual_checksum = zlib.adler32(dex[12:]) & 0xFFFFFFFF
    if stored_checksum != actual_checksum:
        raise SystemExit(
            f"Dex checksum mismatch: stored={stored_checksum:#010x} actual={actual_checksum:#010x}"
        )
    stored_signature = dex[12:32]
    actual_signature = hashlib.sha1(dex[32:]).digest()
    if stored_signature != actual_signature:
        raise SystemExit("Dex SHA-1 signature mismatch")


def _refreshed_dex(dex: bytes) -> bytes:
    mutable = bytearray(dex)
    mutable[12:32] = hashlib.sha1(mutable[32:]).digest()
    struct.pack_into("<I", mutable, 8, zlib.adler32(mutable[12:]) & 0xFFFFFFFF)
    return bytes(mutable)


def _patched_dex(dex: bytes) -> bytes:
    _validate_dex_header(dex)
    positions = []
    start = 0
    while True:
        found = dex.find(ARRAY_PAYLOAD, start)
        if found < 0:
            break
        positions.append(found)
        start = found + 1
    if positions != [0x49674]:
        raise SystemExit(f"Unexpected usage array locations: {[hex(p) for p in positions]}")
    mutable = bytearray(dex)
    mutable[positions[0] : positions[0] + len(PATCHED_PAYLOAD)] = PATCHED_PAYLOAD
    patched = _refreshed_dex(bytes(mutable))
    _validate_dex_header(patched)
    if patched.count(PATCHED_PAYLOAD) != 1 or patched.count(ARRAY_PAYLOAD) != 0:
        raise SystemExit("Patched usage array validation failed")
    return patched


def _patch_zip(original: bytes, patched_dex: bytes) -> bytes:
    """Rebuild the zip while keeping every unchanged entry's raw bytes verbatim."""
    eocd = original.rfind(EOCD_SIGNATURE)
    if eocd < 0 or eocd + 22 > len(original):
        raise SystemExit("Missing zip end-of-central-directory record")
    (disk, cd_disk, disk_entries, total_entries, cd_size, cd_offset, comment_len) = struct.unpack_from(
        "<HHHHIIH", original, eocd + 4
    )
    if disk or cd_disk or disk_entries != total_entries:
        raise SystemExit("Multi-disk zip archives are not supported")
    if total_entries == 0xFFFF or cd_offset == 0xFFFFFFFF:
        raise SystemExit("Zip64 archives are not supported")
    comment = original[eocd + 22 : eocd + 22 + comment_len]
    if eocd + 22 + comment_len != len(original):
        raise SystemExit("Unexpected trailing bytes after zip EOCD")

    records = []
    cursor = cd_offset
    for _ in range(total_entries):
        if original[cursor : cursor + 4] != CD_SIGNATURE:
            raise SystemExit("Invalid central directory signature")
        fields = struct.unpack_from("<IHHHHHHIIIHHHHHII", original, cursor)
        fn_len, ex_len, cm_len = fields[10], fields[11], fields[12]
        name_bytes = original[cursor + 46 : cursor + 46 + fn_len]
        extra = original[cursor + 46 + fn_len : cursor + 46 + fn_len + ex_len]
        entry_comment = original[cursor + 46 + fn_len + ex_len : cursor + 46 + fn_len + ex_len + cm_len]
        records.append(
            {
                "header": bytearray(original[cursor : cursor + 46]),
                "name": name_bytes.decode("utf-8"),
                "extra": extra,
                "comment": entry_comment,
            }
        )
        cursor += 46 + fn_len + ex_len + cm_len
    if cursor != cd_offset + cd_size:
        raise SystemExit("Central directory size mismatch")

    output = bytearray()
    new_central = []
    for record in records:
        header = record["header"]
        method = struct.unpack_from("<H", header, 10)[0]
        flag = struct.unpack_from("<H", header, 8)[0]
        crc = struct.unpack_from("<I", header, 16)[0]
        csize = struct.unpack_from("<I", header, 20)[0]
        usize = struct.unpack_from("<I", header, 24)[0]
        local_offset = struct.unpack_from("<I", header, 42)[0]
        if original[local_offset : local_offset + 4] != LOCAL_SIGNATURE:
            raise SystemExit("Invalid local file header signature")
        local_fn_len, local_ex_len = struct.unpack_from("<HH", original, local_offset + 26)
        if original[local_offset + 30 : local_offset + 30 + local_fn_len] != record["name"].encode("utf-8"):
            raise SystemExit("Local/central filename mismatch")
        if flag & 0x08:
            raise SystemExit("Zip data descriptors are not supported")
        data_start = local_offset + 30 + local_fn_len + local_ex_len
        compressed = original[data_start : data_start + csize]
        local_header = bytearray(original[local_offset : data_start])
        new_local_offset = len(output)

        if record["name"] == DEX_NAME:
            if method != 8:
                raise SystemExit("Bundled classes.dex must use deflate compression")
            compressor = zlib.compressobj(9, zlib.DEFLATED, -15)
            compressed = compressor.compress(patched_dex) + compressor.flush()
            crc = zlib.crc32(patched_dex) & 0xFFFFFFFF
            csize = len(compressed)
            usize = len(patched_dex)
            struct.pack_into("<I", local_header, 14, crc)
            struct.pack_into("<I", local_header, 18, csize)
            struct.pack_into("<I", local_header, 22, usize)
            struct.pack_into("<I", header, 16, crc)
            struct.pack_into("<I", header, 20, csize)
            struct.pack_into("<I", header, 24, usize)
        struct.pack_into("<I", header, 42, new_local_offset)
        output.extend(local_header)
        output.extend(compressed)
        new_central.append(bytes(header) + record["name"].encode("utf-8") + record["extra"] + record["comment"])

    new_cd_offset = len(output)
    for entry in new_central:
        output.extend(entry)
    new_cd_size = len(output) - new_cd_offset
    if new_cd_offset > 0xFFFFFFFF or new_cd_size > 0xFFFFFFFF:
        raise SystemExit("Patched zip exceeds 32-bit offsets")
    output.extend(EOCD_SIGNATURE)
    output.extend(struct.pack("<HHHHIIH", 0, 0, total_entries, total_entries, new_cd_size, new_cd_offset, len(comment)))
    output.extend(comment)
    return bytes(output)


def _verify_asset(path: Path) -> bytes:
    infos, contents = _read_zip(path)
    dex = contents[DEX_NAME]
    _validate_dex_header(dex)
    if dex.count(PATCHED_PAYLOAD) != 1:
        raise SystemExit(f"{path}: patched usage array not found exactly once")
    if dex.count(ARRAY_PAYLOAD) != 0:
        raise SystemExit(f"{path}: original voice-communication usage array is still present")
    if VOICE_COMMUNICATION in PATCHED_USAGES:
        raise SystemExit("Patched usages still include USAGE_VOICE_COMMUNICATION")
    if PATCHED_USAGES.count(SAFE_REPLACEMENT) < 2:
        raise SystemExit("Deduplicated usage replacement is missing")
    for required in (1, 5, 11, 12, 13, 14, 16):  # MEDIA, NOTIFICATION, ...
        if required not in PATCHED_USAGES:
            raise SystemExit(f"Required non-voice usage {required} was dropped")
    if b"ROUTE_FLAG_LOOP_BACK_RENDER\x00" not in dex:
        raise SystemExit("ROUTE_FLAG_LOOP_BACK_RENDER was removed")
    return dex


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--verify", metavar="PATCHED_SERVER", help="verify an already patched server asset")
    parser.add_argument("input", nargs="?", help="pinned upstream scrcpy 5.0.1 server asset")
    parser.add_argument("output", nargs="?", help="patched server asset output path")
    args = parser.parse_args(argv)

    if args.verify:
        if args.input or args.output:
            parser.error("--verify cannot be combined with input/output")
        path = Path(args.verify)
        dex = _verify_asset(path)
        print(f"verified {path}")
        print(f"asset sha256: {hashlib.sha256(path.read_bytes()).hexdigest()}")
        print(f"classes.dex sha256: {hashlib.sha256(dex).hexdigest()}")
        return 0

    if not args.input or not args.output:
        parser.error("input and output are required unless --verify is used")
    source = Path(args.input)
    destination = Path(args.output)
    original = source.read_bytes()
    source_hash = hashlib.sha256(original).hexdigest()
    if source_hash != ORIGINAL_ASSET_SHA256:
        raise SystemExit(
            f"Upstream server hash mismatch: expected {ORIGINAL_ASSET_SHA256}, got {source_hash}"
        )
    _, contents = _read_zip(source)
    patched = _patched_dex(contents[DEX_NAME])
    destination.parent.mkdir(parents=True, exist_ok=True)
    destination.write_bytes(_patch_zip(original, patched))
    verified = _verify_asset(destination)
    print(f"patched {destination}")
    print(f"asset sha256: {hashlib.sha256(destination.read_bytes()).hexdigest()}")
    print(f"classes.dex sha256: {hashlib.sha256(verified).hexdigest()}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
