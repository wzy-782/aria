#!/usr/bin/env python3
"""Download isolated third-party NeoForge 1.21.1 mods for Aria GameTest verification.

All downloaded JARs are placed strictly inside the gitignored `mod/.gametest_mods/`
directory and are NEVER bundled into git or into Aria's distributable mod JAR.
Upstream licenses, URLs, versions, and checksums are recorded in
`reports/gametest/mod_inventory.json`.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import re
import sys
import urllib.error
import urllib.parse
import urllib.request
import zipfile
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

USER_AGENT = "AriaGameTestModSetup/1.0 (local-isolated-gametest; https://github.com/aria-companion/aria)"
MODRINTH_API = "https://api.modrinth.com/v2"
MCINSIGHT_RELEASE_API = "https://api.github.com/repos/minetake01/McInsightMCP/releases/tags/v0.1.0-beta.5"
MCINSIGHT_VERSION = "0.1.0-beta.5"
MCINSIGHT_ASSET = f"mcinsight-neoforge-1.21.1-{MCINSIGHT_VERSION}.jar"
MCINSIGHT_PROJECT_URL = "https://github.com/minetake01/McInsightMCP"

# Target real NeoForge 1.21.1 mods pinned to verified releases (with fallback to latest 1.21.1 neoforge).
TARGET_MODRINTH_SPECS: list[dict[str, str]] = [
    {"slug": "curios", "preferred_version": "9.6.1+1.21.1", "role": "target"},
    {"slug": "artifacts", "preferred_version": "13.2.5", "role": "target"},
    {"slug": "cloth-config", "preferred_version": "15.0.166+neoforge", "role": "optional_dependency"},
    {"slug": "mekanism", "preferred_version": "10.7.19.85", "role": "target"},
    {"slug": "create", "preferred_version": "6.0.10+mc1.21.1", "role": "target"},
    {"slug": "apotheosis", "preferred_version": "1.21.1-8.9.0", "role": "target"},
    {"slug": "farmers-delight", "preferred_version": "1.21.1-1.3.4", "role": "target"},
    {"slug": "jei", "preferred_version": "19.76.1.484", "role": "target"},
]


def http_get_json(url: str, timeout: int = 30) -> Any:
    req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT, "Accept": "application/json"})
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return json.loads(resp.read().decode("utf-8"))


def download_file(url: str, dest: Path, timeout: int = 120) -> tuple[str, str, int]:
    dest.parent.mkdir(parents=True, exist_ok=True)
    tmp_path = dest.with_suffix(dest.suffix + ".part")
    req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    h256 = hashlib.sha256()
    h512 = hashlib.sha512()
    total = 0
    with urllib.request.urlopen(req, timeout=timeout) as resp, tmp_path.open("wb") as out:
        while True:
            chunk = resp.read(1024 * 64)
            if not chunk:
                break
            out.write(chunk)
            h256.update(chunk)
            h512.update(chunk)
            total += len(chunk)
    tmp_path.replace(dest)
    return h256.hexdigest(), h512.hexdigest(), total


def hash_file(path: Path) -> tuple[str, str, int]:
    h256 = hashlib.sha256()
    h512 = hashlib.sha512()
    total = 0
    with path.open("rb") as f:
        while True:
            chunk = f.read(1024 * 64)
            if not chunk:
                break
            h256.update(chunk)
            h512.update(chunk)
            total += len(chunk)
    return h256.hexdigest(), h512.hexdigest(), total


def inspect_mod_jar_metadata(jar_path: Path) -> dict[str, Any]:
    """Read META-INF/neoforge.mods.toml (or mods.toml) from a downloaded mod JAR."""
    meta: dict[str, Any] = {
        "mod_ids": [],
        "primary_mod_id": None,
        "toml_license": None,
        "required_neoforge_range": None,
        "required_minecraft_range": None,
        "declared_required_deps": [],
        "side_constraints": {},
        "jij_jars": [],
    }
    try:
        with zipfile.ZipFile(jar_path, "r") as zf:
            names = zf.namelist()
            meta["jij_jars"] = sorted(
                n for n in names if n.startswith("META-INF/jarjar/") and n.endswith(".jar")
            )
            toml_name = None
            raw = None
            for candidate in ("META-INF/neoforge.mods.toml", "META-INF/mods.toml"):
                if candidate in names:
                    toml_name = candidate
                    raw = zf.read(toml_name).decode("utf-8", errors="replace")
                    break
            if raw is None and meta["jij_jars"]:
                # Standalone Jar-in-Jar wrapper (e.g. mezz_config): inspect inner JiJ mod descriptor.
                import io

                for inner_name in meta["jij_jars"]:
                    try:
                        with zipfile.ZipFile(io.BytesIO(zf.read(inner_name)), "r") as inner_zf:
                            for candidate in ("META-INF/neoforge.mods.toml", "META-INF/mods.toml"):
                                if candidate in inner_zf.namelist():
                                    raw = inner_zf.read(candidate).decode("utf-8", errors="replace")
                                    break
                        if raw is not None:
                            break
                    except Exception:
                        continue
            if raw is None:
                return meta
    except Exception as exc:
        meta["inspect_error"] = str(exc)
        return meta

    # Lightweight regex extraction (avoids failing on non-strict TOML comments/multiline strings).
    lic_match = re.search(r'(?m)^\s*license\s*=\s*"([^"]+)"', raw)
    if lic_match:
        meta["toml_license"] = lic_match.group(1)

    # Parse [[mods]] blocks
    mod_blocks = re.split(r"(?m)^\s*\[\[mods\]\]\s*$", raw)
    for block in mod_blocks[1:]:
        # Stop at next table header
        block_body = re.split(r"(?m)^\s*\[", block)[0]
        mid = re.search(r'(?m)^\s*modId\s*=\s*"([^"]+)"', block_body)
        if mid:
            meta["mod_ids"].append(mid.group(1))
    if meta["mod_ids"]:
        meta["primary_mod_id"] = meta["mod_ids"][0]

    # Parse [[dependencies.*]] blocks
    dep_sections = re.split(r"(?m)^\s*\[\[dependencies\.[^\]]+\]\]\s*$", raw)
    for sec in dep_sections[1:]:
        sec_body = re.split(r"(?m)^\s*\[", sec)[0]
        dep_id_m = re.search(r'(?m)^\s*modId\s*=\s*"([^"]+)"', sec_body)
        type_m = re.search(r'(?m)^\s*type\s*=\s*"([^"]+)"', sec_body)
        mandatory_m = re.search(r"(?m)^\s*mandatory\s*=\s*(true|false)", sec_body)
        ver_m = re.search(r'(?m)^\s*versionRange\s*=\s*"([^"]+)"', sec_body)
        side_m = re.search(r'(?m)^\s*side\s*=\s*"([^"]+)"', sec_body)
        if not dep_id_m:
            continue
        dep_id = dep_id_m.group(1)
        is_req = False
        if type_m:
            is_req = type_m.group(1).lower() == "required"
        elif mandatory_m:
            is_req = mandatory_m.group(1).lower() == "true"
        ver_range = ver_m.group(1) if ver_m else None
        side = side_m.group(1) if side_m else "BOTH"
        if dep_id == "neoforge" and ver_range:
            meta["required_neoforge_range"] = ver_range
        elif dep_id == "minecraft" and ver_range:
            meta["required_minecraft_range"] = ver_range
        elif is_req:
            meta["declared_required_deps"].append(
                {"mod_id": dep_id, "version_range": ver_range, "side": side}
            )
        meta["side_constraints"][dep_id] = side
    return meta


def resolve_modrinth_project_and_version(
    project_ref: str,
    preferred_version: str | None = None,
    pinned_version_id: str | None = None,
) -> tuple[dict[str, Any], dict[str, Any]]:
    proj = http_get_json(f"{MODRINTH_API}/project/{urllib.parse.quote(project_ref)}")
    if pinned_version_id:
        ver = http_get_json(f"{MODRINTH_API}/version/{urllib.parse.quote(pinned_version_id)}")
        return proj, ver

    query = urllib.parse.urlencode(
        {
            "loaders": json.dumps(["neoforge"]),
            "game_versions": json.dumps(["1.21.1"]),
        }
    )
    versions = http_get_json(f"{MODRINTH_API}/project/{proj['id']}/version?{query}")
    if not versions:
        raise RuntimeError(f"No NeoForge 1.21.1 versions found on Modrinth for {project_ref}")

    chosen = None
    if preferred_version:
        for v in versions:
            if v.get("version_number") == preferred_version:
                chosen = v
                break
    if chosen is None:
        # Prefer release over beta/alpha when available.
        releases = [v for v in versions if v.get("version_type") == "release"]
        chosen = releases[0] if releases else versions[0]
    return proj, chosen


def select_primary_file(version_obj: dict[str, Any]) -> dict[str, Any]:
    files = version_obj.get("files", [])
    for f in files:
        if f.get("primary") and f.get("filename", "").endswith(".jar"):
            return f
    for f in files:
        if f.get("filename", "").endswith(".jar"):
            return f
    raise RuntimeError(f"No .jar file attached to version {version_obj.get('id')}")


def fetch_mcinsight_jar(dest_dir: Path, verify_only: bool) -> dict[str, Any]:
    entry: dict[str, Any] = {
        "slug": "mcinsight",
        "mod_id": "mcinsight",
        "name": "McInsight (NeoForge 1.21.1)",
        "version": MCINSIGHT_VERSION,
        "license": "MIT",
        "source": "github_release",
        "project_url": MCINSIGHT_PROJECT_URL,
        "requested_role": "optional_integration",
        "status": "pending",
    }
    try:
        release = http_get_json(MCINSIGHT_RELEASE_API)
        asset = None
        for a in release.get("assets", []):
            if a.get("name") == MCINSIGHT_ASSET:
                asset = a
                break
        if asset is None:
            entry["status"] = "unavailable"
            entry["reason"] = f"Release asset {MCINSIGHT_ASSET} not found in {MCINSIGHT_RELEASE_API}"
            return entry
        dl_url = asset["browser_download_url"]
        jar_path = dest_dir / MCINSIGHT_ASSET
        entry["filename"] = MCINSIGHT_ASSET
        entry["download_url"] = dl_url

        if jar_path.exists():
            sha256, sha512, size_bytes = hash_file(jar_path)
            entry["cached"] = True
        elif verify_only:
            entry["status"] = "missing"
            return entry
        else:
            sha256, sha512, size_bytes = download_file(dl_url, jar_path)
            entry["cached"] = False

        meta = inspect_mod_jar_metadata(jar_path)
        if meta.get("primary_mod_id"):
            entry["mod_id"] = meta["primary_mod_id"]
        entry["sha256"] = sha256
        entry["sha512"] = sha512
        entry["size_bytes"] = size_bytes
        entry["jar_metadata"] = meta
        entry["status"] = "downloaded"
        return entry
    except Exception as exc:
        entry["status"] = "failed"
        entry["reason"] = str(exc)
        return entry


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Fetch isolated NeoForge 1.21.1 mods for Aria headless GameTestServer."
    )
    repo_root = Path(__file__).resolve().parent.parent
    parser.add_argument(
        "--dest",
        type=Path,
        default=repo_root / "mod" / ".gametest_mods",
        help="Destination directory (must be gitignored; default: mod/.gametest_mods)",
    )
    parser.add_argument(
        "--inventory",
        type=Path,
        default=repo_root / "reports" / "gametest" / "mod_inventory.json",
        help="Path to write mod inventory JSON",
    )
    parser.add_argument(
        "--exclude",
        type=str,
        default="",
        help="Comma-separated slugs or mod_ids to exclude/quarantine from active mod folder",
    )
    parser.add_argument("--clean", action="store_true", help="Remove existing JARs in --dest before downloading")
    parser.add_argument("--verify-only", action="store_true", help="Do not download; verify existing JARs")
    parser.add_argument("--skip-mcinsight", action="store_true", help="Skip fetching McInsight mod JAR")
    args = parser.parse_args()

    excluded = {s.strip().lower() for s in args.exclude.split(",") if s.strip()}
    dest_dir: Path = args.dest.resolve()
    dest_dir.mkdir(parents=True, exist_ok=True)

    if args.clean and not args.verify_only:
        for jar in dest_dir.glob("*.jar"):
            jar.unlink()

    resolved_by_project_id: dict[str, dict[str, Any]] = {}
    queue: list[dict[str, Any]] = [
        {
            "ref": spec["slug"],
            "preferred_version": spec.get("preferred_version"),
            "version_id": None,
            "role": spec["role"],
            "required_by": None,
        }
        for spec in TARGET_MODRINTH_SPECS
    ]

    entries: list[dict[str, Any]] = []
    skipped_or_failed: list[dict[str, Any]] = []

    while queue:
        item = queue.pop(0)
        ref = item["ref"]
        if ref.lower() in excluded:
            skipped_or_failed.append({"mod_id": ref, "reason": "explicitly excluded via --exclude"})
            continue

        try:
            proj, ver = resolve_modrinth_project_and_version(
                ref,
                preferred_version=item.get("preferred_version"),
                pinned_version_id=item.get("version_id"),
            )
        except Exception as exc:
            skipped_or_failed.append({"mod_id": ref, "reason": f"Modrinth resolution error: {exc}"})
            continue

        pid = proj["id"]
        slug = proj["slug"]
        if slug.lower() in excluded or pid.lower() in excluded:
            skipped_or_failed.append({"mod_id": slug, "reason": "explicitly excluded via --exclude"})
            continue

        if pid in resolved_by_project_id:
            if item.get("required_by"):
                resolved_by_project_id[pid].setdefault("required_by", []).append(item["required_by"])
            continue

        primary_file = select_primary_file(ver)
        filename = primary_file["filename"]
        dl_url = primary_file["url"]
        expected_sha512 = primary_file.get("hashes", {}).get("sha512")
        jar_path = dest_dir / filename

        cached = False
        if jar_path.exists():
            sha256, sha512, size_bytes = hash_file(jar_path)
            if expected_sha512 and sha512 != expected_sha512:
                if args.verify_only:
                    skipped_or_failed.append(
                        {"mod_id": slug, "reason": f"SHA-512 mismatch on cached {filename}"}
                    )
                    continue
                sha256, sha512, size_bytes = download_file(dl_url, jar_path)
            else:
                cached = True
        elif args.verify_only:
            skipped_or_failed.append({"mod_id": slug, "reason": f"Missing JAR {filename} in --verify-only mode"})
            continue
        else:
            sha256, sha512, size_bytes = download_file(dl_url, jar_path)

        if expected_sha512 and sha512 != expected_sha512:
            jar_path.unlink(missing_ok=True)
            skipped_or_failed.append(
                {"mod_id": slug, "reason": f"Downloaded SHA-512 mismatch for {filename}"}
            )
            continue

        meta = inspect_mod_jar_metadata(jar_path)
        license_obj = proj.get("license") or {}
        license_id = license_obj.get("id") or meta.get("toml_license") or "UNKNOWN"

        entry: dict[str, Any] = {
            "slug": slug,
            "mod_id": meta.get("primary_mod_id") or slug.replace("-", "_"),
            "all_mod_ids": meta.get("mod_ids", []),
            "name": proj.get("title", slug),
            "version": ver.get("version_number"),
            "modrinth_project_id": pid,
            "modrinth_version_id": ver.get("id"),
            "filename": filename,
            "license": license_id,
            "license_url": license_obj.get("url"),
            "source": "modrinth",
            "project_url": f"https://modrinth.com/mod/{slug}",
            "download_url": dl_url,
            "sha256": sha256,
            "sha512": sha512,
            "size_bytes": size_bytes,
            "cached": cached,
            "requested_role": item["role"],
            "required_by": [item["required_by"]] if item.get("required_by") else [],
            "jar_metadata": meta,
            "status": "downloaded",
        }
        resolved_by_project_id[pid] = entry
        entries.append(entry)

        # Enqueue required transitive dependencies.
        for dep in ver.get("dependencies", []):
            if dep.get("dependency_type") != "required":
                continue
            dep_pid = dep.get("project_id")
            dep_vid = dep.get("version_id")
            if not dep_pid or dep_pid in resolved_by_project_id:
                continue
            queue.append(
                {
                    "ref": dep_pid,
                    "preferred_version": None,
                    "version_id": dep_vid,
                    "role": "required_dependency",
                    "required_by": slug,
                }
            )

    if not args.skip_mcinsight and "mcinsight" not in excluded:
        mci = fetch_mcinsight_jar(dest_dir, args.verify_only)
        if mci["status"] == "downloaded":
            entries.append(mci)
        else:
            skipped_or_failed.append({"mod_id": "mcinsight", "reason": mci.get("reason", mci["status"])})

    # Remove any JARs in dest_dir that belong to excluded entries so active dir stays exact.
    active_filenames = {e["filename"] for e in entries if e.get("filename")}
    removed_stale = []
    if not args.verify_only:
        for jar in dest_dir.glob("*.jar"):
            if jar.name not in active_filenames:
                jar.unlink()
                removed_stale.append(jar.name)

    inventory = {
        "schema_version": "1.0.0",
        "generated_at_utc": datetime.now(timezone.utc).isoformat(),
        "minecraft_version": "1.21.1",
        "loader": "neoforge",
        "destination_dir": str(dest_dir.relative_to(repo_root)),
        "redistribution_policy": (
            "Third-party mod JARs are downloaded strictly into gitignored mod/.gametest_mods/ "
            "for isolated local NeoForge GameTest execution only. Never committed to git and "
            "never packaged into Aria's distributable mod JAR."
        ),
        "excluded_mods": sorted(excluded),
        "downloaded_count": len(entries),
        "mods": entries,
        "skipped_or_failed": skipped_or_failed,
        "removed_stale_jars": removed_stale,
    }

    args.inventory.parent.mkdir(parents=True, exist_ok=True)
    args.inventory.write_text(json.dumps(inventory, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")

    print(f"Downloaded/verified {len(entries)} isolated NeoForge 1.21.1 mod JAR(s) in {dest_dir}")
    for e in entries:
        nf_range = (e.get("jar_metadata") or {}).get("required_neoforge_range") or "unspecified"
        print(
            f"  - {e['mod_id']:22s} {str(e['version']):22s} | lic={str(e['license']):28s} | neoforge={nf_range:16s} | {e['filename']}"
        )
    if skipped_or_failed:
        print("Skipped/failed:")
        for s in skipped_or_failed:
            print(f"  ! {s['mod_id']}: {s['reason']}")
    print(f"Inventory written to {args.inventory}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
