"""Turns the raw results into the small tables the figures plot, plus the numbers quoted in the text.

Usage (from the project folder):  python analysis/figure_data.py OUT_DIR

Reads data/pools/calibration.csv, data/pools/thresholds.txt and results/runs.csv. Writes, in OUT_DIR:
  spread.csv   histogram of single-thread solve times (log bins), split by difficulty class
  mixed.csv    p99 latency vs offered load for each fixed G, mixed load (median and range over seeds)
  burst.csv    easy-request p99 during a hard burst vs G, with and without splitting
  numbers.tex  LaTeX macros with the values quoted in the text
Only the standard library is used. Overloaded runs are left out of latency tables (written as nan).
"""
import csv
import math
import statistics
import sys
from collections import defaultdict
from pathlib import Path


def read_csv(path):
    with open(path, encoding="utf-8-sig", newline="") as f:
        return list(csv.DictReader(f))


def thresholds(path):
    values = dict(line.strip().split("=", 1) for line in open(path, encoding="utf-8") if "=" in line)
    return int(values["easyMax"]), int(values["mediumMax"])


def spread(calibration, easy_max, medium_max, bins_per_decade=6):
    """Counts of solve times per log-spaced bin, one column per difficulty class."""
    lo = math.floor(math.log10(min(float(r["time_ns"]) for r in calibration) / 1e3) * bins_per_decade)
    hi = math.ceil(math.log10(max(float(r["time_ns"]) for r in calibration) / 1e3) * bins_per_decade)
    counts = {k: [0, 0, 0] for k in range(lo, hi + 1)}
    for r in calibration:
        k = math.floor(math.log10(float(r["time_ns"]) / 1e3) * bins_per_decade)
        g = int(r["guesses"])
        counts[k][0 if g <= easy_max else 1 if g <= medium_max else 2] += 1
    return [(10 ** (k / bins_per_decade), *counts[k]) for k in range(lo, hi + 1)]


def med_range(values):
    if not values:
        return (math.nan, math.nan, math.nan)
    return (statistics.median(values), min(values), max(values))


def group(runs, key):
    out = defaultdict(list)
    for r in runs:
        out[key(r)].append(r)
    return out


def grain(g_ns):
    """A grain as LaTeX text with its unit, e.g. 2~ms or 200~$\mu$s."""
    return f"{g_ns / 1e6:g}~ms" if g_ns >= 1_000_000 else f"{g_ns / 1e3:g}~$\mu$s"


def fmt(v):
    return "nan" if isinstance(v, float) and math.isnan(v) else f"{v:.6g}"


def write(path, header, rows):
    with open(path, "w", encoding="utf-8", newline="") as f:
        f.write(" ".join(header) + "\n")
        for row in rows:
            f.write(" ".join(fmt(v) for v in row) + "\n")


def main(out):
    root = Path(__file__).resolve().parent.parent
    out = Path(out)
    out.mkdir(parents=True, exist_ok=True)
    calibration = read_csv(root / "data/pools/calibration.csv")
    easy_max, medium_max = thresholds(root / "data/pools/thresholds.txt")
    runs = read_csv(root / "results/runs.csv")
    ok = lambda r: r["overloaded"] == "false"

    write(out / "spread.csv", ["time_us", "easy", "medium", "hard"], spread(calibration, easy_max, medium_max))

    # Mixed load: p99 over all requests, per rate and G; a rate where every run overloaded is nan.
    mixed = [r for r in runs if r["mix"] == "mixed" and r["policy"] == "fixedG"]
    gs = sorted({int(r["g_ns"]) for r in mixed})
    rates = sorted({float(r["rate"]) for r in mixed})
    by = group(mixed, lambda r: (float(r["rate"]), int(r["g_ns"])))
    rows, overloaded_at = [], {}
    for rate in rates:
        row = [rate / 1000]
        for g in gs:
            rs = by.get((rate, g), [])
            if rs and not any(ok(r) for r in rs):
                overloaded_at.setdefault(g, rate)
            row += med_range([float(r["all_p99_us"]) / 1000 for r in rs if ok(r)])
        rows.append(row)
    header = ["rate_k"] + [f"{name}{g // 1000}" for g in gs for name in ("med", "lo", "hi")]
    write(out / "mixed.csv", header, rows)

    # Burst: easy-request p99 vs G, without (neverSplit) and with (fixedG) splitting.
    burst = [r for r in runs if r["mix"] == "burst" and ok(r)]
    by = group(burst, lambda r: (int(r["g_ns"]), r["policy"]))
    bgs = sorted({int(r["g_ns"]) for r in burst})
    rows, gains = [], {}
    for g in bgs:
        no = med_range([float(r["easy_p99_us"]) / 1000 for r in by.get((g, "neverSplit"), [])])
        yes = med_range([float(r["easy_p99_us"]) / 1000 for r in by.get((g, "fixedG"), [])])
        rows.append([g / 1000, *no, *yes])
        gains[g] = no[0] / yes[0]
    write(out / "burst.csv", ["g_us", "nomed", "nolo", "nohi", "splitmed", "splitlo", "splithi"], rows)

    times = sorted(float(r["time_ns"]) for r in calibration)
    best_g = max(gains, key=gains.get)
    worst_g = min(gains, key=gains.get)
    seeds = group(burst, lambda r: (int(r["g_ns"]), r["policy"]))
    macros = {
        "nPuzzles": f"{len(calibration):,}".replace(",", "\\,"),
        "minSolveUs": f"{times[0] / 1e3:.1f}",
        "maxSolveMs": f"{times[-1] / 1e6:.0f}",
        "spreadFactor": f"{round(times[-1] / times[0], -3):,.0f}".replace(",", "\\,"),
        "easyMax": str(easy_max),
        "mediumMax": f"{medium_max:,}".replace(",", "\\,"),
        "maxGuesses": f"{max(int(r['guesses']) for r in calibration):,}".replace(",", "\\,"),
        "burstBestG": grain(best_g),
        "burstBestGain": f"{gains[best_g]:.0f}",
        "burstWorstG": grain(worst_g),
        "burstWorstLoss": f"{1 / gains[worst_g]:.1f}",
        "burstMinSeeds": str(min(len(v) for v in seeds.values())),
        "burstMaxSeeds": str(max(len(v) for v in seeds.values())),
        "mixedSeeds": str(max(len(v) for v in group(mixed, lambda r: (r["rate"], r["g_ns"])).values())),
        "nRuns": str(len(runs)),
    }
    # LaTeX command names cannot contain digits, so the grains are named by order.
    for name, g in zip(("SmallG", "LargeG"), gs):
        if g in overloaded_at:
            macros[f"mixedOverload{name}"] = f"{overloaded_at[g] / 1000:.0f}"
    with open(out / "numbers.tex", "w", encoding="utf-8") as f:
        f.write("% Generated by analysis/figure_data.py; do not edit.\n")
        for name, value in macros.items():
            f.write(f"\\newcommand{{\\{name}}}{{{value}}}\n")
    print(f"wrote spread.csv, mixed.csv, burst.csv, numbers.tex to {out}")


if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    main(sys.argv[1])
