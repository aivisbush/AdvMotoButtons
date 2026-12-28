#!/usr/bin/env python3
"""Adds a firmware image (and optionally the Android app) to the Moto Buttons site.

The site is the gh-pages branch, where index.html is edited; this adds
moto-buttons.apk, app.json {"version"} (shown on the page) and
  firmware/<board>/<channel>/MotoButtons2-<version>.bin  (.zip DFU package for nrf52840)
  firmware/latest.json  {"boards": {"<board>": {"prod": {...}, "beta": {...}}}}
Each entry: {"version", "file", "size", "md5"}. Other boards and channels are kept.
Version and board come from the MBFWVER= / MBBOARD= tags inside the image.

  publish.py --site <gh-pages checkout> --firmware MotoButtons2.ino.bin --channel prod|beta
             [--expect-board esp32c3-oled] [--expect-version 2.4.0]
  publish.py --site <gh-pages checkout> --app app-release.apk --app-version 1.8.1
"""
import argparse
import hashlib
import json
import re
import shutil
import sys
import zipfile
from pathlib import Path

MAX_IMAGE = 0x140000


def tag(data, prefix):
    m = re.search(re.escape(prefix).encode() + rb'([0-9A-Za-z.\-]{1,24})', data)
    return m.group(1).decode() if m else None


def read_tags(image_path, data):
    """Tags of an ESP32 app image, or of the application inside an nRF52840 DFU package."""
    if data[:4] == b'PK\x03\x04':
        with zipfile.ZipFile(image_path) as package:
            names = package.namelist()
            apps = [n for n in names if n.endswith('.bin')]
            if 'manifest.json' not in names or len(apps) != 1:
                sys.exit(f'{image_path} is not a DFU package (manifest.json + one .bin)')
            app = package.read(apps[0])
        return tag(app, 'MBFWVER='), tag(app, 'MBBOARD='), 'zip'
    if not data or data[0] != 0xE9:
        sys.exit(f'{image_path} is not a controller firmware image')
    if len(data) > MAX_IMAGE:
        sys.exit(f'{image_path} is too big; use the app .bin, not the merged one')
    return tag(data, 'MBFWVER='), tag(data, 'MBBOARD='), 'bin'


def publish_firmware(site, image_path, channel, expect_board, expect_version):
    data = Path(image_path).read_bytes()
    version, board, ext = read_tags(image_path, data)
    if not version or not board:
        sys.exit('The image has no MBFWVER=/MBBOARD= tags (needs firmware 2.4.0 or newer)')
    if expect_board and board != expect_board:
        sys.exit(f'The image is for board {board}, expected {expect_board}')
    if expect_version and version != expect_version:
        sys.exit(f'The image is version {version}, but the tag says {expect_version}. Update FIRMWARE_VERSION_TAG in config.h.')

    folder = site / 'firmware' / board / channel
    folder.mkdir(parents=True, exist_ok=True)
    for old in list(folder.glob('MotoButtons2-*.bin')) + list(folder.glob('MotoButtons2-*.zip')):
        old.unlink()
    name = f'MotoButtons2-{version}.{ext}'
    (folder / name).write_bytes(data)

    manifest_path = site / 'firmware' / 'latest.json'
    manifest = json.loads(manifest_path.read_text()) if manifest_path.exists() else {}
    boards = manifest.setdefault('boards', {})
    boards.setdefault(board, {})[channel] = {
        'version': version,
        'file': f'{board}/{channel}/{name}',
        'size': len(data),
        'md5': hashlib.md5(data).hexdigest(),
    }
    manifest_path.write_text(json.dumps(manifest, indent=2) + '\n')
    print(f'Published {board} {channel} {version} ({len(data)} bytes)')


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--site', required=True, type=Path)
    parser.add_argument('--firmware')
    parser.add_argument('--channel', choices=['prod', 'beta'], default='prod')
    parser.add_argument('--expect-board')
    parser.add_argument('--expect-version')
    parser.add_argument('--app')
    parser.add_argument('--app-version')
    args = parser.parse_args()
    if args.app and not args.app_version:
        parser.error('--app needs --app-version')

    args.site.mkdir(parents=True, exist_ok=True)
    (args.site / '.nojekyll').touch()
    if args.firmware:
        publish_firmware(args.site, args.firmware, args.channel, args.expect_board, args.expect_version)
    if args.app:
        shutil.copy2(args.app, args.site / 'moto-buttons.apk')
        (args.site / 'app.json').write_text(json.dumps({'version': args.app_version}) + '\n')
        print(f'Published app {args.app_version} ({Path(args.app).stat().st_size} bytes)')


if __name__ == '__main__':
    main()
