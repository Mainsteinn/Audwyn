#!/usr/bin/env python3
"""Find the bytes that changed around each "# MARK:" in a Tunelace headset report.

Usage: python3 tools/log_diff.py report.txt [--key 3] [--window 8]

For every mark (Took one out, Put it back, ...) the script compares the messages the headset sent in the
seconds before the mark with those sent after it. Messages are grouped by their first --key bytes and their
length; for each group it prints the last message before and the first one after, with changed bytes in
[brackets]. Groups that only show up after the mark are listed as new. Repeating the same action (take out,
put back, take out again) and seeing the same byte flip each time is what identifies a sensor field.
"""
import argparse
import re
import sys

LINE = re.compile(r"^\s*(\d+(?:\.\d+)?)\s+([<>#])\s?(.*)$")


def parse(path):
    events = []
    with open(path, encoding="utf-8", errors="replace") as f:
        for raw in f:
            m = LINE.match(raw.rstrip("\n"))
            if not m:
                continue
            t, kind, text = float(m.group(1)), m.group(2), m.group(3)
            if kind == "#":
                if text.startswith("MARK:"):
                    events.append((t, "mark", text[5:].strip()))
                continue
            if kind != "<":
                continue
            text = re.sub(r"\s*…\(\+\d+\)$", "", text)
            data = [b for b in text.split() if re.fullmatch(r"[0-9a-fA-Fx]{2}", b)]
            if data:
                events.append((t, "in", [b.lower() for b in data]))
    return events


def show(packet, other):
    out = []
    for i, b in enumerate(packet):
        changed = other is not None and (i >= len(other) or other[i] != b)
        out.append(f"[{b}]" if changed else b)
    return " ".join(out)


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("report")
    ap.add_argument("--key", type=int, default=3, help="bytes that name a message type (default 3)")
    ap.add_argument("--window", type=float, default=8.0, help="seconds to look at on each side of a mark (default 8)")
    a = ap.parse_args()

    events = parse(a.report)
    marks = [(t, text) for t, kind, text in events if kind == "mark"]
    packets = [(t, data) for t, kind, data in events if kind == "in"]
    if not marks:
        sys.exit("No '# MARK:' lines found. Tap what you did in Settings › Headset details, then share the report again.")

    def group(p):
        return (tuple(p[: a.key]), len(p))

    for t, text in marks:
        before, after = {}, {}
        for pt, p in packets:
            g = group(p)
            if t - a.window <= pt < t:
                before[g] = p  # the last one before the mark
            elif t <= pt <= t + a.window and g not in after:
                after[g] = p  # the first one after it
        print(f"=== {t:.1f} s  {text}")
        found = False
        for g, p in after.items():
            old = before.get(g)
            if old is None:
                print(f"  new     {show(p, None)}")
                found = True
            elif old != p:
                print(f"  before  {show(old, p)}")
                print(f"  after   {show(p, old)}")
                found = True
        if not found:
            print("  nothing changed in this window")
        print()


if __name__ == "__main__":
    main()
