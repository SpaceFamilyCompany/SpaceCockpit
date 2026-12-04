#!/usr/bin/env python3
"""日本の高速道路（motorway の本線）の最高速度を、ナビ用の1つのファイルにする（3.0）。

使い方（Macで、ネットがあるとき）:
  python3 tools/motorway.py fetch  <区画フォルダ>      # Overpass から区画ごとに取る（続きから回せる）
  python3 tools/motorway.py build  <区画フォルダ> <jp-motorway.bin>
できたファイルは、ナビの SD カードの Android/data/dev.navi.dash/files/maps/ に置く。
データは © OpenStreetMap contributors（ODbL）。
"""
import json, os, struct, sys, time, urllib.parse, urllib.request

AGENT = "SpaceCockpit-navi/3 (personal in-car display; dev.navi.dash)"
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


TILE = 2  # 度。日本全体を一度に聞くと、混んでいるとき断られるので、2度ずつに分ける。


def ask(query, tries=4):
    """答えが返れば dict、混んでいて最後まで断られたら None。"""
    url = "https://overpass-api.de/api/interpreter?data=" + urllib.parse.quote(query)
    wait = 30
    for i in range(tries):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": AGENT})
            with urllib.request.urlopen(req, timeout=300) as r:
                return json.load(r)
        except Exception as e:  # 混んでいる（502・504・429）ときは、待ってやり直す
            print(f"  retry in {wait}s: {e}", flush=True)
            time.sleep(wait)
            wait *= 2
    return None


def fetch(out_dir):
    """区画ごとに out_dir/<緯度>_<経度>.json に保存する。保存済みの区画は飛ばすので、何度でも続きから回せる。"""
    os.makedirs(out_dir, exist_ok=True)
    tiles = [(la, lo) for la in range(24, 46, TILE) for lo in range(122, 146, TILE)]
    missing = 0
    for n, (la, lo) in enumerate(tiles, 1):
        path = os.path.join(out_dir, f"{la}_{lo}.json")
        if os.path.exists(path):
            continue
        q = f"[out:json][timeout:180];way({la},{lo},{la + TILE},{lo + TILE})[highway=motorway];out tags geom;"
        got = ask(q)
        if got is None:
            missing += 1
            print(f"{n}/{len(tiles)} {la}N {lo}E: skipped (busy)", flush=True)
            continue
        with open(path, "w", encoding="utf-8") as f:
            json.dump({"elements": got.get("elements", [])}, f)
        print(f"{n}/{len(tiles)} {la}N {lo}E: {len(got.get('elements', []))} ways", flush=True)
        time.sleep(2)  # 公開サーバーに優しく
    print(f"missing tiles: {missing}")
    return missing


def build(src, dst):
    """src は fetch の区画フォルダ。区画の境い目で重なった道は、id で1つにする。"""
    seen, elements = set(), []
    for name in sorted(os.listdir(src)):
        if name.endswith(".json"):
            for e in json.load(open(os.path.join(src, name), encoding="utf-8")).get("elements", []):
                if e.get("id") not in seen:
                    seen.add(e.get("id"))
                    elements.append(e)
    segs = []
    for e in elements:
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
