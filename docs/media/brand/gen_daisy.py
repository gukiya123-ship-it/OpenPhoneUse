"""Source of the Daisy icon: the deep-teal tile, the seven aqua petals, the cream face.

Run it in this folder: `python3 gen_daisy.py`. It writes

  app/src/main/res/drawable-nodpi/ic_launcher_background.png
  app/src/main/res/drawable-nodpi/ic_launcher_foreground.png
  app/src/main/res/drawable-night-nodpi/ic_launcher_background.png
  app/src/main/res/drawable-night-nodpi/ic_launcher_foreground.png
  app/src/main/res/drawable/ic_launcher_monochrome.xml
  app/src/main/res/drawable/ic_stat_phoneuse.xml

and a `daisy-preview.png` next to this script. The values below are the ones Daisy.kt draws with, so the app's
mark, the launcher icon and the notification icon stay one drawing.

The silhouette is the new reference drawing (2026-12-11): seven rounded petals, no outline, measured off the
picture as a radius every 3 degrees around the face (a share of the face radius), so the petal widths and the
slight unevenness of the drawing survive the change of scale.
"""

import math
import os
from PIL import Image, ImageDraw

# ---- the drawing ---------------------------------------------------------------------------------------------------

DEEP = (0x03, 0x32, 0x41)     # the tile behind the flower, and the ink of the eyes and the smile
PETAL = (0x43, 0xEB, 0xD9)    # every petal, flat, no outline
FACE = (0xFC, 0xEC, 0xAE)     # the cream face

# The petal silhouette: the distance from the face's centre to the flower's edge, every 3 degrees counterclockwise
# from 3 o'clock, as a share of the face radius. Index 30 is the top of the flower.
PROFILE = (
    1.960, 2.148, 2.309, 2.433, 2.518, 2.572, 2.597, 2.596, 2.569, 2.513,
    2.436, 2.331, 2.198, 2.043, 1.863, 1.642, 1.530, 1.796, 2.045, 2.255,
    2.404, 2.514, 2.582, 2.617, 2.625, 2.605, 2.559, 2.496, 2.415, 2.317,
    2.201, 2.062, 1.904, 1.715, 1.499, 1.597, 1.765, 1.936, 2.084, 2.217,
    2.322, 2.396, 2.443, 2.472, 2.483, 2.473, 2.444, 2.392, 2.303, 2.177,
    2.003, 1.759, 1.541, 1.776, 1.983, 2.146, 2.287, 2.396, 2.486, 2.551,
    2.596, 2.607, 2.593, 2.545, 2.470, 2.357, 2.204, 1.979, 1.568, 1.525,
    1.770, 2.009, 2.218, 2.370, 2.470, 2.531, 2.561, 2.560, 2.525, 2.452,
    2.340, 2.196, 2.033, 1.851, 1.664, 1.482, 1.652, 1.895, 2.071, 2.216,
    2.327, 2.404, 2.454, 2.473, 2.464, 2.434, 2.372, 2.285, 2.170, 2.018,
    1.824, 1.586, 1.648, 1.881, 2.076, 2.239, 2.372, 2.467, 2.526, 2.559,
    2.559, 2.533, 2.472, 2.383, 2.269, 2.133, 1.968, 1.758, 1.530, 1.727,
)

PETAL_COUNT = 7
REACH = max(PROFILE)          # how far the petals reach, in face radii (the flower is 2 * REACH wide)

# The face, its eyes and its smile, in share of the face radius, with the centre at 0 and +y downwards. The right eye
# sits higher than the left and the smile climbs to the right: the drawing's own tilt, kept.
EYE_LEFT = (-0.415, -0.075, 0.168)    # x, y, radius
EYE_RIGHT = (0.446, -0.283, 0.160)
SMILE = (0.064, -0.195, 0.523, 35.4, 103.8, 0.145)   # centre x, centre y, radius, start deg, end deg, stroke

# The icon: the flower takes this share of the 108dp adaptive canvas (inside the 66dp safe zone), the way the
# launcher icon has always been drawn.
ICON_SHARE = 60.0 / 108.0


