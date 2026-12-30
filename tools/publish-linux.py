#!/usr/bin/env python3
"""Publish a Linux-only desktop release to GitHub Releases.

The normal publisher (publish-desktop.py) needs a Windows installer. Linux-only
releases (AppImage + tar.gz + .deb) still need a `latest.json` asset because the
Windows client and the website fetch that manifest from the latest release. This
script keeps the previous Windows manifest in the new release, so the Windows
update channel and website keep working while the Linux channel advances.
"""
from __future__ import annotations
import argparse, importlib.util, json, pathlib, re, sys, time, urllib.error, urllib.request

PROJECT = pathlib.Path(__file__).resolve().parent.parent


def publisher():
    spec = importlib.util.spec_from_file_location("publish_desktop", PROJECT / "tools" / "publish-desktop.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def read_version() -> tuple[str, int]:
    appinfo = (PROJECT / "src/main/java/com/artisha/connect/AppInfo.java").read_text(encoding="utf-8")
    version = re.search(r'VERSION_NAME\s*=\s*"([^"]+)"', appinfo).group(1)
    code = int(re.search(r"VERSION_CODE\s*=\s*(\d+)", appinfo).group(1))
    return version, code


def fetch_windows_manifest(repo: str) -> dict:
    url = f"https://github.com/{repo}/releases/latest/download/latest.json"
    with urllib.request.urlopen(url, timeout=30) as response:
        manifest = json.loads(response.read().decode("utf-8"))
    installer = manifest.get("installer")
    if not isinstance(installer, dict) or not str(installer.get("url", "")).endswith(".exe"):
        raise SystemExit("the latest manifest is not the Windows manifest; pass --windows-manifest")
    return manifest


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--linux-dir", default=str(PROJECT / "dist/linux"))
    ap.add_argument("--windows-manifest", help="latest.json of the current Windows release; fetched from GitHub when omitted")
    ap.add_argument("--dry-run", action="store_true", help="generate manifests, do not touch GitHub")
    args = ap.parse_args()

    mod = publisher()
    version, code = read_version()
    base_version = version.split("-")[0]
    linux_dir = pathlib.Path(args.linux_dir).resolve()
    appimage = linux_dir / f"ArtishaConnect-Linux-{version}-x86_64.AppImage"
    tarball = linux_dir / f"ArtishaConnect-Linux-{version}-x86_64.tar.gz"
    deb = linux_dir / f"artisha-connect_{base_version}-1_amd64.deb"
    for asset in (appimage, tarball, deb):
        if not asset.is_file():
            raise SystemExit(f"missing Linux asset: {asset}")

    def entry(path: pathlib.Path) -> dict:
        return {
            "name": path.name,
            "url": f"https://github.com/{mod.REPO}/releases/download/v{version}/{path.name}",
            "sha256": mod.sha256(path),
            "sizeBytes": path.stat().st_size,
        }

    tag = f"v{version}"
    published_at = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())
    linux_manifest = {
        "schema": 1,
        "versionName": version,
        "versionCode": code,
        "publishedAt": published_at,
        "notes": mod.changelog_notes(PROJECT, version),
        "installer": entry(appimage),
        "portable": entry(tarball),
        "debian": entry(deb),
    }
    linux_latest = linux_dir / "linux-latest.json"
    linux_latest.write_text(json.dumps(linux_manifest, ensure_ascii=False, indent=2), encoding="utf-8")
    linux_sums = [appimage, tarball, deb, linux_latest]
    (linux_dir / "SHA256SUMS-linux.txt").write_text(
        "".join(f"{mod.sha256(path)}  {path.name}\n" for path in linux_sums), encoding="utf-8"
    )

    if args.windows_manifest:
        windows_manifest = json.loads(pathlib.Path(args.windows_manifest).read_text(encoding="utf-8"))
        if not str((windows_manifest.get("installer") or {}).get("url", "")).endswith(".exe"):
            raise SystemExit("--windows-manifest is not a Windows manifest")
    else:
        windows_manifest = fetch_windows_manifest(mod.REPO)
    windows_latest = linux_dir / "latest.json"
    windows_latest.write_text(json.dumps(windows_manifest, ensure_ascii=False, indent=2), encoding="utf-8")

    print(f"Linux manifest: {version} (code {code}), AppImage {appimage.stat().st_size} bytes, deb {deb.stat().st_size} bytes")
    print(f"Windows compatibility manifest: {windows_manifest.get('versionName')} (kept from the current release)")
    if args.dry_run:
        print("DRY_RUN", tag)
        return 0

    tok = mod.token()
    try:
        existing = mod.req("GET", f"{mod.API}/repos/{mod.REPO}/releases/tags/{tag}", tok)
        raise SystemExit(f"release {tag} already exists: {existing.get('html_url')}")
    except urllib.error.HTTPError as exc:
        if exc.code != 404:
            raise

    body = (
        mod.changelog_notes(PROJECT, version)
        + "\n\nLinux: AppImage, tar.gz, .deb."
        + "\nWindows: сборка 1.6.2-beta остаётся без изменений; `latest.json` сохранён для совместимости Windows OTA и сайта."
    )
    release = mod.req(
        "POST",
        f"{mod.API}/repos/{mod.REPO}/releases",
        tok,
        json.dumps(
            {
                "tag_name": tag,
                "target_commitish": "main",
                "name": f"Artisha Connect для Linux {version}",
                "body": body,
                "draft": True,
                "prerelease": False,
            }
        ).encode("utf-8"),
    )
    release_id = release["id"]
    print("draft release", tag, "id", release_id)
    assets = [appimage, tarball, deb, linux_latest, linux_dir / "SHA256SUMS-linux.txt", windows_latest]
    for asset in assets:
        mod.upload_asset(mod.REPO, release_id, asset, tok)
    published = mod.req(
        "PATCH",
        f"{mod.API}/repos/{mod.REPO}/releases/{release_id}",
        tok,
        json.dumps({"draft": False, "prerelease": False, "make_latest": "true"}).encode("utf-8"),
    )
    print("PUBLISHED", published.get("html_url"))
    print("LINUX_MANIFEST", f"https://github.com/{mod.REPO}/releases/latest/download/linux-latest.json")
    print("WINDOWS_MANIFEST", f"https://github.com/{mod.REPO}/releases/latest/download/latest.json")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
