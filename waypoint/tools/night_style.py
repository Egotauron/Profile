#!/usr/bin/env python3
"""Builds the app's night map style from OpenFreeMap's "dark" style.

OpenFreeMap's dark style draws roads almost black on a black background (#181818 on #0c0c0c),
so streets off your route are hard to see while navigating. This repaints roads, paths,
railways and street names in readable greys (brighter for bigger roads) and leaves everything
else as it is. Tiles, fonts and icons still come from OpenFreeMap.

A second version, "navy", is the same map with its greys turned dark blue and slightly lifted.

    python3 tools/night_style.py   # writes night.json and night_navy.json in app/src/main/assets/styles
"""
import colorsys
import json
import pathlib
import re
import urllib.request

SOURCE = "https://tiles.openfreemap.org/styles/dark"
OUT = pathlib.Path(__file__).resolve().parent.parent / "app/src/main/assets/styles/night.json"

# layer id -> paint changes. Background is rgb(12,12,12), buildings rgb(10,10,10).
PAINT = {
    # Footpaths: halfway between the side streets (#41464d) and the background (#0c0c0c).
    "highway_path": {"line-color": "#272a2d", "line-opacity": 1},
    "highway_minor": {"line-color": "#41464d", "line-opacity": 1},
    "highway_major_casing": {"line-color": "rgba(110,116,124,0.9)"},
    "highway_major_inner": {"line-color": "#4a5058"},
    "highway_major_subtle": {"line-color": "#4a4f56"},
    "highway_motorway_casing": {"line-color": "rgba(130,136,144,0.9)"},
    "highway_motorway_subtle": {"line-color": "#4a4f56"},
    "road_pier": {"line-color": "#33373c"},
    "aeroway-taxiway": {"line-color": "#33373c"},
    "railway": {"line-color": "#3d4146"},
    "railway_minor": {"line-color": "#3d4146"},
    "railway_transit": {"line-color": "#3d4146"},
    "highway_name_other": {"text-color": "#a3a9b0", "text-halo-color": "rgba(0,0,0,0.9)", "text-halo-width": 1.2},
    "highway_name_motorway": {"text-color": "#b4bac1"},
}


def build(style: dict) -> dict:
    found = set()
    for layer in style["layers"]:
        changes = PAINT.get(layer["id"])
        if changes:
            layer.setdefault("paint", {}).update(changes)
            found.add(layer["id"])
        # Motorways: keep the low-zoom fade, but end on grey instead of black.
        if layer["id"] == "highway_motorway_inner":
            layer["paint"]["line-color"] = ["interpolate", ["linear"], ["zoom"], 5.8, "hsla(0,0%,85%,0.53)", 6, "#565c64"]
            found.add(layer["id"])
    missing = set(PAINT) - found
    if missing:
        raise SystemExit(f"OpenFreeMap's dark style no longer has layers {sorted(missing)}; update PAINT.")
    style["name"] = "Waypoint night (OpenFreeMap dark, readable roads)"
    return style


COLOUR = re.compile(r"#[0-9a-fA-F]{3}(?:[0-9a-fA-F]{3})?$|(rgb|hsl)a?\(.*\)$")


def rgba(text: str) -> tuple:
    """A CSS colour as red, green, blue (0-1) and alpha."""
    if text.startswith("#"):
        digits = text[1:] if len(text) == 7 else "".join(c * 2 for c in text[1:])
        return (*(int(digits[i:i + 2], 16) / 255 for i in (0, 2, 4)), 1.0)
    kind, inner = text.split("(", 1)
    n = [float(x.strip().rstrip("%")) for x in inner.rstrip(")").split(",")]
    alpha = n[3] if len(n) > 3 else 1.0
    if kind.startswith("rgb"):
        return (n[0] / 255, n[1] / 255, n[2] / 255, alpha)
    return (*colorsys.hls_to_rgb(n[0] / 360, n[2] / 100, n[1] / 100), alpha)


def navy(style):
    """Every grey as a dark blue of the same standing; colours that aren't grey stay."""
    if isinstance(style, dict):
        return {k: navy(v) for k, v in style.items()}
    if isinstance(style, list):
        return [navy(v) for v in style]
    if not isinstance(style, str) or not COLOUR.match(style):
        return style
    r, g, b, alpha = rgba(style)
    if max(r, g, b) - min(r, g, b) > 0.12:
        return style
    light = (max(r, g, b) + min(r, g, b)) / 2
    # Backgrounds take the most blue; names stay nearly white.
    r, g, b = colorsys.hls_to_rgb(218 / 360, light + 0.055 * (1 - light), 0.36 * (1 - light) ** 1.5)
    return f"rgba({round(r * 255)},{round(g * 255)},{round(b * 255)},{alpha:g})"


if __name__ == "__main__":
    request = urllib.request.Request(SOURCE, headers={"User-Agent": "waypoint-style-builder"})
    with urllib.request.urlopen(request, timeout=30) as r:
        style = json.load(r)
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(json.dumps(build(style), separators=(",", ":")))
    blue = navy(json.loads(OUT.read_text()))
    blue["name"] = "Waypoint navy (OpenFreeMap dark, readable roads, in blue)"
    (OUT.parent / "night_navy.json").write_text(json.dumps(blue, separators=(",", ":")))
    print(f"wrote {OUT} ({OUT.stat().st_size} bytes)")
