#!/usr/bin/env bash
# Makes the launcher icon from the site's own: the largest PNG its web manifest lists, in every density.
# Leaves the icon in the repository as it is when the site cannot be read.
set -uo pipefail
site="$1"
res="app/src/main/res"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
keep() { echo "::warning::$1; the default icon is kept"; exit 0; }

page="$(curl -fsSL --max-time 20 "$site")" || keep "the site could not be read"
href="$(printf '%s' "$page" | grep -oiE '<link[^>]+rel="?manifest"?[^>]*>' | grep -oiE 'href="[^"]+"' | head -1 | cut -d'"' -f2)"
[ -n "$href" ] || keep "the site names no web manifest"
icon="$(python3 - "$site" "$href" <<'PY'
import json, sys, urllib.parse, urllib.request
site, href = sys.argv[1], sys.argv[2]
manifest_url = urllib.parse.urljoin(site, href)
with urllib.request.urlopen(manifest_url, timeout=20) as reply:
    manifest = json.load(reply)
def size(icon):
    try:
        return max(int(s.split('x')[0]) for s in icon.get('sizes', '0x0').split())
    except ValueError:
        return 0
icons = [i for i in manifest.get('icons', []) if i.get('src') and i.get('type', 'image/png') == 'image/png']
if icons:
    print(urllib.parse.urljoin(manifest_url, max(icons, key=size)['src']))
PY
)" || keep "the web manifest could not be read"
[ -n "$icon" ] || keep "the web manifest lists no PNG icon"
curl -fsSL --max-time 20 -o "$work/icon.png" "$icon" || keep "the icon could not be downloaded"
convert=$(command -v magick || command -v convert) || keep "ImageMagick is not installed"
for pair in mdpi:48 hdpi:72 xhdpi:96 xxhdpi:144 xxxhdpi:192; do
  "$convert" "$work/icon.png" -resize "${pair#*:}x${pair#*:}" "$res/mipmap-${pair%%:*}/ic_launcher.png" || keep "the icon could not be resized"
done
echo "Icon: $icon"