def outline_points(n=12):
    """The silhouette as a closed list of (x, y) points in face radii, 3 o'clock first, going up."""
    pts = []
    step = 360.0 / len(PROFILE)
    for i, r in enumerate(PROFILE):
        a = math.radians(i * step)
        pts.append((r * math.cos(a), -r * math.sin(a)))
    return pts


def smoothed_points(pts, per_segment=16):
    """Quadratic midpoints through the points: the same curve Compose draws, flattened for the raster."""
    n = len(pts)
    out = []
    t = [k / per_segment for k in range(per_segment)]
    for i in range(n):
        p0 = pts[i]
        p1 = pts[(i + 1) % n]
        mid0 = ((pts[(i - 1) % n][0] + p0[0]) / 2, (pts[(i - 1) % n][1] + p0[1]) / 2)
        mid1 = ((p0[0] + p1[0]) / 2, (p0[1] + p1[1]) / 2)
        for u in t:
            x = (1 - u) ** 2 * mid0[0] + 2 * (1 - u) * u * p0[0] + u ** 2 * mid1[0]
            y = (1 - u) ** 2 * mid0[1] + 2 * (1 - u) * u * p0[1] + u ** 2 * mid1[1]
            out.append((x, y))
    return out


def draw_flower(px, ss=4, face_radius=None, center=None, background=None):
    """An RGBA tile of `px` pixels. `face_radius` is in pixels of the finished tile."""
    s = px * ss
    img = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    cx, cy = (s / 2.0, s / 2.0) if center is None else (center[0] * ss, center[1] * ss)
    r = face_radius * ss
    if background:
        d.rectangle([0, 0, s, s], fill=background + (255,))

    def pt(p):
        return (cx + p[0] * r, cy + p[1] * r)

    d.polygon([pt(p) for p in smoothed_points(outline_points())], fill=PETAL + (255,))
    d.ellipse([cx - r, cy - r, cx + r, cy + r], fill=FACE + (255,))
    for ex, ey, er in (EYE_LEFT, EYE_RIGHT):
        d.ellipse([cx + (ex - er) * r, cy + (ey - er) * r, cx + (ex + er) * r, cy + (ey + er) * r], fill=DEEP + (255,))
    scx, scy, sr, a0, a1, sw = SMILE
    w = sw * r
    steps = 240
    for k in range(steps + 1):
        a = math.radians(a0 + (a1 - a0) * k / steps)
        x = cx + (scx + sr * math.cos(a)) * r
        y = cy + (scy + sr * math.sin(a)) * r
        d.ellipse([x - w / 2, y - w / 2, x + w / 2, y + w / 2], fill=DEEP + (255,))
    return img.resize((px, px), Image.LANCZOS)


# ---- the vector paths ----------------------------------------------------------------------------------------------

def f(v, digits=3):
    s = ("%." + str(digits) + "f") % v
    return s.rstrip("0").rstrip(".") if "." in s else s


def silhouette_path(cx, cy, r):
    """The petals as one closed path, quadratic midpoints through the profile, in viewport units."""
    pts = [(cx + p[0] * r, cy + p[1] * r) for p in outline_points()]
    n = len(pts)
    first = ((pts[-1][0] + pts[0][0]) / 2, (pts[-1][1] + pts[0][1]) / 2)
    out = ["M%s,%s" % (f(first[0]), f(first[1]))]
    for i in range(n):
        px, py = pts[i]
        nx, ny = pts[(i + 1) % n]
        out.append("Q%s,%s %s,%s" % (f(px), f(py), f((px + nx) / 2), f((py + ny) / 2)))
    out.append("Z")
    return "".join(out)


def circle_path(cx, cy, r):
    return "M%s,%sa%s,%s 0 1 0 %s,0a%s,%s 0 1 0 %s,0Z" % (
        f(cx - r), f(cy), f(r), f(r), f(2 * r), f(r), f(r), f(-2 * r))


