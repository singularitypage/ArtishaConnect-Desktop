"""Publish the desktop OTA release to GitHub Releases.

Builds latest.json + SHA256SUMS.txt for the installer/portable/source assets, creates a draft
release in singularitypage/ArtishaConnect-Desktop, uploads assets and publishes it as latest.
The GitHub token is read from git credential fill and is never printed.
"""
from __future__ import annotations
import argparse, hashlib, json, os, pathlib, re, shutil, subprocess, sys, time, urllib.parse, urllib.request, urllib.error, http.client

REPO = "singularitypage/ArtishaConnect-Desktop"
API = "https://api.github.com"
UPLOADS = "https://uploads.github.com"


def token() -> str:
    for name in ("GITHUB_TOKEN", "GH_TOKEN"):
        value = os.environ.get(name, "").strip()
        if value:
            return value
    workspace = pathlib.Path(__file__).resolve().parent.parent.parent
    candidates = [
        pathlib.Path(os.environ.get("GITHUB_TOKEN_FILE", "")).expanduser() if os.environ.get("GITHUB_TOKEN_FILE", "").strip() else None,
        pathlib.Path.home() / ".config/artisha/github-token",
        workspace / ".github-token",
    ]
    for candidate in candidates:
        if candidate is None:
            continue
        try:
            value = candidate.read_text(encoding="utf-8").strip().splitlines()[0].strip()
            if value:
                return value
        except Exception:
            continue
    p = subprocess.run(["git", "credential", "fill"], input="protocol=https\nhost=github.com\n\n", capture_output=True, text=True, timeout=30)
    for line in p.stdout.splitlines():
        if line.startswith("password="):
            return line.split("=", 1)[1].strip()
    raise SystemExit("GitHub token not found: set GITHUB_TOKEN/GH_TOKEN or put it in .github-token")


def req(method: str, url: str, tok: str, data=None, content_type: str = "application/json", timeout: int = 120):
    headers = {"Authorization": "Bearer " + tok, "User-Agent": "ArtishaConnectDesktop-publisher", "Accept": "application/vnd.github+json", "X-GitHub-Api-Version": "2022-11-28"}
    if data is not None:
        headers["Content-Type"] = content_type
    r = urllib.request.Request(url, data=data, headers=headers, method=method)
    with urllib.request.urlopen(r, timeout=timeout) as resp:
        body = resp.read()
        return json.loads(body.decode("utf-8")) if body else None


def upload_asset(owner_repo: str, release_id: int, path: pathlib.Path, tok: str) -> dict:
    url = f"{UPLOADS}/repos/{owner_repo}/releases/{release_id}/assets?name=" + urllib.parse.quote(path.name)
    host = "uploads.github.com"
    conn = http.client.HTTPSConnection(host, timeout=600)
    conn.putrequest("POST", url[url.index("/repos/"):])
    conn.putheader("Authorization", "Bearer " + tok)
    conn.putheader("User-Agent", "ArtishaConnectDesktop-publisher")
    conn.putheader("Accept", "application/vnd.github+json")
    conn.putheader("Content-Type", "application/octet-stream")
    conn.putheader("Content-Length", str(path.stat().st_size))
    conn.endheaders()
    with path.open("rb") as f:
        while True:
            chunk = f.read(1024 * 1024)
            if not chunk:
                break
            conn.send(chunk)
    resp = conn.getresponse()
    data = resp.read().decode("utf-8", "replace")
    conn.close()
    if resp.status not in (200, 201):
        raise RuntimeError(f"upload {path.name} failed HTTP {resp.status}: {data[:500]}")
    obj = json.loads(data)
    print(f"  uploaded {path.name} ({path.stat().st_size} bytes)")
    return obj


