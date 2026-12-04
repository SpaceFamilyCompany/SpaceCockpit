#!/usr/bin/env python3
"""日本の高速道路（motorway の本線）の最高速度を、ナビ用の1つのファイルにする（3.0）。

使い方（Macで、ネットがあるとき）:
  python3 tools/motorway.py fetch  <保存するjson>      # Overpass から取る（数分、数十MB）
  python3 tools/motorway.py build  <json> <jp-motorway.bin>
できたファイルは、ナビの SD カードの Android/data/dev.navi.dash/files/maps/ に置く。
データは © OpenStreetMap contributors（ODbL）。
"""
import json, struct, sys, urllib.parse, urllib.request

AGENT = "SpaceCockpit-navi/3 (personal in-car display; dev.navi.dash)"
QUERY = '[out:json][timeout:600];area["ISO3166-1"="JP"][admin_level=2]->.jp;way(area.jp)[highway=motorway];out tags geom;'
MAGIC, VERSION = 0x53434D4C, 1


def speed(tag):
    if not tag or "mph" in tag.lower():
        return 0
    digits = ""
    for ch in tag.strip():
        if not ch.isdigit():
            break
        digits += ch
    v = int(digits) if digits else 0
    return v if 5 <= v <= 160 else 0


def fetch(out):
    url = "https://overpass-api.de/api/interpreter?data=" + urllib.parse.quote(QUERY)
    req = urllib.request.Request(url, headers={"User-Agent": AGENT})
    with urllib.request.urlopen(req, timeout=900) as r, open(out, "wb") as f:
        f.write(r.read())


def build(src, dst):
    data = json.load(open(src, encoding="utf-8"))
    segs = []
    for e in data.get("elements", []):
        tags, geom = e.get("tags", {}), e.get("geometry") or []
        if tags.get("highway") != "motorway":
            continue
        v = speed(tags.get("maxspeed"))
        for a, b in zip(geom, geom[1:]):
            segs.append((round(a["lat"] * 1e6), round(a["lon"] * 1e6), round(b["lat"] * 1e6), round(b["lon"] * 1e6), v))
    with open(dst, "wb") as f:
        f.write(struct.pack(">iii", MAGIC, VERSION, len(segs)))
        for s in segs:
            f.write(struct.pack(">iiiih", *s))
    known = sum(1 for s in segs if s[4])
    print(f"{len(segs)} lines, {known} with maxspeed, {len(segs) * 18 / 1e6:.1f} MB")


if __name__ == "__main__":
    if len(sys.argv) == 3 and sys.argv[1] == "fetch":
        fetch(sys.argv[2])
    elif len(sys.argv) == 4 and sys.argv[1] == "build":
        build(sys.argv[2], sys.argv[3])
    else:
        print(__doc__)
        sys.exit(2)
