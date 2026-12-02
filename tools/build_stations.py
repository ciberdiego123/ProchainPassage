"""Builds app/src/main/assets/stations.json from Ile-de-France Mobilites open data (no key needed).

Usage: python -I tools/build_stations.py

Output:
  lines:    [id, name, mode, colour, textColour]
  stations: [zdcId, name, town, lat, lon, [[lineIndex, [zdaId, ...]], ...]]
ZdC = interchange (what people call a station), ZdA = stop area within it for one mode.
"""
import collections, datetime, json, pathlib, urllib.request

BASE = "https://data.iledefrance-mobilites.fr/api/explore/v2.1/catalog/datasets/%s/exports/json"
OUT = pathlib.Path(__file__).resolve().parent.parent / "app/src/main/assets/stations.json"
MODES = {"Metro": "METRO", "RapidTransit": "RER", "LocalTrain": "TRANSILIEN", "regionalRail": "TER",
         "Tramway": "TRAM", "Bus": "BUS", "RailShuttle": "SHUTTLE", "CableWay": "CABLE", "Funicular": "FUNICULAR"}
ORDER = ["METRO", "RER", "TRANSILIEN", "TRAM", "TER", "SHUTTLE", "CABLE", "FUNICULAR", "BUS"]


def fetch(name):
    with urllib.request.urlopen(BASE % name, timeout=300) as r:
        data = json.load(r)
    print("%-28s %d rows" % (name, len(data)))
    return data


def natural(s):
    return (0, int(s), "") if s.isdigit() else (1, 0, s)


stop_lines = fetch("arrets-lignes")
line_ref = {l["id_line"]: l for l in fetch("referentiel-des-lignes")}
zones = {z["zdcid"]: z for z in fetch("zones-de-correspondance")}
print("ZdC fields:", sorted(next(iter(zones.values()))))
arr_to_zda, zda_to_zdc = {}, {}
for r in fetch("relations"):
    if r["arrid"] and r["zdaid"]:
        arr_to_zda[r["arrid"]] = r["zdaid"]
    if r["zdaid"] and r["zdcid"]:
        zda_to_zdc[r["zdaid"]] = r["zdcid"]
for z in fetch("zones-d-arrets"):
    if z["zdcid"]:
        zda_to_zdc.setdefault(z["zdaid"], z["zdcid"])

lines, stations, skipped = {}, {}, collections.Counter()
for r in stop_lines:
    lid = r["id"].split(":")[-1]
    sid = r["stop_id"].split(":")[-1]
    zda = sid if "monomodalStopPlace" in r["stop_id"] else arr_to_zda.get(sid)
    zdc = zda_to_zdc.get(zda)
    mode = MODES.get(r["mode"])
    if not zdc or not mode:
        skipped[r["mode"]] += 1
        continue
    ref = line_ref.get(lid, {})
    lines.setdefault(lid, [lid, r["shortname"] or r["route_long_name"], mode,
                           ref.get("colourweb_hexa") or "555555", ref.get("textcolourweb_hexa") or "ffffff"])
    st = stations.setdefault(zdc, {"names": collections.Counter(), "towns": collections.Counter(),
                                   "pts": [], "lines": collections.defaultdict(set)})
    st["names"][r["stop_name"]] += 1
    st["towns"][r["nom_commune"] or ""] += 1
    st["pts"].append((float(r["stop_lat"]), float(r["stop_lon"])))
    st["lines"][lid].add(zda)

ordered = sorted(lines.values(), key=lambda l: (ORDER.index(l[2]), natural(l[1])))
index = {l[0]: i for i, l in enumerate(ordered)}
rows = []
for zdc, st in stations.items():
    n = len(st["pts"])
    name = zones.get(zdc, {}).get("zdcname") or st["names"].most_common(1)[0][0]
    rows.append([zdc, name, st["towns"].most_common(1)[0][0],
                 round(sum(p[0] for p in st["pts"]) / n, 5), round(sum(p[1] for p in st["pts"]) / n, 5),
                 sorted([index[l], sorted(z)] for l, z in st["lines"].items())])
rows.sort(key=lambda s: s[1])
OUT.write_text(json.dumps({"generated": datetime.date.today().isoformat(), "lines": ordered, "stations": rows},
                          ensure_ascii=False, separators=(",", ":")), encoding="utf-8")
print("lines", len(ordered), "stations", len(rows), "skipped", dict(skipped), "bytes", OUT.stat().st_size)
for s in rows:
    if s[1] in ("Châtelet", "Gare de Lyon", "Nation", "La Défense", "Châtelet - Les Halles", "Nangis"):
        print(s[:5], [(ordered[i][2], ordered[i][1], z) for i, z in s[5]][:14])
