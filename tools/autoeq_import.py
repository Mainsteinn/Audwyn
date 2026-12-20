#!/usr/bin/env python3
"""Builds app/src/main/assets/autoeq.bin from a checkout of the AutoEq project.

Only the recommended result for each model is kept (results/README.md), which is the
measurement AutoEq itself ranks as the most accurate.

Usage: python3 tools/autoeq_import.py <autoeq-checkout> app/src/main/assets/autoeq.bin

With --alternates <file> it also writes the other measurements of the same models (another
source or rig), in the same format, for switching between them in the app.
"""
import re
import struct
import sys
import urllib.parse
from pathlib import Path

FILTER_TYPES = {"PK": 0, "LSC": 1, "HSC": 2}
FORMS = {"in-ear": 0, "over-ear": 1, "earbud": 2}
LINK = re.compile(r"^- \[(.+)\]\(\./(.+)\)$")
FILTER = re.compile(
    r"^Filter \d+: ON (PK|LSC|HSC) Fc ([\d.]+) Hz Gain ([-\d.]+) dB Q ([\d.]+)$")


def utf(s: str) -> bytes:
    b = s.encode("utf-8")
    if len(b) > 255:
        raise ValueError(f"name too long: {s}")
    return struct.pack(">B", len(b)) + b


def read_peq(peq: Path):
    preamp, filters = 0.0, []
    for row in peq.read_text(encoding="utf-8").splitlines():
        row = row.strip()
        if row.startswith("Preamp:"):
            preamp = float(row.split()[1])
            continue
        f = FILTER.match(row)
        if f:
            t, fc, gain, q = f.groups()
            filters.append((FILTER_TYPES[t], round(float(fc)), round(float(gain) * 10), round(float(q) * 100)))
    return preamp, filters


def write(out: Path, sources, entries) -> None:
    entries.sort(key=lambda e: e[0].lower())
    data = bytearray(b"TLEQ")
    data += struct.pack(">BH", 1, len(sources))
    for s in sources:
        data += utf(s)
    data += struct.pack(">I", len(entries))
    for name, src, form, pre, filters in entries:
        data += utf(name)
        data += struct.pack(">HBhB", src, form, pre, len(filters))
        for t, fc, gain, q in filters:
            data += struct.pack(">BHhH", t, min(fc, 65535), gain, min(q, 65535))
    out.write_bytes(bytes(data))
    print(f"{out.name}: {len(entries)} entries from {len(sources)} sources, {len(data)} bytes")


def main(root: Path, out: Path, alternates: Path | None = None) -> None:
    results = root / "results"
    sources: list[str] = []
    entries = []
    recommended: set[str] = set()
    for line in (results / "README.md").read_text(encoding="utf-8").splitlines():
        m = LINK.match(line.strip())
        if not m:
            continue
        name, rel = m.group(1), urllib.parse.unquote(m.group(2))
        folder = results / rel
        peq = folder / f"{folder.name} ParametricEQ.txt"
        if not peq.is_file():
            continue
        recommended.add(rel.strip("/"))
        source = rel.split("/")[0]
        rig = rel.split("/")[1].lower()
        form = next((v for k, v in FORMS.items() if k in rig), 3)
        preamp, filters = 0.0, []
        for row in peq.read_text(encoding="utf-8").splitlines():
            row = row.strip()
            if row.startswith("Preamp:"):
                preamp = float(row.split()[1])
                continue
            f = FILTER.match(row)
            if f:
                t, fc, gain, q = f.groups()
                filters.append((FILTER_TYPES[t], round(float(fc)), round(float(gain) * 10), round(float(q) * 100)))
        if not filters or len(filters) > 20:
            continue
        if source not in sources:
            sources.append(source)
        entries.append((name, sources.index(source), form, round(preamp * 10), filters))

    names = {e[0] for e in entries}
    write(out, sources, entries)
    if alternates is None:
        return

    alt_sources: list[str] = []
    alt = []
    for peq in sorted(results.glob("*/*/*/* ParametricEQ.txt")):
        folder = peq.parent
        rel = folder.relative_to(results).as_posix()
        if rel in recommended or folder.name not in names:
            continue
        source, rig = rel.split("/")[0], rel.split("/")[1].lower()
        form = next((v for k, v in FORMS.items() if k in rig), 3)
        preamp, filters = read_peq(peq)
        if not filters or len(filters) > 20:
            continue
        # A rig folder named only after the form ("in-ear") adds nothing; a named rig (GRAS, 5128) does.
        label = source if rig in FORMS else f"{source} · {rel.split('/')[1]}"
        if label not in alt_sources:
            alt_sources.append(label)
        alt.append((folder.name, alt_sources.index(label), form, round(preamp * 10), filters))
    write(alternates, alt_sources, alt)


if __name__ == "__main__":
    args = sys.argv[1:]
    alt = None
    if "--alternates" in args:
        i = args.index("--alternates")
        alt = Path(args[i + 1])
        del args[i:i + 2]
    main(Path(args[0]), Path(args[1]), alt)