def smile_path(cx, cy, face, stroke_units):
    """The smile as a band with round ends, so it reads as a line where the system paints one flat colour."""
    scx, scy, sr, a0, a1, sw = SMILE
    ox, oy = cx + scx * face, cy + scy * face
    rout, rin = (sr + sw / 2) * face, (sr - sw / 2) * face
    a0r, a1r = math.radians(a0), math.radians(a1)
    cap = stroke_units / 2
    def p(rad, a):
        return (ox + rad * math.cos(a), oy + rad * math.sin(a))
    ao, bo = p(rout, a0r), p(rout, a1r)
    bi, ai = p(rin, a1r), p(rin, a0r)
    large = 1 if abs(a1 - a0) > 180 else 0
    return (
        "M%s,%sA%s,%s 0 %d 1 %s,%sA%s,%s 0 0 1 %s,%sA%s,%s 0 %d 0 %s,%sA%s,%s 0 0 1 %s,%sZ" % (
            f(ao[0]), f(ao[1]), f(rout), f(rout), large, f(bo[0]), f(bo[1]),
            f(cap), f(cap), f(bi[0]), f(bi[1]),
            f(rin), f(rin), large, f(ai[0]), f(ai[1]),
            f(cap), f(cap), f(ao[0]), f(ao[1]),
        )
    )


def size(dp):
    """A dp or viewport figure: whole numbers without a trailing .0, others to two places."""
    return str(int(dp)) if float(dp).is_integer() else "%.2f" % dp


def vector(pixel_size, viewport, center, face):
    """One flat colour, with the eyes and the smile punched through: what the system tints.

    The petals' silhouette already covers the whole face (its edge never comes nearer than 1.48 face radii), so the
    face needs no subpath of its own: under evenOdd the eyes and the smile come out as holes.
    """
    petal = silhouette_path(center[0], center[1], face)
    eyes = "".join(
        circle_path(center[0] + e[0] * face, center[1] + e[1] * face, e[2] * face) for e in (EYE_LEFT, EYE_RIGHT)
    )
    smile = smile_path(center[0], center[1], face, SMILE[5] * face)
    d = petal + eyes + smile
    return f"""<?xml version="1.0" encoding="utf-8"?>
<!-- Daisy: seven petals round a face, with the tilted eyes and the smile punched out of one flat shape
     (evenOdd), so the system's tint still shows the face. Generated by gen_daisy.py. -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="{size(pixel_size)}dp"
    android:height="{size(pixel_size)}dp"
    android:viewportWidth="{size(viewport)}"
    android:viewportHeight="{size(viewport)}">
    <path
        android:fillColor="#FFFFFFFF"
        android:fillType="evenOdd"
        android:pathData="{d}" />
</vector>
"""


# ---- writing -------------------------------------------------------------------------------------------------------

def main():
    root = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", "..", ".."))
    res = os.path.join(root, "app", "src", "main", "res")

    # The adaptive layers are 432 px (108 dp at 4x); the flower takes ICON_SHARE of that width.
    side = 432
    face_px = side * ICON_SHARE / (2 * REACH)
    draw_flower(side, face_radius=face_px).save(
        os.path.join(res, "drawable-nodpi", "ic_launcher_foreground.png"))
    draw_flower(side, face_radius=face_px).save(
        os.path.join(res, "drawable-night-nodpi", "ic_launcher_foreground.png"))
    for folder in ("drawable-nodpi", "drawable-night-nodpi"):
        Image.new("RGB", (side, side), DEEP).save(os.path.join(res, folder, "ic_launcher_background.png"))

    viewport = 108.0
    face_v = viewport * ICON_SHARE / (2 * REACH)
    open(os.path.join(res, "drawable", "ic_launcher_monochrome.xml"), "w", encoding="utf8", newline="\n").write(
        vector(24, viewport, (viewport / 2, viewport / 2), face_v))
    open(os.path.join(res, "drawable", "ic_stat_phoneuse.xml"), "w", encoding="utf8", newline="\n").write(
        vector(5.33, 24.0, (12.0, 12.0), 24.0 * ICON_SHARE / (2 * REACH)))

    draw_flower(1024, face_radius=1024 * ICON_SHARE / (2 * REACH), background=DEEP).save(
        os.path.join(os.path.dirname(__file__), "daisy-preview.png"))
    print("daisy: wrote the launcher layers, the two vectors and daisy-preview.png")


if __name__ == "__main__":
    main()
