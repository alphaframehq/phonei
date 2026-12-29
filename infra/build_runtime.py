#!/usr/bin/env python3
"""Build/verify deterministic, allowlisted Phonei runtime source bundles.

No host, checkout mutation, package download, deployment, secret or provider
access. Archive from a reviewed Git commit, never the dirty working tree.
"""
import argparse
import gzip
import hashlib
import io
import json
import os
from pathlib import Path
import re
import subprocess
import tarfile
import sys
import zlib

GATEWAY = (
    "assets/ui_catalog.json", "backend/server.py", "backend/session_store.py",
    "backend/privacy_guard.py", "backend/provider_protocol.py",
    "backend/stream_protocol.py", "backend/stream_transport.py", "backend/gateway_http.py",
    "backend/stream_connect.py", "backend/provider_transport.py", "backend/attachment_contract.py",
)
ADMIN = (
    "backend/admin/__init__.py", "backend/admin/server.py", "backend/admin/security.py",
    "backend/admin/transport.py",
    "backend/admin/service.py", "backend/admin/agent_setup.py",
    "backend/admin/static/index.html", "backend/admin/static/style.css",
    "backend/admin/static/app.js", "backend/admin/static/i18n.js", "backend/admin/static/agent.js",
    "backend/admin_agent_service.py", "backend/admin_agent_bridge.py",
    "backend/admin_approval.py", "backend/config_patcher.py", "backend/service_pool.py", "backend/session_admin.py",
)
TEMPLATES = (
    "infra/staging/nginx.conf.template", "infra/staging/gateway.env.example",
    "infra/staging/staging-limits.env.example",
    "infra/staging/phonei-gateway-staging.service", "infra/staging/phonei-admin-staging.service",
    "infra/staging_tools.py",
)
PROFILES = {"gateway-only": tuple(sorted(GATEWAY + TEMPLATES)),
            "staging-full": tuple(sorted(GATEWAY + ADMIN + TEMPLATES))}
MANIFEST = "release-manifest.json"
SHA = re.compile(r"[a-f0-9]{64}")
COMMIT = re.compile(r"[a-f0-9]{40}")
MAX_FILE = 8 * 1024 * 1024
MAX_TOTAL = 32 * 1024 * 1024
MAX_ARCHIVE = MAX_TOTAL + 1024 * 1024
MAX_MANIFEST = 64 * 1024


def _digest(data):
    return hashlib.sha256(data).hexdigest()


def _json(data):
    return json.dumps(data, ensure_ascii=True, sort_keys=True, separators=(",", ":"),
                      allow_nan=False).encode("ascii") + b"\n"


def _strict_pairs(values):
    result = {}
    for key, value in values:
        if key in result:
            raise ValueError("Duplicate release manifest field")
        result[key] = value
    return result


def _git(repo, *args):
    result = subprocess.run(["git", "-C", str(repo), *args], check=True,
                            stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=20)
    return result.stdout


def _require_commit(repo, commit):
    if not isinstance(commit, str) or COMMIT.fullmatch(commit) is None:
        raise ValueError("An exact 40-character commit SHA is required")
    if _git(repo, "rev-parse", "--verify", commit + "^{commit}").decode().strip() != commit:
        raise ValueError("The reviewed commit is not available")


def _blob(repo, commit, path):
    row = _git(repo, "ls-tree", "-z", commit, "--", path)
    if not row or row.count(b"\0") != 1 or not row.endswith(b"\0"):
        raise ValueError("Required committed runtime file missing: " + path)
    meta, actual = row[:-1].split(b"\t", 1)
    mode, typ, oid = meta.decode("ascii").split()
    if mode not in ("100644", "100755") or typ != "blob" or actual.decode("utf-8") != path:
        raise ValueError("Runtime path must be a committed regular file: " + path)
    if int(_git(repo, "cat-file", "-s", oid)) > MAX_FILE:
        raise ValueError("Runtime file exceeds size budget")
    data = _git(repo, "cat-file", "blob", oid)
    if len(data) > MAX_FILE:
        raise ValueError("Runtime file exceeds size budget")
    return data


def _add(tar, path, content):
    entry = tarfile.TarInfo(path)
    entry.type = tarfile.REGTYPE
    entry.size = len(content)
    entry.mode = 0o644
    entry.uid = entry.gid = entry.mtime = 0
    entry.uname = entry.gname = ""
    tar.addfile(entry, io.BytesIO(content))


