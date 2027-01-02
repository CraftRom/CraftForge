#!/usr/bin/env python3
"""Малює емблему CraftForge з одного опису й оновлює всі її копії.

Запуск з кореня репозиторію: python3 tools/logo.py
Координати — зсув від осі симетрії (x = 54) на полі 108×108. Друга половина завжди віддзеркалена.
"""
import math
import re
from pathlib import Path

AXIS = 54
RES = Path("app/src/main/res/drawable")
SCENE = Path("app/src/main/java/com/craftforge/app/ui/intro/LogoParts.kt")

RING = (73.45, 8.31, 8.03)  # середина, піввісь x, піввісь y
SNOUT = (72.95, 6.6, 5.6)
NOSTRIL = (2.5, 72.72, 1.2, 2.58)  # зсув, середина, півосі
FACE_TOP, CHIN = 58.1, 78.7
FACE = [((15.7, FACE_TOP), (16.4, 60.9), (17.66, 63.0), (17.66, 66.1)), ((17.66, 66.1), (17.66, 72.9), (10.5, CHIN), (0, CHIN))]
BROW = ((3.95, 62.76, 0.34), (10.5, 60.16, 0.56))  # внутрішній і зовнішній кінці: x, y, радіус
PUPIL = (7.12, 0.95, 2.15)  # x на брові, відступ від неї, радіус


def n(v):
    return (f"{v:.2f}".rstrip("0").rstrip(".") or "0").replace("-0.00", "0")


class Shape:
    """Контур як перелік команд, щоб його можна було масштабувати й віддзеркалити."""

    def __init__(self, *commands):
        self.commands = commands

    def text(self, fit=lambda x, y: (x, y), size=1, side=1):
        out = []
        for name, *args in self.commands:
            if name == "A":
                rx, ry, large, sweep, x, y = args
                out.append("A" + ",".join([n(rx * size), n(ry * size), "0", str(large), str(sweep if side > 0 else 1 - sweep)]) + "," + ",".join(map(n, fit(AXIS + x * side, y))))
            else:
                points = [fit(AXIS + args[i] * side, args[i + 1]) for i in range(0, len(args), 2)]
                out.append(name + " ".join(f"{n(x)},{n(y)}" for x, y in points))
        return "".join(out)


def curve(points):
    return ("C", *[v for p in points[1:] for v in p])


def split(p, t):
    """Початок кривої Безьє до параметра t."""
    mid = lambda a, b: (a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t)
    a, b, c = mid(p[0], p[1]), mid(p[1], p[2]), mid(p[2], p[3])
    d, e = mid(a, b), mid(b, c)
    return p[0], a, d, mid(d, e)


def notch():
    """Де обідок п'ятака перетинає підборіддя."""
    low, high = 0.0, 1.0
    for _ in range(50):
        t = (low + high) / 2
        x, y = split(FACE[1], t)[3]
        outside = (x / RING[1]) ** 2 + ((y - RING[0]) / RING[2]) ** 2 > 1
        low, high = (t, high) if outside else (low, t)
    return split(FACE[1], low)


def mirrored(points):
    return [(-x, y) for x, y in reversed(points)]


def ellipse(x, y, rx, ry):
    return Shape(("M", x - rx, y), ("A", rx, ry, 1, 1, x + rx, y), ("A", rx, ry, 1, 1, x - rx, y), ("Z",))


def outline(side, chin):
    top, low = FACE[0], chin
    commands = [("M", -top[0][0], top[0][1]), ("L", *top[0]), curve(top), curve(low)]
    if low[3][0] > 0.01:
        commands.append(("A", RING[1], RING[2], 1, 0, -low[3][0], low[3][1]))
    return Shape(*commands, curve(mirrored(low)), curve(mirrored(top)), ("Z",))


def brow_edges():
    (x1, y1, r1), (x2, y2, r2) = BROW
    length = math.hypot(x2 - x1, y2 - y1)
    along, lean = math.atan2(y2 - y1, x2 - x1), math.asin((r2 - r1) / length)
    at = lambda x, y, r, a: (x + r * math.cos(a), y + r * math.sin(a))
    lower, upper = along + math.pi / 2 + lean, along - math.pi / 2 - lean
    return at(x1, y1, r1, lower), at(x2, y2, r2, lower), at(x2, y2, r2, upper), at(x1, y1, r1, upper)


def pupil_center():
    (x1, y1, _), (x2, y2, _) = BROW
    angle = math.atan2(y2 - y1, x2 - x1)
    y = y1 + (PUPIL[0] - x1) * math.tan(angle)
    return PUPIL[0] - PUPIL[1] * math.sin(angle), y + PUPIL[1] * math.cos(angle)


