#!/usr/bin/env python3
"""Prepare and package the pinned Wuling/PATEO vendor SDK for the Gradle build.

The vendor SDK is the difference between the pinned source APK and the new host
application.  ``prepare`` extracts it once into an AGP-consumable directory;
``package`` appends its prebuilt DEX to an AGP-produced APK, strips stale
signatures, aligns, signs with the local debug key and verifies the result.

This tool intentionally never compiles host application sources.  AGP owns the
manifest, resource linking and app DEX; Apktool is used only while preparing
the vendor payload, never while packaging the final APK.

Usage:
    python3 tools/vendor_sdk.py prepare --output DIR --apk APK \
        --android-sdk SDK --java-home JDK
    python3 tools/vendor_sdk.py package --prepared DIR --input AGP.apk \
        --output FINAL.apk --android-sdk SDK --java-home JDK \
        --keystore tools/debug.keystore
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import shutil
import struct
import subprocess
import sys
import tempfile
import urllib.request
import zipfile
from pathlib import Path
from typing import Iterable

ROOT = Path(__file__).resolve().parents[1]
TOOLS = ROOT / "tools"
CACHE = TOOLS / "cache"
DEFAULT_APK = ROOT / "mywuling_original.apk"
DEFAULT_KEYSTORE = TOOLS / "debug.keystore"

APP_PACKAGE = "dev.wuling.essentials"
SOURCE_PACKAGE = "com.yonyou.cip.sgmw"
HOST_PREFIX = "com.yonyou.cip.sgmw"
HOST_DESCRIPTOR_PREFIX = "Lcom/yonyou/cip/sgmw/"
KOTLIN_DESCRIPTOR_PREFIX = "Lkotlin/"
EXPECTED_MIN_SDK = "24"
EXPECTED_TARGET_SDK = "33"
EXPECTED_LAUNCHER = "dev.wuling.essentials.MainActivity"
INPUT_SHA256 = "132c0e5069facec7f7e34008b71ffcaffadd95a3ecd49f92a3e5ecf99c643fc3"
LOCKED_APK_HELP = (
    f"Place the locked My WULING+ 3.1.4 APK (package {SOURCE_PACKAGE}) at "
    f"'{DEFAULT_APK.name}' at the repository root (or pass -Pwuling.sourceApk=/path/to/apk).\n"
    f"Required SHA-256: {INPUT_SHA256}\n"
    "IMPORTANT: Version 3.1.4 is strictly locked — newer versions of My WULING+ are "
    "currently broken/incompatible with the vendor extractor and runtime hooks.\n"
    "To run unit tests without the proprietary APK (for CI or host-only work), run:\n"
    "  ./gradlew :app:testDebugUnitTest -Pwuling.noVendorSdk=true"
)

KEY_ALIAS = "wuling-debug"
STORE_PASS = "android"

PREPARE_SCHEMA = "wuling-vendor-sdk/1"
PACKAGE_SCHEMA = "wuling-essentials-package/1"

# Tools are pinned exactly as the legacy build pinned them.  They are read from
# tools/cache; the download is only a first-run bootstrap.
PINNED = {
    "apktool_2.11.1.jar": (
        "https://github.com/iBotPeaches/Apktool/releases/download/v2.11.1/apktool_2.11.1.jar",
        "56d59c524fc764263ba8d345754d8daf55b1887818b15cd3b594f555d249e2db",
    ),
    "dexlib2-2.5.2.jar": (
        "https://repo1.maven.org/maven2/org/smali/dexlib2/2.5.2/dexlib2-2.5.2.jar",
        "5a5c8982d8bd7d6e3bb1a0713049e3c78b719ec32b20f6b619885cec30a0dd61",
    ),
    "util-2.5.2.jar": (
        "https://repo1.maven.org/maven2/org/smali/util/2.5.2/util-2.5.2.jar",
        "4f580a9cff3ebb83cb3fd20bec88e37e4f183796ca652732992611620282daea",
    ),
    "guava-31.1-jre.jar": (
        "https://repo1.maven.org/maven2/com/google/guava/guava/31.1-jre/guava-31.1-jre.jar",
        "a42edc9cab792e39fe39bb94f3fca655ed157ff87a8af78e1d6ba5b07c4a00ab",
    ),
    "jsr305-3.0.2.jar": (
        "https://repo1.maven.org/maven2/com/google/code/findbugs/jsr305/3.0.2/jsr305-3.0.2.jar",
        "766ad2a0783f2687962c8ad74ceecc38a28b9f72a2d085ee438b7813e928d0c7",
    ),
}
DEXLIB_JARS = (
    "dexlib2-2.5.2.jar",
    "util-2.5.2.jar",
    "guava-31.1-jre.jar",
    "jsr305-3.0.2.jar",
)
RESOURCE_ENTRY_RE = re.compile(r"^[A-Za-z0-9_][A-Za-z0-9_.]*$")
DEX_NAME_RE = re.compile(r"^classes(\d*)\.dex$")
SIGNATURE_RE = re.compile(r"^META-INF/(?:MANIFEST\.MF|[^/]+\.(?:SF|RSA|DSA|EC|SIG))$", re.IGNORECASE)


class VendorSdkError(RuntimeError):
    pass


def log(message: str) -> None:
    print(f"[vendor-sdk] {message}", flush=True)


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def sha256_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def display_path(path: Path) -> str:
    """Prefer a repository-relative path so generated reports stay relocatable."""
    try:
        return path.resolve().relative_to(ROOT).as_posix()
    except ValueError:
        return path.name


def run(command: list[object], *, cwd: Path | None = None, env: dict[str, str] | None = None,
        label: str | None = None) -> str:
    parts = [str(part) for part in command]
    shown = label or " ".join(parts[:6])
    if label is None and len(parts) > 6:
        shown += " ..."
    log(shown)
    try:
        completed = subprocess.run(
            parts,
            cwd=str(cwd) if cwd else None,
            env=env,
            text=True,
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
            check=False,
        )
    except FileNotFoundError as error:
        raise VendorSdkError(f"missing executable {parts[0]}: {error}") from error
    output = completed.stdout or ""
    if completed.returncode != 0:
        if output:
            print(output, file=sys.stderr)
        raise VendorSdkError(f"command failed ({completed.returncode}): {shown}")
    return output


def which(program: str) -> Path | None:
    found = shutil.which(program)
    return Path(found) if found else None


def ensure_artifact(name: str, offline: bool) -> Path:
    url, expected = PINNED[name]
    path = CACHE / name
    if path.is_file():
        actual = sha256_file(path)
        if actual == expected:
            return path
        log(f"cached {name} digest mismatch; expected {expected}, got {actual}")
    if offline:
        raise VendorSdkError(f"missing or invalid pinned artifact {name}; run once without --offline")
    CACHE.mkdir(parents=True, exist_ok=True)
    partial = path.with_suffix(path.suffix + ".part")
    log(f"downloading {name}")
    request = urllib.request.Request(url, headers={"User-Agent": "wuling-vendor-sdk/1"})
    try:
        with urllib.request.urlopen(request, timeout=180) as response, partial.open("wb") as handle:
            shutil.copyfileobj(response, handle)
    except Exception as error:
        partial.unlink(missing_ok=True)
        raise VendorSdkError(f"could not download {name}: {error}") from error
    actual = sha256_file(partial)
    if actual != expected:
        partial.unlink(missing_ok=True)
        raise VendorSdkError(f"downloaded {name} digest mismatch: {actual} != {expected}")
    os.replace(partial, path)
    return path


def require_dir(path: Path, label: str) -> Path:
    if not path.is_dir():
        raise VendorSdkError(f"{label} not found: {path}")
    return path


def require_file(path: Path, label: str) -> Path:
    if not path.is_file():
        raise VendorSdkError(f"{label} not found: {path}")
    return path


def find_java_home(value: str) -> Path:
    java_home = Path(value).expanduser().resolve()
    if not (java_home / "bin" / "java").is_file() or not (java_home / "bin" / "javac").is_file():
        raise VendorSdkError(f"invalid --java-home (java/javac missing): {java_home}")
    return java_home


def java_env(java_home: Path, build_tools: Path) -> dict[str, str]:
    env = os.environ.copy()
    env["JAVA_HOME"] = str(java_home)
    env["PATH"] = os.pathsep.join([str(java_home / "bin"), str(build_tools), env.get("PATH", "")])
    return env


def find_build_tools(sdk: Path, required: Iterable[str]) -> Path:
    require_dir(sdk, "Android SDK")
    required = tuple(required)
    candidates = []
    for candidate in (sdk / "build-tools").glob("*"):
        if candidate.is_dir() and all((candidate / name).is_file() for name in required):
            candidates.append(candidate)
    if not candidates:
        raise VendorSdkError(f"no build-tools under {sdk / 'build-tools'} providing {required}")
    candidates.sort(key=lambda path: tuple(int(part) for part in re.findall(r"\d+", path.name)))
    preferred = next((path for path in candidates if path.name == "36.0.0"), candidates[-1])
    return preferred


def find_android_jar(sdk: Path) -> Path:
    preferred = sdk / "platforms" / "android-33" / "android.jar"
    if preferred.is_file():
        return preferred
    platforms = [p for p in (sdk / "platforms").glob("android-*") if (p / "android.jar").is_file()]
    if not platforms:
        raise VendorSdkError(f"no android.jar under {sdk / 'platforms'}")
    platforms.sort(key=lambda path: tuple(int(part) for part in re.findall(r"\d+", path.name)))
    return platforms[-1] / "android.jar"


def java_home_bin(java_home: Path, name: str) -> Path:
    candidate = java_home / "bin" / name
    if candidate.is_file():
        return candidate
    found = which(name)
    if not found:
        raise VendorSdkError(f"required JDK tool missing: {name}")
    return found


def dex_sort_key(path_or_name: Path | str) -> int:
    name = path_or_name.name if isinstance(path_or_name, Path) else path_or_name
    match = DEX_NAME_RE.fullmatch(name)
    if not match:
        return 0
    return int(match.group(1)) if match.group(1) else 1


def dex_version_bytes(data: bytes, label: str) -> int:
    if len(data) < 8 or data[:4] != b"dex\n":
        raise VendorSdkError(f"invalid dex header: {label}")
    try:
        return int(data[4:7].decode("ascii"))
    except ValueError as error:
        raise VendorSdkError(f"invalid dex version in {label}") from error


def dex_version(path: Path) -> int:
    return dex_version_bytes(path.read_bytes()[:8], str(path))


def parse_dex_classes(data: bytes, label: str) -> list[str]:
    """Return class descriptors from a standard .dex file.

    Only the fixed header, string_ids, type_ids and class_defs tables are read;
    no bytecode is executed or decompiled.
    """
    version = dex_version_bytes(data, label)
    if version > 37:
        raise VendorSdkError(
            f"{label} is dex 0{version}, above API 24's dex 037; minSdk 24 would be inaccurate"
        )
    if len(data) < 0x70:
        raise VendorSdkError(f"truncated dex header: {label}")
    string_ids_size, string_ids_off = struct.unpack_from("<II", data, 0x38)
    type_ids_size, type_ids_off = struct.unpack_from("<II", data, 0x40)
    class_defs_size = struct.unpack_from("<I", data, 0x60)[0]
    class_defs_off = struct.unpack_from("<I", data, 0x64)[0]
    for offset, size, count, name in (
        (string_ids_off, 4, string_ids_size, "string_ids"),
        (type_ids_off, 4, type_ids_size, "type_ids"),
        (class_defs_off, 32, class_defs_size, "class_defs"),
    ):
        if count and (offset < 0x70 or offset + size * count > len(data)):
            raise VendorSdkError(f"{label} has an invalid {name} table")
    classes: list[str] = []
    for index in range(class_defs_size):
        class_idx = struct.unpack_from("<I", data, class_defs_off + index * 32)[0]
        if class_idx >= type_ids_size:
            raise VendorSdkError(f"{label} class_def {index} has an invalid type index")
        descriptor_idx = struct.unpack_from("<I", data, type_ids_off + class_idx * 4)[0]
        if descriptor_idx >= string_ids_size:
            raise VendorSdkError(f"{label} type {class_idx} has an invalid string index")
        string_off = struct.unpack_from("<I", data, string_ids_off + descriptor_idx * 4)[0]
        if string_off >= len(data):
            raise VendorSdkError(f"{label} string {descriptor_idx} points outside the file")
        # string_data_item begins with a ULEB128 UTF-16 length, not the
        # descriptor itself. Including it defeats package-prefix checks.
        for byte_index in range(5):
            if string_off >= len(data):
                raise VendorSdkError(f"{label} has a truncated string length")
            length_byte = data[string_off]
            string_off += 1
            if byte_index == 4 and length_byte > 0x0f:
                raise VendorSdkError(f"{label} has an invalid string length")
            if length_byte < 0x80:
                break
        else:
            raise VendorSdkError(f"{label} has an invalid string length")
        # Class descriptors are NUL-terminated modified UTF-8.  NUL bytes are
        # encoded as C0 80, so a raw NUL is always the terminator.
        end = data.find(b"\x00", string_off)
        if end < 0:
            raise VendorSdkError(f"{label} string {descriptor_idx} is not terminated")
        raw = data[string_off:end]
        try:
            descriptor = raw.decode("utf-8")
        except UnicodeDecodeError:
            # A non-ASCII descriptor cannot match the prefixes used for the
            # host/Kotlin checks; keep a lossless escaped form for reporting.
            descriptor = raw.decode("utf-8", "backslashreplace")
        classes.append(descriptor)
    return classes


def dex_entries(archive: zipfile.ZipFile) -> list[zipfile.ZipInfo]:
    entries = []
    for info in archive.infolist():
        if DEX_NAME_RE.fullmatch(info.filename):
            entries.append(info)
    entries.sort(key=lambda info: dex_sort_key(info.filename))
    return entries


def read_resource_map(aapt2: Path, apk: Path) -> tuple[dict[str, str], str | None]:
    output = run([aapt2, "dump", "resources", apk], label=f"aapt2 dump resources {apk.name}")
    package_match = re.search(r"^Package name=([^\s]+)", output, re.MULTILINE)
    result: dict[str, str] = {}
    for line in output.splitlines():
        match = re.match(r"\s*resource (0x[0-9a-fA-F]+) ([^/\s]+)/(\S+)(?:\s+.*)?$", line)
        if not match:
            continue
        resource_id = match.group(1).lower()
        name = f"{match.group(2)}/{match.group(3)}"
        previous = result.get(resource_id)
        if previous is not None and previous != name:
            raise VendorSdkError(
                f"{apk.name} maps resource {resource_id} to both {previous} and {name}"
            )
        result[resource_id] = name
    if not result:
        raise VendorSdkError(f"aapt2 returned no resources for {apk}")
    return result, package_match.group(1) if package_match else None


def resource_digest(resources: dict[str, str]) -> str:
    material = "\n".join(f"{key}={resources[key]}" for key in sorted(resources))
    return hashlib.sha256(material.encode("utf-8")).hexdigest()


def file_map_digest(files: dict[str, str]) -> str:
    material = "\n".join(f"{key}={files[key]}" for key in sorted(files))
    return hashlib.sha256(material.encode("utf-8")).hexdigest()


def tree_digest(root: Path) -> tuple[str, int]:
    digest = hashlib.sha256()
    files: list[Path] = []
    if root.is_dir():
        files = sorted(path for path in root.rglob("*") if path.is_file())
    for path in files:
        digest.update(path.relative_to(root).as_posix().encode("utf-8"))
        digest.update(b"\0")
        digest.update(sha256_file(path).encode("ascii"))
        digest.update(b"\n")
    return digest.hexdigest(), len(files)


def write_json(path: Path, payload: dict) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    temporary = path.with_suffix(path.suffix + ".part")
    temporary.write_text(json.dumps(payload, indent=2, sort_keys=True) + "\n", encoding="utf-8")
    os.replace(temporary, path)


def signature_entry(name: str) -> bool:
    return bool(SIGNATURE_RE.fullmatch(name))


def service_provider_entry(name: str) -> bool:
    return name.startswith("META-INF/services/") and len(name) > len("META-INF/services/")


def kotlin_or_androidx_metadata(name: str) -> bool:
    return (name.startswith("kotlin/") and name.endswith(".kotlin_builtins")) or (
        name.startswith("META-INF/")
        and (name.endswith(".version") or name.endswith(".kotlin_module"))
    )


def merge_service_file(name: str, existing: bytes, vendor: bytes) -> bytes:
    """Union service-provider lines so AGP and vendor providers both survive."""
    lines: list[str] = []
    seen: set[str] = set()
    for source, label in ((existing, "AGP"), (vendor, "vendor")):
        try:
            text = source.decode("utf-8")
        except UnicodeDecodeError as error:
            raise VendorSdkError(f"{name} ({label}) is not UTF-8; refusing to merge") from error
        for line in text.splitlines():
            if line not in seen and line.strip():
                seen.add(line)
                lines.append(line)
    if not lines:
        raise VendorSdkError(f"{name} has no service-provider entries to merge")
    return ("\n".join(lines) + "\n").encode("utf-8")


def split_resource_filename(name: str) -> tuple[str, str]:
    if name.endswith(".9.png"):
        return name[:-6], ".9.png"
    dot = name.rfind(".")
    if dot > 0:
        return name[:dot], name[dot:]
    return name, ""


def resource_type_for_dir(dirname: str) -> str:
    return dirname.split("-", 1)[0]


def sanitize_resources(res_dir: Path, original_map: dict[str, str]) -> list[dict]:
    """Rename file-based entries aapt2 cannot compile and update references.

    Historical aapt builds accepted '$' in generated drawable names; modern
    aapt2 rejects them.  The numeric resource ID is what retained vendor code
    uses, so a deterministic rename preserves behavior while making the
    resources linkable by AGP.  Only names that fail aapt2's entry grammar are
    touched.
    """
    renames: list[dict] = []
    rename_by_key: dict[tuple[str, str], str] = {}
    existing: set[tuple[str, str]] = set()
    candidates: list[tuple[Path, str, str, str]] = []

    for path in sorted(res_dir.rglob("*")):
        if not path.is_file():
            continue
        if len(path.relative_to(res_dir).parts) != 2:
            raise VendorSdkError(f"unexpected nested resource path: {path}")
        parent = path.parent.name
        resource_type = resource_type_for_dir(parent)
        if parent.startswith("values"):
            continue
        entry, suffix = split_resource_filename(path.name)
        if path.name.startswith("."):
            path.unlink()
            renames.append({"type": resource_type, "from": path.name, "to": None,
                            "action": "ignored-dotfile"})
            continue
        existing.add((resource_type, entry))
        if RESOURCE_ENTRY_RE.fullmatch(entry):
            continue
        new_entry = re.sub(r"[^A-Za-z0-9_.]", "_", entry)
        if not new_entry:
            new_entry = "_resource"
        if not new_entry[0].isalpha() and new_entry[0] != "_":
            new_entry = "_" + new_entry
        if not RESOURCE_ENTRY_RE.fullmatch(new_entry):
            raise VendorSdkError(f"cannot sanitize resource name {resource_type}/{entry}")
        candidates.append((path, resource_type, entry, suffix))
        rename_by_key[(resource_type, entry)] = new_entry

    if len(set(rename_by_key)) != len(rename_by_key):
        raise VendorSdkError("duplicate resource rename candidate")

    for path, resource_type, entry, suffix in candidates:
        new_entry = rename_by_key[(resource_type, entry)]
        unique = new_entry
        counter = 2
        while (resource_type, unique) in existing and unique != entry:
            unique = f"{new_entry}_{counter}"
            counter += 1
        if (resource_type, unique) in existing and unique != entry:
            raise VendorSdkError(f"could not find a unique name for {resource_type}/{entry}")
        target = path.with_name(unique + suffix)
        if target.exists() and target != path:
            raise VendorSdkError(f"rename target already exists: {target}")
        path.rename(target)
        rename_by_key[(resource_type, entry)] = unique
        existing.discard((resource_type, entry))
        existing.add((resource_type, unique))
        renames.append({
            "type": resource_type,
            "from": entry,
            "to": unique,
            "id": next((rid for rid, name in original_map.items()
                        if name == f"{resource_type}/{entry}"), None),
            "action": "renamed-for-aapt2",
        })

    # Update @type/name references and <public> declarations.  The mapping is
    # exact (old name + type), so format specifiers such as %1$s are untouched.
    for path in sorted(res_dir.rglob("*.xml")):
        try:
            text = path.read_text(encoding="utf-8")
        except UnicodeDecodeError:
            continue
        original = text
        for (resource_type, old), new in sorted(rename_by_key.items()):
            reference = re.compile(
                r"(@\+?(?:[A-Za-z0-9_.]+:)?)" + re.escape(resource_type)
                + r"/" + re.escape(old) + r"(?![A-Za-z0-9_.\-$])"
            )
            text = reference.sub(
                lambda match, t=resource_type, n=new: match.group(1) + t + "/" + n, text
            )
            public = re.compile(
                r"(<public\b[^>]*\btype=\"" + re.escape(resource_type)
                + r"\"[^>]*\bname=\")" + re.escape(old) + r"(\")"
            )
            text = public.sub(lambda match, n=new: match.group(1) + n + match.group(2), text)
        if text != original:
            path.write_text(text, encoding="utf-8")

    # Prove no old file-name entry remains referenced.
    unresolved: list[str] = []
    for (resource_type, old) in rename_by_key:
        needle = f"@"
        pattern = re.compile(
            re.escape(needle) + r"[^\s\"'>]*" + re.escape(resource_type) + "/"
            + re.escape(old) + r"(?![A-Za-z0-9_.\-$])"
        )
        for path in sorted(res_dir.rglob("*.xml")):
            try:
                text = path.read_text(encoding="utf-8")
            except UnicodeDecodeError:
                continue
            if pattern.search(text):
                unresolved.append(f"{path.relative_to(res_dir).as_posix()}: @{resource_type}/{old}")
    if unresolved:
        raise VendorSdkError("unresolved resource references after rename:\n  " + "\n  ".join(unresolved[:20]))

    return renames


def sanitized_resource_map(original_map: dict[str, str], renames: list[dict]) -> dict[str, str]:
    mapping = {
        (item["type"], item["from"]): item["to"]
        for item in renames
        if item.get("to") and item["type"] and item["from"]
    }
    result: dict[str, str] = {}
    for resource_id, name in original_map.items():
        if "/" not in name:
            raise VendorSdkError(f"invalid resource name {name!r}")
        resource_type, entry = name.split("/", 1)
        result[resource_id] = f"{resource_type}/{mapping.get((resource_type, entry), entry)}"
    return result


def write_stable_ids(path: Path, resources: dict[str, str]) -> str:
    lines = [
        f"{APP_PACKAGE}:{resources[resource_id]} = {resource_id}"
        for resource_id in sorted(resources)
    ]
    path.write_text("\n".join(lines) + "\n", encoding="utf-8")
    return sha256_file(path)


def link_resource_check(aapt2: Path, build_tools: Path, android_jar: Path, res_dir: Path,
                        stable_ids: Path, work: Path) -> dict[str, str]:
    """Compile and link the prepared resources with the real aapt2.

    This is the same compile/link contract AGP will use, so failures are
    reported before Gradle runs and stable IDs are proven to round-trip.
    """
    compiled = work / "compiled-resources.zip"
    check_apk = work / "resource-check.apk"
    manifest = work / "resource-check-manifest.xml"
    manifest.write_text(
        '<?xml version="1.0" encoding="utf-8"?>\n'
        '<manifest xmlns:android="http://schemas.android.com/apk/res/android" '
        f'package="{APP_PACKAGE}">\n'
        f'  <uses-sdk android:minSdkVersion="{EXPECTED_MIN_SDK}" '
        f'android:targetSdkVersion="{EXPECTED_TARGET_SDK}" />\n'
        '  <application />\n'
        '</manifest>\n',
        encoding="utf-8",
    )
    run([aapt2, "compile", "--dir", res_dir, "-o", compiled],
        label="aapt2 compile prepared resources")
    run([
        aapt2, "link", "-o", check_apk, "--manifest", manifest,
        "-I", android_jar, "--stable-ids", stable_ids,
        "--min-sdk-version", EXPECTED_MIN_SDK, "--target-sdk-version", EXPECTED_TARGET_SDK,
        compiled,
    ], label="aapt2 link prepared resources with stable IDs")
    check_map, package = read_resource_map(aapt2, check_apk)
    if package != APP_PACKAGE:
        raise VendorSdkError(f"resource check linked package {package!r}, expected {APP_PACKAGE}")
    return check_map


def copy_zip_prefix(apk: Path, prefix: str, destination: Path) -> dict[str, str]:
    files: dict[str, str] = {}
    destination.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(apk) as archive:
        for info in archive.infolist():
            if info.is_dir() or not info.filename.startswith(prefix):
                continue
            relative = info.filename[len(prefix):]
            if not relative:
                continue
            target = destination / relative
            target.parent.mkdir(parents=True, exist_ok=True)
            data = archive.read(info)
            target.write_bytes(data)
            files[info.filename] = sha256_bytes(data)
    return files


def copy_prepared_root(decoded: Path) -> dict[str, str]:
    files: dict[str, str] = {}
    source = decoded / "unknown"
    if not source.is_dir():
        return files
    for path in sorted(source.rglob("*")):
        if not path.is_file():
            continue
        name = path.relative_to(source).as_posix()
        if signature_entry(name) or name.startswith("original/"):
            continue
        target = decoded / "prepared-root" / name
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(path, target)
        files[name] = sha256_file(target)
    return files


def verify_files_against_zip(apk: Path, expected: dict[str, str], label: str) -> None:
    missing: list[str] = []
    changed: list[str] = []
    with zipfile.ZipFile(apk) as archive:
        names = set(archive.namelist())
        for name, digest in expected.items():
            if name not in names:
                missing.append(name)
                continue
            if sha256_bytes(archive.read(name)) != digest:
                changed.append(name)
    if missing or changed:
        detail = []
        if missing:
            detail.append(f"missing={len(missing)} {missing[:5]}")
        if changed:
            detail.append(f"changed={len(changed)} {changed[:5]}")
        raise VendorSdkError(f"{label} mismatch: " + ", ".join(detail))


def verify_tree_against_report(root: Path, expected: dict[str, str], prefix: str, label: str) -> None:
    missing: list[str] = []
    changed: list[str] = []
    for name, digest in expected.items():
        relative = name[len(prefix):] if prefix and name.startswith(prefix) else name
        path = root / relative
        if not path.is_file():
            missing.append(name)
        elif sha256_file(path) != digest:
            changed.append(name)
    if missing or changed:
        detail = []
        if missing:
            detail.append(f"missing={len(missing)} {missing[:5]}")
        if changed:
            detail.append(f"changed={len(changed)} {changed[:5]}")
        raise VendorSdkError(f"prepared {label} mismatch: " + ", ".join(detail))


def compile_extractor(java_home: Path, build_tools: Path, classpath: list[Path], work: Path) -> Path:
    output = work / "dexextract-classes"
    output.mkdir(parents=True)
    run([
        java_home_bin(java_home, "javac"), "-source", "8", "-target", "8", "-Xlint:-options",
        "-cp", os.pathsep.join(str(path) for path in classpath),
        "-d", output, TOOLS / "java" / "DexExtract.java",
    ], env=java_env(java_home, build_tools), label="javac DexExtract")
    return output


def extract_original_dex(apk: Path, destination: Path) -> list[Path]:
    destination.mkdir(parents=True)
    with zipfile.ZipFile(apk) as archive:
        entries = dex_entries(archive)
        if not entries:
            raise VendorSdkError("input APK has no classes*.dex")
        for info in entries:
            (destination / info.filename).write_bytes(archive.read(info))
    return sorted(destination.glob("classes*.dex"), key=dex_sort_key)


def filter_dex(extractor_classes: Path, dexlib_jars: list[Path], original_dir: Path,
               output_dir: Path, env: dict[str, str], java_home: Path, work: Path) -> tuple[list[dict], dict, dict]:
    output_dir.mkdir(parents=True)
    report = work / "dex-extraction.tsv"
    output = run(
        [java_home_bin(java_home, "java"), "-Xmx4g", "-cp",
         os.pathsep.join([str(extractor_classes)] + [str(path) for path in dexlib_jars]),
         "DexExtract", original_dir, output_dir, report],
        env=env,
        label="DexExtract (host/old-Kotlin filter)",
    )
    records: list[dict] = []
    total: dict[str, int] = {}
    for line in report.read_text(encoding="utf-8").splitlines()[1:]:
        fields = line.split("\t")
        if fields[0] == "TOTAL":
            total = {
                "input_classes": int(fields[1]),
                "kept_classes": int(fields[2]),
                "removed_host_classes": int(fields[3]),
                "removed_kotlin_classes": int(fields[4]),
            }
            continue
        records.append({
            "input": fields[0],
            "input_classes": int(fields[1]),
            "kept_classes": int(fields[2]),
            "removed_host_classes": int(fields[3]),
            "removed_kotlin_classes": int(fields[4]),
            "dex_version": f"0{fields[5]}",
            "output": fields[6],
            "output_sha256": sha256_file(output_dir / fields[6]),
        })
    if not total:
        raise VendorSdkError("DexExtract did not return a total record")
    transforms: dict[str, int] = {}
    match = re.search(r"^TRANSFORMS\s+(.+)$", output, re.MULTILINE)
    if match:
        for item in match.group(1).split():
            if "=" in item:
                key, value = item.split("=", 1)
                try:
                    transforms[key] = int(value)
                except ValueError:
                    transforms[key] = value  # type: ignore[assignment]
    return records, total, transforms


def prepared_dex_info(dex_dir: Path) -> list[dict]:
    result = []
    for path in sorted(dex_dir.glob("classes*.dex"), key=dex_sort_key):
        data = path.read_bytes()
        classes = parse_dex_classes(data, str(path))
        result.append({
            "name": path.name,
            "sha256": sha256_bytes(data),
            "dex_version": f"0{dex_version_bytes(data, str(path))}",
            "classes": len(classes),
        })
    if not result:
        raise VendorSdkError(f"no prepared dex files in {dex_dir}")
    return result


def verify_no_vendor_forbidden(dex_dir: Path) -> dict:
    host = 0
    kotlin = 0
    total = 0
    for path in sorted(dex_dir.glob("classes*.dex"), key=dex_sort_key):
        for descriptor in parse_dex_classes(path.read_bytes(), str(path)):
            total += 1
            if descriptor.startswith(HOST_DESCRIPTOR_PREFIX):
                host += 1
            if descriptor.startswith(KOTLIN_DESCRIPTOR_PREFIX):
                kotlin += 1
    if host or kotlin:
        raise VendorSdkError(
            f"prepared vendor dex still contains {host} host and {kotlin} Kotlin classes"
        )
    return {"classes": total, "host_classes": 0, "kotlin_classes": 0}


def verify_source_apk(apk: Path) -> str:
    if not apk.is_file():
        raise VendorSdkError(f"source APK not found: {apk}\n\n{LOCKED_APK_HELP}")
    actual = sha256_file(apk)
    if actual != INPUT_SHA256:
        raise VendorSdkError(
            f"source APK SHA-256 mismatch for {apk.name}: {actual}\n"
            f"Expected locked My WULING+ 3.1.4 SHA-256: {INPUT_SHA256}\n"
            "My WULING+ 3.1.4 is strictly locked because newer versions are broken/incompatible."
        )
    return actual


def command_prepare(args: argparse.Namespace) -> int:
    apk = Path(args.apk).expanduser().resolve()
    actual = verify_source_apk(apk)
    output = Path(args.output).expanduser().resolve()
    java_home = find_java_home(args.java_home)
    sdk = require_dir(Path(args.android_sdk).expanduser().resolve(), "Android SDK")
    build_tools = find_build_tools(sdk, ("aapt2",))
    aapt2 = build_tools / "aapt2"
    android_jar = find_android_jar(sdk)
    env = java_env(java_home, build_tools)
    java_version_output = run(
        [java_home_bin(java_home, "java"), "-version"], env=env, label="java -version"
    ).strip().splitlines()
    java_version = java_version_output[0] if java_version_output else "unknown"

    apktool = ensure_artifact("apktool_2.11.1.jar", args.offline)
    jars = [ensure_artifact(name, args.offline) for name in DEXLIB_JARS]

    staging = output.with_name(output.name + ".tmp")
    if staging.exists():
        shutil.rmtree(staging)
    staging.mkdir(parents=True)
    work = Path(tempfile.mkdtemp(prefix=".vendor-sdk-prepare-", dir=staging.parent))
    try:
        original_map, source_package = read_resource_map(aapt2, apk)
        if source_package != SOURCE_PACKAGE:
            raise VendorSdkError(
                f"source resource package is {source_package!r}, expected {SOURCE_PACKAGE}"
            )
        log(f"source APK sha256={actual}; resources={len(original_map)}")

        decoded = work / "decoded"
        run([
            java_home_bin(java_home, "java"), "-Xmx4g", "-jar", apktool, "d", "-s", "-f",
            "-o", decoded, apk,
        ], env=env, label=f"apktool decode resources {apk.name}")
        for old_dex in decoded.glob("classes*.dex"):
            old_dex.unlink()

        # AGP source directories.
        res_dir = staging / "res"
        shutil.copytree(decoded / "res", res_dir)
        renames = sanitize_resources(res_dir, original_map)
        resources = sanitized_resource_map(original_map, renames)

        assets_dir = staging / "assets"
        asset_files = copy_zip_prefix(apk, "assets/", assets_dir)
        assets_dir.mkdir(parents=True, exist_ok=True)

        jni_dir = staging / "jniLibs"
        lib_files = copy_zip_prefix(apk, "lib/", jni_dir)
        jni_dir.mkdir(parents=True, exist_ok=True)
        # copy_zip_prefix strips the 'lib/' prefix into jniLibs, but report
        # keys remain APK-relative (lib/<abi>/<name>) for package verification.

        root_files = copy_prepared_root(decoded)
        root_dir = staging / "root"
        if root_dir.exists():
            shutil.rmtree(root_dir)
        prepared_root_source = decoded / "prepared-root"
        if prepared_root_source.is_dir():
            shutil.copytree(prepared_root_source, root_dir)
        else:
            root_dir.mkdir()
        verify_files_against_zip(apk, root_files, "root extras")

        stable_ids = staging / "stable-ids.txt"
        stable_sha = write_stable_ids(stable_ids, resources)
        res_digest, res_count = tree_digest(res_dir)
        if res_count == 0:
            raise VendorSdkError("prepared resource directory is empty")

        log("validating prepared resources with aapt2 link")
        check_map = link_resource_check(aapt2, build_tools, android_jar, res_dir, stable_ids, work)
        missing = sorted(set(resources) - set(check_map))
        extra = sorted(set(check_map) - set(resources))
        changed = sorted(rid for rid in resources if check_map.get(rid) != resources[rid])
        if missing or extra or changed:
            raise VendorSdkError(
                "prepared resource IDs are not stable: "
                f"missing={missing[:5]}, extra={extra[:5]}, "
                f"changed={[(rid, resources[rid], check_map.get(rid)) for rid in changed[:5]]}"
            )

        original_dir = work / "original-dex"
        original_dex = extract_original_dex(apk, original_dir)
        extractor_classes = compile_extractor(java_home, build_tools, jars, work)
        sdk_dex_dir = work / "sdk-dex"
        dex_records, dex_totals, transforms = filter_dex(
            extractor_classes, jars, original_dir, sdk_dex_dir, env, java_home, work
        )
        prepared_dex_dir = staging / "dex"
        prepared_dex_dir.mkdir()
        for path in sorted(sdk_dex_dir.glob("classes*.dex"), key=dex_sort_key):
            shutil.copy2(path, prepared_dex_dir / path.name)
        dex_info = prepared_dex_info(prepared_dex_dir)
        vendor_class_check = verify_no_vendor_forbidden(prepared_dex_dir)

        report = {
            "schema": PREPARE_SCHEMA,
            "mode": "prepare",
            "source": {
                "name": apk.name,
                "sha256": actual,
                "size": apk.stat().st_size,
                "pinned_sha256": INPUT_SHA256,
                "resource_package": source_package,
            },
            "output_package": APP_PACKAGE,
            "toolchain": {
                "apktool": {"version": "2.11.1", "sha256": sha256_file(apktool)},
                "dexlib2": {"version": "2.5.2", "sha256": sha256_file(CACHE / "dexlib2-2.5.2.jar")},
                "aapt2": {
                    "version": build_tools.name,
                    "path": f"build-tools/{build_tools.name}/aapt2",
                },
                "android_jar": f"platforms/{android_jar.parent.name}/android.jar",
                "java_version": java_version,
            },
            "dex": {
                "total": dex_totals,
                "per_input": dex_records,
                "prepared": dex_info,
                "transforms": transforms,
                "vendor_classes": vendor_class_check,
                "host_classes_remaining": 0,
                "old_kotlin_classes_remaining": 0,
                "databinding_aggregator_rewired": "com.qinggan.app.arielapp.DataBinderMapperImpl",
                "fileprovider_authority": "dev.wuling.essentials.fileprovider",
                "ble_permission_relocated": "dev.wuling.essentials.permission.BIND_BLE_SERVICE",
                "sdk_http_logging_level": "NONE",
                "android_log_calls_removed_from": ["com.qinggan.bluekey", "com.qinggan.mobile.tsp"],
            },
            "resources": {
                "count": len(original_map),
                "original_map": original_map,
                "id_map_sha256": resource_digest(original_map),
                "prepared_map": resources,
                "prepared_map_sha256": resource_digest(resources),
                "stable_ids_sha256": stable_sha,
                "res_digest": res_digest,
                "res_file_count": res_count,
                "renamed": renames,
                "constraints": [
                    "aapt2 rejects '$' in file-based entry names; renamed entries keep their original IDs",
                    "AGP must receive stable-ids.txt through aapt2 additionalParameters",
                    "AGP must not shrink or remove original vendor resources",
                ],
            },
            "assets": {
                "count": len(asset_files),
                "files": asset_files,
                "sha256": file_map_digest(asset_files),
            },
            "native_libs": {
                "count": len(lib_files),
                "files": lib_files,
                "sha256": file_map_digest(lib_files),
            },
            "root": {
                "count": len(root_files),
                "files": root_files,
                "sha256": file_map_digest(root_files),
                "note": "APK-root classloader resources (for example library .properties) that AGP has no source directory for",
                "conflict_policy": {
                    "service_providers": "merge AGP and vendor lines",
                    "version_and_kotlin_metadata": "keep AGP/current Kotlin metadata",
                    "other": "keep the vendor root resource",
                    "signatures": "strip old APK signature files; never copy vendor signatures",
                },
            },
        }
        write_json(staging / "report.json", report)

        if output.exists():
            shutil.rmtree(output)
        os.replace(staging, output)
        log(f"prepared {output} (resources={len(original_map)}, dex={len(dex_info)}, "
            f"assets={len(asset_files)}, libs={len(lib_files)}, root={len(root_files)})")
        return 0
    except Exception:
        if staging.exists():
            shutil.rmtree(staging, ignore_errors=True)
        raise
    finally:
        shutil.rmtree(work, ignore_errors=True)


def load_prepared(prepared: Path) -> tuple[dict, dict]:
    require_dir(prepared, "prepared directory")
    report_path = require_file(prepared / "report.json", "prepared report")
    report = json.loads(report_path.read_text(encoding="utf-8"))
    if report.get("schema") != PREPARE_SCHEMA:
        raise VendorSdkError(f"unexpected prepared report schema: {report.get('schema')!r}")
    if report.get("output_package") != APP_PACKAGE:
        raise VendorSdkError(f"prepared package is {report.get('output_package')!r}")
    if report.get("source", {}).get("sha256") != INPUT_SHA256:
        raise VendorSdkError("prepared report does not describe the pinned source APK")
    stable = require_file(prepared / "stable-ids.txt", "stable-ids.txt")
    if sha256_file(stable) != report["resources"]["stable_ids_sha256"]:
        raise VendorSdkError("prepared stable-ids.txt was modified after preparation")
    res_digest, res_count = tree_digest(prepared / "res")
    if res_digest != report["resources"]["res_digest"] or res_count != report["resources"]["res_file_count"]:
        raise VendorSdkError("prepared resources were modified after preparation")
    verify_tree_against_report(prepared / "dex", {
        item["name"]: item["sha256"] for item in report["dex"]["prepared"]
    }, "", "dex")
    verify_tree_against_report(prepared / "assets", report["assets"]["files"], "assets/", "assets")
    verify_tree_against_report(prepared / "jniLibs", report["native_libs"]["files"], "lib/", "native libs")
    verify_tree_against_report(prepared / "root", report["root"]["files"], "", "root files")
    return report, {
        "report_sha256": sha256_file(report_path),
        "stable_ids": stable,
    }


def parse_badging(aapt2: Path, apk: Path) -> dict:
    output = run([aapt2, "dump", "badging", apk], label=f"aapt2 dump badging {apk.name}")
    package = re.search(
        r"^package: name='([^']+)' versionCode='([^']*)' versionName='([^']*)'",
        output, re.MULTILINE,
    )
    min_sdk = re.search(r"^(?:sdkVersion|minSdkVersion):'([^']+)'", output, re.MULTILINE)
    target = re.search(r"^targetSdkVersion:'([^']+)'", output, re.MULTILINE)
    launcher = re.search(r"^launchable-activity: name='([^']+)'", output, re.MULTILINE)
    if not package:
        raise VendorSdkError("aapt2 badging has no package identity")
    if package.group(1) != APP_PACKAGE:
        raise VendorSdkError(f"unexpected package {package.group(1)!r}")
    if not min_sdk or min_sdk.group(1) != EXPECTED_MIN_SDK:
        raise VendorSdkError(f"APK minSdk is {min_sdk.group(1) if min_sdk else 'missing'}, expected {EXPECTED_MIN_SDK}")
    if not target or target.group(1) != EXPECTED_TARGET_SDK:
        raise VendorSdkError(f"APK targetSdk is {target.group(1) if target else 'missing'}, expected {EXPECTED_TARGET_SDK}")
    if not launcher or launcher.group(1) != EXPECTED_LAUNCHER:
        raise VendorSdkError(f"launcher is {launcher.group(1) if launcher else 'missing'}, expected {EXPECTED_LAUNCHER}")
    return {
        "package": package.group(1),
        "version_code": package.group(2),
        "version_name": package.group(3),
        "min_sdk": min_sdk.group(1),
        "target_sdk": target.group(1),
        "launcher": launcher.group(1),
    }


def verify_resources_include(aapt2: Path, apk: Path, expected: dict[str, str],
                             label: str) -> dict:
    actual, package = read_resource_map(aapt2, apk)
    if package != APP_PACKAGE:
        raise VendorSdkError(f"{label} resource package is {package!r}, expected {APP_PACKAGE}")
    missing = sorted(set(expected) - set(actual))
    changed = sorted(rid for rid in expected if rid in actual and actual[rid] != expected[rid])
    if missing or changed:
        raise VendorSdkError(
            f"{label} resources lost original IDs/names: "
            f"missing={len(missing)} {missing[:5]}, "
            f"changed={len(changed)} {[(rid, expected[rid], actual.get(rid)) for rid in changed[:5]]}"
        )
    return {
        "expected": len(expected),
        "actual": len(actual),
        "added": len(set(actual) - set(expected)),
        "id_map_sha256": resource_digest(actual),
        "original_subset_verified": True,
    }


def zip_names(apk: Path) -> set[str]:
    with zipfile.ZipFile(apk) as archive:
        names = archive.namelist()
    if len(names) != len(set(names)):
        duplicates = sorted({name for name in names if names.count(name) > 1})
        raise VendorSdkError(f"APK has duplicate ZIP entries: {duplicates[:10]}")
    return set(names)


def gather_dex(apk: Path) -> list[dict]:
    result = []
    with zipfile.ZipFile(apk) as archive:
        for info in dex_entries(archive):
            data = archive.read(info)
            classes = parse_dex_classes(data, info.filename)
            result.append({
                "name": info.filename,
                "sha256": sha256_bytes(data),
                "dex_version": f"0{dex_version_bytes(data, info.filename)}",
                "classes": len(classes),
                "class_names": classes,
            })
    if not result:
        raise VendorSdkError(f"{apk.name} has no classes*.dex")
    return result


def check_class_uniqueness(input_dex: list[dict], prepared_dex: list[dict],
                           already_appended: bool) -> dict:
    seen: dict[str, str] = {}
    duplicates: list[tuple[str, str]] = []
    host: list[str] = []
    kotlin: list[str] = []
    vendor_entries = prepared_dex if not already_appended else []
    for item in input_dex + vendor_entries:
        for descriptor in item["class_names"]:
            previous = seen.get(descriptor)
            if previous is not None:
                duplicates.append((descriptor, previous + " vs " + item["name"]))
            else:
                seen[descriptor] = item["name"]
            if descriptor.startswith(HOST_DESCRIPTOR_PREFIX):
                host.append(descriptor)
    if already_appended:
        # The vendor dex are the tail of the input; only their Kotlin inventory
        # is a vendor invariant.
        vendor_count = len(prepared_dex)
        for item in input_dex[-vendor_count:]:
            kotlin.extend(desc for desc in item["class_names"]
                          if desc.startswith(KOTLIN_DESCRIPTOR_PREFIX))
    else:
        for item in prepared_dex:
            kotlin.extend(desc for desc in item["class_names"]
                          if desc.startswith(KOTLIN_DESCRIPTOR_PREFIX))
    if duplicates:
        raise VendorSdkError(
            "duplicate classes between AGP and vendor DEX: " +
            ", ".join(f"{desc} ({where})" for desc, where in duplicates[:10])
        )
    if host:
        raise VendorSdkError(f"host classes are still packaged: {host[:10]}")
    if kotlin:
        raise VendorSdkError(f"old Kotlin runtime classes remain in vendor DEX: {kotlin[:10]}")
    return {
        "classes": len(seen),
        "duplicates": 0,
        "host_classes": 0,
        "vendor_kotlin_classes": 0,
    }


def ensure_keystore(java_home: Path, keystore: Path, env: dict[str, str]) -> str:
    keytool = java_home_bin(java_home, "keytool")
    if keystore.is_file():
        output = run([
            keytool, "-list", "-keystore", keystore, "-storepass", STORE_PASS, "-alias", KEY_ALIAS,
        ], env=env, label="keytool check signing key")
        if KEY_ALIAS not in output:
            raise VendorSdkError(f"{keystore} has no alias {KEY_ALIAS}")
    else:
        keystore.parent.mkdir(parents=True, exist_ok=True)
        run([
            keytool, "-genkeypair", "-keystore", keystore, "-storetype", "PKCS12",
            "-storepass", STORE_PASS, "-keypass", STORE_PASS, "-alias", KEY_ALIAS,
            "-keyalg", "RSA", "-keysize", "2048", "-validity", "10000",
            "-dname", "CN=Wuling Essentials Debug, OU=Independent Client, "
                      "O=Wuling Essentials, L=Jakarta, ST=Jakarta, C=ID",
        ], env=env, label="keytool generate local debug key")
        keystore.chmod(0o600)
    output = run([
        keytool, "-list", "-v", "-keystore", keystore, "-storepass", STORE_PASS,
        "-alias", KEY_ALIAS,
    ], env=env, label="keytool print signing SHA-1")
    match = re.search(r"SHA1: ([0-9A-F:]+)", output)
    if not match:
        raise VendorSdkError("could not read signing key SHA-1")
    return match.group(1)


def build_final_apk(input_apk: Path, destination: Path, vendor_dex: list[Path],
                    prepared_root: Path, root_overrides: dict[str, bytes]) -> dict:
    skipped_signatures: list[str] = []
    added_root: list[str] = []
    replaced_root: list[str] = []
    added_dex: list[str] = []
    existing_names: set[str] = set()
    with zipfile.ZipFile(input_apk) as source, zipfile.ZipFile(destination, "w") as target:
        for info in source.infolist():
            if signature_entry(info.filename):
                skipped_signatures.append(info.filename)
                continue
            data = root_overrides.get(info.filename)
            if data is None:
                data = source.read(info)
            elif data != source.read(info):
                replaced_root.append(info.filename)
            target.writestr(info, data)
            existing_names.add(info.filename)

        for path in sorted(prepared_root.rglob("*")):
            if not path.is_file():
                continue
            name = path.relative_to(prepared_root).as_posix()
            if signature_entry(name) or name in existing_names:
                continue
            info = zipfile.ZipInfo(name, date_time=(1980, 1, 1, 0, 0, 0))
            info.compress_type = zipfile.ZIP_DEFLATED
            info.external_attr = 0o644 << 16
            target.writestr(info, path.read_bytes())
            existing_names.add(name)
            added_root.append(name)

        max_index = max((dex_sort_key(name) for name in existing_names if DEX_NAME_RE.fullmatch(name)),
                        default=0)
        for offset, path in enumerate(vendor_dex, start=max_index + 1):
            name = "classes.dex" if offset == 1 else f"classes{offset}.dex"
            if name in existing_names:
                raise VendorSdkError(f"vendor DEX name collision: {name}")
            info = zipfile.ZipInfo(name, date_time=(1980, 1, 1, 0, 0, 0))
            info.compress_type = zipfile.ZIP_DEFLATED
            info.external_attr = 0o644 << 16
            target.writestr(info, path.read_bytes())
            existing_names.add(name)
            added_dex.append(name)
    return {
        "signatures_removed": skipped_signatures,
        "root_added": added_root,
        "root_replaced": replaced_root,
        "dex_added": added_dex,
    }


def sign_and_verify(unsigned: Path, signed: Path, zipalign: Path, apksigner: Path,
                    keystore: Path, java_home: Path, env: dict[str, str],
                    work: Path, keystore_sha1: str) -> dict:
    aligned = work / "aligned.apk"
    run([zipalign, "-P", "16", "-f", "4", unsigned, aligned], env=env, label="zipalign -P 16 4")
    run([
        apksigner, "sign", "--ks", keystore, "--ks-key-alias", KEY_ALIAS,
        "--ks-pass", f"pass:{STORE_PASS}", "--key-pass", f"pass:{STORE_PASS}",
        "--min-sdk-version", "24", "--out", signed, aligned,
    ], env=env, label="apksigner sign")
    verify = run([apksigner, "verify", "--verbose", "--print-certs", signed],
                 env=env, label="apksigner verify")
    if "Verifies" not in verify:
        raise VendorSdkError("APK signature verification failed")
    if "Verified using v2 scheme (APK Signature Scheme v2): true" not in verify:
        raise VendorSdkError("APK does not verify with the v2 signature scheme")
    run([zipalign, "-c", "-P", "16", "4", signed], env=env, label="zipalign verify 16-KiB ZIP placement")
    sha256 = re.search(r"Signer #1 certificate SHA-256 digest: ([0-9a-fA-F]+)", verify)
    sha1 = re.search(r"Signer #1 certificate SHA-1 digest: ([0-9a-fA-F]+)", verify)
    if not sha1:
        raise VendorSdkError("apksigner did not report the signer SHA-1")
    expected_sha1 = keystore_sha1.replace(":", "").lower()
    if sha1.group(1).lower() != expected_sha1:
        raise VendorSdkError(
            "signed APK certificate SHA-1 does not match the configured keystore: "
            f"{sha1.group(1)} != {expected_sha1}"
        )
    v2 = "Verified using v2 scheme (APK Signature Scheme v2): true" in verify
    v3 = "Verified using v3 scheme (APK Signature Scheme v3): true" in verify
    return {
        "v2": v2,
        "v3": v3,
        "sha256": sha256.group(1).lower() if sha256 else None,
        "sha1": sha1.group(1).lower(),
        "zipalign": "16-KiB native-library ZIP placement; ELF segment alignment is unchanged",
    }


def command_package(args: argparse.Namespace) -> int:
    prepared = Path(args.prepared).expanduser().resolve()
    input_apk = require_file(Path(args.input).expanduser().resolve(), "input AGP APK")
    output = Path(args.output).expanduser().resolve()
    java_home = find_java_home(args.java_home)
    sdk = require_dir(Path(args.android_sdk).expanduser().resolve(), "Android SDK")
    build_tools = find_build_tools(sdk, ("aapt2", "zipalign", "apksigner"))
    aapt2 = build_tools / "aapt2"
    zipalign = build_tools / "zipalign"
    apksigner = build_tools / "apksigner"
    keystore = Path(args.keystore).expanduser().resolve()
    env = java_env(java_home, build_tools)

    report, prepared_info = load_prepared(prepared)
    if input_apk == output:
        raise VendorSdkError("--output must not overwrite the AGP input APK")
    output.parent.mkdir(parents=True, exist_ok=True)

    input_badging = parse_badging(aapt2, input_apk)
    input_resources = verify_resources_include(
        aapt2, input_apk, report["resources"]["prepared_map"], "AGP APK"
    )
    verify_files_against_zip(input_apk, report["assets"]["files"], "AGP assets")
    verify_files_against_zip(input_apk, report["native_libs"]["files"], "AGP native libraries")

    input_names = zip_names(input_apk)
    root_expected: dict[str, str] = {}
    root_overrides: dict[str, bytes] = {}
    root_conflicts: dict[str, dict] = {}
    prepared_root_dir = prepared / "root"
    with zipfile.ZipFile(input_apk) as archive:
        for name, digest in report["root"]["files"].items():
            vendor_bytes = (prepared_root_dir / name).read_bytes()
            if name not in input_names:
                root_expected[name] = digest
                continue
            current_bytes = archive.read(name)
            current = sha256_bytes(current_bytes)
            if current == digest:
                root_expected[name] = digest
                continue
            if service_provider_entry(name):
                merged = merge_service_file(name, current_bytes, vendor_bytes)
                root_overrides[name] = merged
                root_expected[name] = sha256_bytes(merged)
                root_conflicts[name] = {
                    "action": "merged-service-providers",
                    "input_sha256": current,
                    "vendor_sha256": digest,
                    "merged_sha256": root_expected[name],
                }
            elif kotlin_or_androidx_metadata(name):
                # AGP/current Kotlin owns its .version/.kotlin_module metadata;
                # the retained old Kotlin runtime was removed from DEX.
                root_expected[name] = current
                root_conflicts[name] = {
                    "action": "kept-agp-metadata",
                    "input_sha256": current,
                    "vendor_sha256": digest,
                }
            else:
                # Preserve the SDK's APK-root resource (publicsuffix data,
                # service metadata, NLS bundles) over a stale AGP duplicate.
                root_overrides[name] = vendor_bytes
                root_expected[name] = digest
                root_conflicts[name] = {
                    "action": "kept-vendor-root",
                    "input_sha256": current,
                    "vendor_sha256": digest,
                }

    input_dex = gather_dex(input_apk)
    prepared_dex_paths = sorted((prepared / "dex").glob("classes*.dex"), key=dex_sort_key)
    if not prepared_dex_paths:
        raise VendorSdkError("prepared directory has no vendor DEX")
    prepared_dex = []
    for path in prepared_dex_paths:
        data = path.read_bytes()
        classes = parse_dex_classes(data, path.name)
        prepared_dex.append({
            "name": path.name,
            "sha256": sha256_bytes(data),
            "dex_version": f"0{dex_version_bytes(data, path.name)}",
            "classes": len(classes),
            "class_names": classes,
        })
    prepared_hashes = [item["sha256"] for item in prepared_dex]
    input_hashes = [item["sha256"] for item in input_dex]
    already_appended = (
        len(input_hashes) >= len(prepared_hashes)
        and input_hashes[-len(prepared_hashes):] == prepared_hashes
    )
    if not already_appended and any(digest in input_hashes for digest in prepared_hashes):
        raise VendorSdkError("vendor DEX is present in the input but not appended after all AGP DEX")

    class_check = check_class_uniqueness(input_dex, prepared_dex, already_appended)

    keystore_sha1 = ensure_keystore(java_home, keystore, env)
    work = Path(tempfile.mkdtemp(prefix=".vendor-sdk-package-", dir=output.parent))
    signed = work / "signed.apk"
    unsigned = work / "unsigned.apk"
    try:
        build_info = build_final_apk(
            input_apk, unsigned,
            [] if already_appended else prepared_dex_paths,
            prepared / "root", root_overrides,
        )
        signing = sign_and_verify(
            unsigned, signed, zipalign, apksigner, keystore, java_home, env, work,
            keystore_sha1,
        )
        signing["keystore"] = display_path(keystore)
        signing["alias"] = KEY_ALIAS
        signing["keystore_sha1"] = keystore_sha1

        final_badging = parse_badging(aapt2, signed)
        final_resources = verify_resources_include(
            aapt2, signed, report["resources"]["prepared_map"], "signed APK"
        )
        verify_files_against_zip(signed, report["assets"]["files"], "signed assets")
        verify_files_against_zip(signed, report["native_libs"]["files"], "signed native libraries")
        with zipfile.ZipFile(signed) as archive:
            signed_names = set(archive.namelist())
            for name, digest in root_expected.items():
                if name not in signed_names:
                    raise VendorSdkError(f"signed APK is missing root file {name}")
                if sha256_bytes(archive.read(name)) != digest:
                    raise VendorSdkError(f"signed APK changed root file {name}")

        final_dex = gather_dex(signed)
        final_by_name = {item["name"]: item for item in final_dex}
        for item in input_dex:
            if item["name"] not in final_by_name:
                raise VendorSdkError(f"app DEX missing from final APK: {item['name']}")
            if final_by_name[item["name"]]["sha256"] != item["sha256"]:
                raise VendorSdkError(f"app DEX changed in final APK: {item['name']}")
        expected_prepared_count = 0 if already_appended else len(prepared_dex)
        if len(final_dex) != len(input_dex) + expected_prepared_count:
            raise VendorSdkError(
                f"final APK has {len(final_dex)} dex, expected "
                f"{len(input_dex) + expected_prepared_count}"
            )
        final_classes = sum(item["classes"] for item in final_dex)

        zip_entries_count = len(zip_names(signed))
        output_size = signed.stat().st_size
        output_sha = sha256_file(signed)
        os.replace(signed, output)

        package_report = {
            "schema": PACKAGE_SCHEMA,
            "mode": "package",
            "source": {
                "name": report["source"]["name"],
                "sha256": report["source"]["sha256"],
                "pinned_sha256": report["source"]["pinned_sha256"],
                "resource_package": report["source"]["resource_package"],
            },
            "prepared": {
                "report_sha256": prepared_info["report_sha256"],
                "source_sha256": report["source"]["sha256"],
                "stable_ids_sha256": report["resources"]["stable_ids_sha256"],
            },
            "input": {
                "name": input_apk.name,
                "sha256": sha256_file(input_apk),
                "size": input_apk.stat().st_size,
                "badging": input_badging,
                "dex": [{key: item[key] for key in ("name", "sha256", "dex_version", "classes")}
                        for item in input_dex],
                "vendor_dex_already_appended": already_appended,
            },
            "output": {
                "name": output.name,
                "sha256": output_sha,
                "size": output_size,
                "zip_entries": zip_entries_count,
                "badging": final_badging,
                "signing": signing,
                "dex": [{key: item[key] for key in ("name", "sha256", "dex_version", "classes")}
                        for item in final_dex],
            },
            "dex": {
                "appended": not already_appended,
                "added": build_info["dex_added"],
                "vendor": [{key: item[key] for key in ("name", "sha256", "dex_version", "classes")}
                           for item in prepared_dex],
                "class_check": class_check,
                "final_class_count": final_classes,
                "min_sdk_compatible": True,
            },
            "resources": {
                **input_resources,
                "prepared_count": len(report["resources"]["prepared_map"]),
                "original_count": report["resources"]["count"],
                "renamed_for_aapt2": len([item for item in report["resources"]["renamed"]
                                          if item.get("action") == "renamed-for-aapt2"]),
                "stable_ids_verified": True,
            },
            "assets": {
                "count": report["assets"]["count"],
                "sha256": report["assets"]["sha256"],
                "verified": True,
            },
            "native_libs": {
                "count": report["native_libs"]["count"],
                "sha256": report["native_libs"]["sha256"],
                "verified": True,
            },
            "root": {
                "prepared_count": report["root"]["count"],
                "added": build_info["root_added"],
                "replaced": build_info["root_replaced"],
                "conflicts": root_conflicts,
            },
            "signing": {
                "signatures_removed": build_info["signatures_removed"],
                "signed": True,
                "v2": signing["v2"],
                "zipalign_verified": True,
            },
            "transforms": report["dex"]["transforms"],
            "verification": {
                "package": True,
                "min_sdk": True,
                "target_sdk": True,
                "launcher": True,
                "resource_ids_preserved": True,
                "new_resources_allowed": True,
                "duplicate_classes": False,
                "host_classes_remaining": 0,
                "vendor_kotlin_classes_remaining": 0,
                "app_dex_preserved": True,
                "dex_min_sdk_24": True,
                "assets_preserved": True,
                "native_libs_preserved": True,
                "signature_v2_verified": True,
                "zipalign_verified": True,
            },
        }
        report_path = output.with_suffix(".manifest.json")
        write_json(report_path, package_report)
        log(f"packaged {output} ({output_size} bytes)")
        log(f"sha256 {output_sha}")
        log(f"signing SHA-1 {signing['sha1']}")
        log(f"manifest {report_path}")
        return 0
    finally:
        shutil.rmtree(work, ignore_errors=True)


def command_init_keystore(args: argparse.Namespace) -> int:
    keystore = Path(args.keystore).expanduser().resolve()
    java_home = find_java_home(args.java_home)
    env = os.environ.copy()
    env["JAVA_HOME"] = str(java_home)
    env["PATH"] = os.pathsep.join([str(java_home / "bin"), env.get("PATH", "")])
    sha1 = ensure_keystore(java_home, keystore, env)
    log(f"debug keystore ready at {display_path(keystore)} (SHA-1 {sha1})")
    return 0


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(description=__doc__)
    subparsers = parser.add_subparsers(dest="command", required=True)

    prepare = subparsers.add_parser("prepare", help="extract the pinned vendor SDK payload")
    prepare.add_argument("--output", required=True, type=Path)
    prepare.add_argument("--apk", required=True, type=Path)
    prepare.add_argument("--android-sdk", required=True)
    prepare.add_argument("--java-home", required=True)
    prepare.add_argument("--offline", action="store_true", help="never download pinned tools")
    prepare.set_defaults(func=command_prepare)

    package = subparsers.add_parser("package", help="append vendor DEX and sign an AGP APK")
    package.add_argument("--prepared", required=True, type=Path)
    package.add_argument("--input", required=True, type=Path)
    package.add_argument("--output", required=True, type=Path)
    package.add_argument("--android-sdk", required=True)
    package.add_argument("--java-home", required=True)
    package.add_argument("--keystore", required=True, type=Path)
    package.set_defaults(func=command_package)

    init_ks = subparsers.add_parser("init-keystore", help="ensure local debug keystore exists")
    init_ks.add_argument("--keystore", required=True, type=Path)
    init_ks.add_argument("--java-home", required=True)
    init_ks.set_defaults(func=command_init_keystore)
    return parser


def main(argv: list[str] | None = None) -> int:
    args = build_parser().parse_args(argv)
    try:
        return args.func(args)
    except VendorSdkError as error:
        print(f"vendor-sdk error: {error}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