def sha256(path: pathlib.Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def clean_notes(text: str) -> str:
    text = re.sub(r"\*\*(.*?)\*\*", r"\1", text)
    text = re.sub(r"`([^`]+)`", r"\1", text)
    text = re.sub(r"\[([^\]]+)\]\(([^)]+)\)", r"\1", text)
    return text


def changelog_notes(project: pathlib.Path, version: str) -> str:
    text = (project / "CHANGELOG.md").read_text(encoding="utf-8")
    m = re.search(rf"^##\s+{re.escape(version)}\b[^\n]*\n(.*?)(?=^##\s+|\Z)", text, re.M | re.S)
    if not m:
        return f"Artisha Connect Desktop {version}."
    lines = []
    for line in m.group(1).splitlines():
        s = line.strip()
        if s.startswith("- "):
            lines.append("• " + clean_notes(s[2:]).strip())
        elif s.startswith("### "):
            lines.append("\n" + s[4:].strip())
    return "\n".join(lines).strip()


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--workspace", required=True)
    ap.add_argument("--release-dir", required=True)
    ap.add_argument("--portable", required=True)
    ap.add_argument("--skip-upload", action="store_true")
    ap.add_argument("--dry-run-tag")
    ap.add_argument("--linux-dir", help="Directory with the Linux AppImage/tar.gz; also adds linux-latest.json")
    args = ap.parse_args()
    ws = pathlib.Path(args.workspace).resolve()
    project = ws / "ArtishaConnectDesktop"
    rel = pathlib.Path(args.release_dir).resolve()
    appinfo = (project / "src/main/java/com/artisha/connect/AppInfo.java").read_text(encoding="utf-8")
    version = re.search(r'VERSION_NAME\s*=\s*"([^"]+)"', appinfo).group(1)
    version_code = int(re.search(r"VERSION_CODE\s*=\s*(\d+)", appinfo).group(1))
    installer = rel / f"ArtishaConnect-Setup-{version}.exe"
    portable = pathlib.Path(args.portable).resolve()
    source = rel / f"ArtishaConnectDesktop-{version}-source.zip"
    for p in (installer, portable, source):
        if not p.is_file():
            raise SystemExit("missing asset: " + str(p))
    published_at = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())
    manifest = {
        "schema": 1,
        "versionName": version,
        "versionCode": version_code,
        "publishedAt": published_at,
        "notes": changelog_notes(project, version),
        "installer": {"name": installer.name, "url": f"https://github.com/{REPO}/releases/download/v{version}/{installer.name}", "sha256": sha256(installer), "sizeBytes": installer.stat().st_size},
        "portable": {"name": f"ArtishaConnect-Desktop-{version}-windows-x64.zip", "url": f"https://github.com/{REPO}/releases/download/v{version}/{portable.name}", "sha256": sha256(portable), "sizeBytes": portable.stat().st_size},
    }
    latest = rel / "latest.json"
    latest.write_text(json.dumps(manifest, ensure_ascii=False, indent=2), encoding="utf-8")
    # Stable filename used by the website button; each release re-uploads the current installer under it.
    alias = rel / "ArtishaConnect-Setup.exe"
    if alias.resolve() != installer.resolve():
        shutil.copyfile(installer, alias)
    sums = [installer, portable, source, latest]
    (rel / "SHA256SUMS.txt").write_text("".join(f"{sha256(p)}  {p.name}\n" for p in sums), encoding="utf-8")
    print("latest.json:", version, version_code, "installer", installer.stat().st_size, "bytes", manifest["installer"]["sha256"])
    print("portable", portable.stat().st_size, "bytes", manifest["portable"]["sha256"])
    linux_assets = []
    linux_formats = []
    if args.linux_dir:
        linux_dir = pathlib.Path(args.linux_dir).resolve()
        base_version = version.split("-")[0]
        appimage = linux_dir / f"ArtishaConnect-Linux-{version}-x86_64.AppImage"
        tarball = linux_dir / f"ArtishaConnect-Linux-{version}-x86_64.tar.gz"
        for required in (appimage, tarball):
            if not required.is_file(): raise SystemExit("missing Linux asset: " + str(required))
        def linux_entry(path: pathlib.Path) -> dict:
            return {"name": path.name, "url": f"https://github.com/{REPO}/releases/download/v{version}/{path.name}", "sha256": sha256(path), "sizeBytes": path.stat().st_size}
        linux_manifest = {
            "schema": 1,
            "versionName": version,
            "versionCode": version_code,
            "publishedAt": published_at,
            "notes": changelog_notes(project, version),
            "installer": linux_entry(appimage),
            "portable": linux_entry(tarball),
        }
        linux_assets = [appimage, tarball]
        linux_formats = ["AppImage", "tar.gz"]
        deb = linux_dir / f"artisha-connect_{base_version}-1_amd64.deb"
        if deb.is_file():
            linux_manifest["debian"] = linux_entry(deb); linux_assets.append(deb); linux_formats.append(".deb")
        rpm = linux_dir / f"artisha-connect-{base_version}-1.x86_64.rpm"
        if rpm.is_file():
            linux_manifest["rpm"] = linux_entry(rpm); linux_assets.append(rpm); linux_formats.append(".rpm")
        linux_latest = linux_dir / "linux-latest.json"
        linux_latest.write_text(json.dumps(linux_manifest, ensure_ascii=False, indent=2), encoding="utf-8")
        linux_sums = linux_assets + [linux_latest]
        linux_checksums = linux_dir / "SHA256SUMS-linux.txt"
        linux_checksums.write_text("".join(f"{sha256(p)}  {p.name}\n" for p in linux_sums), encoding="utf-8")
        linux_assets += [linux_latest, linux_checksums]
        print("linux-latest.json:", version, version_code, "installer", appimage.stat().st_size, "bytes", linux_manifest["installer"]["sha256"])
        print("linux formats:", ", ".join(linux_formats))
    if args.skip_upload:
        print("SKIP_UPLOAD")
        return 0
    if args.dry_run_tag:
        print("DRY_RUN_TAG", args.dry_run_tag)
        return 0
    tok = token()
    tag = f"v{version}"
    try:
        existing = req("GET", f"{API}/repos/{REPO}/releases/tags/{tag}", tok)
        raise SystemExit(f"release {tag} already exists: {existing.get('html_url')}")
    except urllib.error.HTTPError as e:
        if e.code != 404:
            raise
    has_linux = bool(linux_assets)
    platforms = "Windows и Linux" if has_linux else "Windows"
    body = changelog_notes(project, version) + "\n\nWindows: EXE-установщик и портативный ZIP."
    if has_linux: body += "\nLinux: " + ", ".join(linux_formats) + "."
    body += "\nИсходники — в asset `ArtishaConnectDesktop-" + version + "-source.zip`. OTA-манифесты: latest.json" + (", linux-latest.json" if has_linux else "") + "."
    release = req("POST", f"{API}/repos/{REPO}/releases", tok, json.dumps({"tag_name": tag, "target_commitish": "main", "name": f"Artisha Connect для {platforms} {version}", "body": body, "draft": True, "prerelease": False}).encode("utf-8"))
    rid = release["id"]
    print("draft release", tag, "id", rid)
    assets = [installer, portable, source, latest, rel / "SHA256SUMS.txt", rel / "ArtishaConnect-Setup.exe"] + linux_assets
    for a in assets:
        upload_asset(REPO, rid, a, tok)
    published = req("PATCH", f"{API}/repos/{REPO}/releases/{rid}", tok, json.dumps({"draft": False, "prerelease": False, "make_latest": "true"}).encode("utf-8"))
    print("PUBLISHED", published.get("html_url"))
    print("LATEST", f"https://github.com/{REPO}/releases/latest/download/latest.json")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