def build(repo, commit, profile, output):
    if profile not in PROFILES:
        raise ValueError("Unknown release profile")
    _require_commit(repo, commit)
    files = {}
    size = 0
    for path in PROFILES[profile]:
        data = _blob(repo, commit, path)
        size += len(data)
        if size > MAX_TOTAL:
            raise ValueError("Runtime bundle exceeds size budget")
        files[path] = data
    manifest = {"schema_version": 1, "source_commit": commit, "profile": profile,
                "runtime_python": "3.12", "build_python": ".".join(map(str, sys.version_info[:3])),
                "build_zlib": zlib.ZLIB_RUNTIME_VERSION,
                "files": [{"path": path, "size": len(content), "sha256": _digest(content)}
                          for path, content in files.items()]}
    # Exclusive destination, deterministic gzip header/tar metadata and sorted
    # members. Identical bytes for the same commit/profile/toolchain.
    output = Path(output)
    fd = os.open(output, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    try:
        with os.fdopen(fd, "wb") as raw:
            with gzip.GzipFile(filename="", fileobj=raw, mode="wb", mtime=0, compresslevel=9) as compressed:
                with tarfile.open(fileobj=compressed, mode="w|", format=tarfile.USTAR_FORMAT) as tar:
                    _add(tar, MANIFEST, _json(manifest))
                    for path, content in files.items():
                        _add(tar, path, content)
        return verify(output, commit, profile)
    except BaseException:
        output.unlink(missing_ok=True)
        raise


def verify(archive, commit, profile, expected_sha256=None):
    """Check exact bundle/profile/content without extracting or executing it.

    Hashes identify content, not authenticity. A deployment must first verify
    the signed/protected CI artifact provenance and expected digest.
    """
    if profile not in PROFILES or not isinstance(commit, str) or COMMIT.fullmatch(commit) is None:
        raise ValueError("Expected exact commit and profile")
    archive = Path(archive)
    if archive.stat().st_size > MAX_ARCHIVE:
        raise ValueError("Compressed runtime bundle exceeds budget")
    # Read bounded bytes; verify archive digest before parsing when supplied.
    with archive.open("rb") as source:
        compact = source.read(MAX_ARCHIVE + 1)
    if len(compact) > MAX_ARCHIVE:
        raise ValueError("Compressed runtime bundle exceeds budget")
    sha = _digest(compact)
    if expected_sha256 is not None and (not isinstance(expected_sha256, str)
            or SHA.fullmatch(expected_sha256) is None or expected_sha256 != sha):
        raise ValueError("Unexpected runtime bundle digest")
    expected = set(PROFILES[profile]) | {MANIFEST}
    members = {}
    total = 0
    with tarfile.open(fileobj=io.BytesIO(compact), mode="r|gz") as tar:
        for entry in tar:
            if (entry.name not in expected or entry.name in members or
                    entry.type != tarfile.REGTYPE or entry.pax_headers or entry.linkname or entry.mode != 0o644
                    or entry.uid != 0 or entry.gid != 0 or entry.mtime != 0
                    or entry.size < 0 or entry.size > (MAX_MANIFEST if entry.name == MANIFEST else MAX_FILE)):
                raise ValueError("Unexpected runtime bundle member")
            total += entry.size
            if total > MAX_TOTAL + MAX_MANIFEST:
                raise ValueError("Runtime bundle exceeds size budget")
            stream = tar.extractfile(entry)
            if stream is None:
                raise ValueError("Missing runtime bundle member")
            with stream:
                content = stream.read(entry.size + 1)
            if len(content) != entry.size:
                raise ValueError("Incomplete runtime bundle member")
            members[entry.name] = content
    if set(members) != expected:
        raise ValueError("Incomplete runtime bundle")
    raw_manifest = members.pop(MANIFEST)
    manifest = json.loads(raw_manifest.decode("ascii"), object_pairs_hook=_strict_pairs)
    if (not isinstance(manifest, dict) or set(manifest) != {"schema_version", "source_commit", "profile",
            "runtime_python", "build_python", "build_zlib", "files"}
            or type(manifest["schema_version"]) is not int or manifest["schema_version"] != 1
            or manifest["source_commit"] != commit or manifest["profile"] != profile
            or manifest["runtime_python"] != "3.12"
            or not isinstance(manifest["build_python"], str) or not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", manifest["build_python"])
            or not isinstance(manifest["build_zlib"], str) or not re.fullmatch(r"[0-9]+\.[0-9]+(?:\.[0-9]+){0,2}", manifest["build_zlib"])):
        raise ValueError("Invalid release manifest")
    expected_files = [{"path": path, "size": len(members[path]), "sha256": _digest(members[path])}
                      for path in PROFILES[profile]]
    if manifest["files"] != expected_files or _json(manifest) != raw_manifest:
        raise ValueError("Runtime release manifest content mismatch")
    return {"source_commit": commit, "profile": profile, "sha256": sha,
            "size": len(compact), "file_count": len(expected_files)}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest="task", required=True)
    item = sub.add_parser("build")
    item.add_argument("--repo", default=".")
    item.add_argument("--commit", required=True)
    item.add_argument("--profile", choices=tuple(PROFILES), required=True)
    item.add_argument("--output", required=True)
    item = sub.add_parser("verify")
    item.add_argument("--archive", required=True)
    item.add_argument("--commit", required=True)
    item.add_argument("--profile", choices=tuple(PROFILES), required=True)
    item.add_argument("--sha256")
    args = parser.parse_args()
    try:
        result = (build(args.repo, args.commit, args.profile, args.output) if args.task == "build"
                  else verify(args.archive, args.commit, args.profile, args.sha256))
        print(json.dumps(result, sort_keys=True))
    except (ValueError, OSError, subprocess.SubprocessError, tarfile.TarError, UnicodeError) as exc:
        # A safe missing committed path is useful to diagnose the packaging gate;
        # subprocess stderr or secret environment is never printed.
        print("Runtime bundle validation failed: " + (str(exc) if isinstance(exc, ValueError) else type(exc).__name__),
              file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