def brow(with_pupil):
    (_, _, r1), (_, _, r2) = BROW
    a, b, c, d = brow_edges()
    commands = [("M", *a)]
    if with_pupil:
        (cx, cy), r = pupil_center(), PUPIL[2]
        dx, dy = b[0] - a[0], b[1] - a[1]
        fx, fy = a[0] - cx, a[1] - cy
        qa, qb, qc = dx * dx + dy * dy, 2 * (fx * dx + fy * dy), fx * fx + fy * fy - r * r
        root = math.sqrt(qb * qb - 4 * qa * qc)
        t1, t2 = (-qb - root) / (2 * qa), (-qb + root) / (2 * qa)
        commands += [("L", a[0] + dx * t1, a[1] + dy * t1), ("A", r, r, 1, 0, a[0] + dx * t2, a[1] + dy * t2)]
    return Shape(*commands, ("L", *b), ("A", r2, r2, 1, 0, *c), ("L", *d), ("A", r1, r1, 1, 0, *a), ("Z",))


BAND = Shape(
    ("M", -17.1, 52.4), ("L", -2.7, 52.4), ("L", -2.4, 36.6), ("A", 2.4, 2.25, 0, 1, 2.4, 36.6), ("L", 2.7, 52.4), ("L", 17.1, 52.4),
    ("A", 1, 1.5, 0, 1, 18.1, 53.9), ("L", 18.1, 54.95), ("A", 1, 1.5, 0, 1, 17.1, 56.45), ("L", -17.1, 56.45),
    ("A", 1, 1.5, 0, 1, -18.1, 54.95), ("L", -18.1, 53.9), ("A", 1, 1.5, 0, 1, -17.1, 52.4), ("Z",)
)
DOME = Shape(("M", 4, 36.58), ("C", 7.96, 37.38, 14.27, 41.7, 16, 50.72), ("L", 4.38, 50.72), ("Z",))
HORN = Shape(
    ("M", 17.5, 49.45), ("C", 19.9, 48.3, 25.02, 43.9, 25.02, 37), ("C", 25.02, 34.1, 23.9, 31.4, 21.95, 29.35),
    ("C", 22.64, 37.48, 17.77, 40.36, 14, 41.64), ("C", 15.7, 44.23, 16.9, 46.6, 17.5, 49.45), ("Z",)
)
FACE_NOTCHED, FACE_FULL = outline(1, notch()), outline(1, FACE[1])
SNOUT_SHAPE = ellipse(0, *SNOUT)
NOSTRIL_SHAPE, EYE, BROW_SHAPE = ellipse(*NOSTRIL), brow(True), brow(False)


def head(**k):
    return FACE_NOTCHED.text(**k) + SNOUT_SHAPE.text(**k) + "".join(s.text(side=side, **k) for s in (NOSTRIL_SHAPE, EYE) for side in (1, -1))


def helmet(**k):
    return BAND.text(**k) + "".join(s.text(side=side, **k) for s in (DOME, HORN) for side in (1, -1))


def replace(path, pattern, values):
    text, values = path.read_text(), iter(values)
    path.write_text(re.sub(pattern, lambda m: m[1] + next(values) + m[2], text))


def fitted(size, x, y):
    return dict(fit=lambda px, py: ((px - AXIS) * size + x, (py - AXIS) * size + y), size=size)


if __name__ == "__main__":
    data = r'(android:pathData=")[^"]*(")'
    replace(RES / "ic_launcher_foreground.xml", data, [head() + helmet()])
    replace(RES / "splash_logo.xml", data, [head(), helmet()])
    small = fitted(0.431, 12, 12)
    replace(RES / "ic_logo.xml", data, [head(**small) + helmet(**small)])
    large = fitted(1.407, 54, 54)
    replace(Path("docs/logo.svg"), r'(<path[^>]* d=")[^"]*(")', [head(**large) + helmet(**large)])
    parts = dict(FACE=FACE_FULL, SNOUT=SNOUT_SHAPE, NOSTRIL=NOSTRIL_SHAPE, BROW=BROW_SHAPE, BAND=BAND, DOME=DOME, HORN=HORN)
    for name, shape in parts.items():
        replace(SCENE, rf'(const val {name} = ")[^"]*(")', [shape.text()])
    (x1, y1, _), (x2, y2, _) = BROW
    slope = (y2 - y1) / (x2 - x1)
    replace(SCENE, r"(val PUPIL_AT = Offset\()[^)]*(\))", [f"{n(AXIS + PUPIL[0])}f, {n(y1 + (PUPIL[0] - x1) * slope)}f"])
    replace(SCENE, r"(const val BROW_ANGLE = )[-.\d]*(f)", [n(math.degrees(math.atan(slope)))])
    replace(SCENE, r"(const val PUPIL_DROP = )[.\d]*(f)", [n(PUPIL[1])])
    replace(SCENE, r"(const val PUPIL_RADIUS = )[.\d]*(f)", [n(PUPIL[2])])
