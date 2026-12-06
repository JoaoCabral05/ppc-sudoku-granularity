"""Statistics, figures and the numbers quoted in the paper, from the result folders of the paper (not versioned; produced by scripts/paper-runs.ps1).

Usage (from the project folder):  python analysis/analyze.py [OUT_DIR]      (default: analysis/out)
Needs pandas, scipy and matplotlib (see analysis/requirements.txt).

Reads data/pools/calibration.csv, data/pools/thresholds.txt and two result sets:
  results/main-0612  seeds 1-10: fixedG and neverSplit at 9 G, AIMD original and reversed (start G 1 ms)
  results/eval-v2    seeds 11-20: fixedG at 100 us, 1 ms, 5 ms and AIMD queue (fresh seeds, D35)
Writes in OUT_DIR:
  summary.csv   per group: runs, overloaded runs, median p99 (all and easy requests) with a 95% bootstrap CI
  tests.csv     the comparisons: two-sided Mann-Whitney U, Holm-adjusted p within each result set, Vargha-Delaney A12
  fig_*.pdf     the figures;  numbers.tex  LaTeX macros for the values quoted in the text
Overloaded runs are left out of latency statistics and counted per group (design 10.4).
Latencies in the tables are in ms. A12 = P(the first policy has the lower p99); 0.5 = no difference.
"""
import sys
from pathlib import Path

import matplotlib
matplotlib.use("Agg")
import matplotlib.pyplot as plt
import numpy as np
import pandas as pd
from scipy.stats import bootstrap, mannwhitneyu

ROOT = Path(__file__).resolve().parent.parent
MIXES = ["easy", "mixed", "burst"]
RNG = np.random.default_rng(2026)   # fixed, so the bootstrap CIs are the same on every run


def load(name):
    runs = pd.read_csv(ROOT / "results" / name / "runs.csv")
    runs["label"] = [f"aimd-{d}" if p == "aimd" else f"{p}-{g / 1e3:g}us"
                     for p, d, g in zip(runs.policy, runs.direction, runs.g_ns)]
    runs["p99_ms"] = runs.all_p99_us / 1e3
    runs["easy_p99_ms"] = runs.easy_p99_us / 1e3
    assert (runs.errors == 0).all(), "a run has solver errors: its results are invalid"
    return runs


def ci(values):
    if len(values) < 2:
        return np.nan, np.nan
    r = bootstrap((values,), np.median, n_resamples=10_000, confidence_level=0.95, method="percentile", random_state=RNG)
    return r.confidence_interval.low, r.confidence_interval.high


def summary(runs, experiment):
    rows = []
    for (mix, label), grp in runs.groupby(["mix", "label"]):
        ok = grp[~grp.overloaded]
        lo, hi = ci(ok.p99_ms.to_numpy())
        rows.append(dict(experiment=experiment, mix=mix, policy=label, g_ns=grp.g_ns.iloc[0], runs=len(grp),
                         overloaded=int(grp.overloaded.sum()), p99_med=ok.p99_ms.median(), p99_ci_lo=lo, p99_ci_hi=hi,
                         easy_p99_med=ok.easy_p99_ms.median(), throughput_med=ok.throughput_per_s.median()))
    return pd.DataFrame(rows)


def a12(x, y):
    """Vargha-Delaney A12: probability that a value of x is lower than one of y (ties count half)."""
    x, y = np.asarray(x)[:, None], np.asarray(y)[None, :]
    return ((x < y).sum() + 0.5 * (x == y).sum()) / (x.size * y.size)


def tests(runs, pairs, experiment):
    rows = []
    for mix, a, b in pairs:
        x = runs[(runs.mix == mix) & (runs.label == a) & ~runs.overloaded].p99_ms
        y = runs[(runs.mix == mix) & (runs.label == b) & ~runs.overloaded].p99_ms
        rows.append(dict(experiment=experiment, mix=mix, a=a, b=b, n_a=len(x), n_b=len(y), med_a=x.median(),
                         med_b=y.median(), U=mannwhitneyu(x, y).statistic, p=mannwhitneyu(x, y).pvalue, A12=a12(x, y)))
    t = pd.DataFrame(rows)
    # Holm: the k-th smallest of m p-values is multiplied by (m - k + 1), kept monotone, capped at 1.
    order = t.p.sort_values().index
    t.loc[order, "p_holm"] = np.minimum(1, np.maximum.accumulate(t.p[order] * np.arange(len(t), 0, -1)))
    return t


def best_fixed(s, mix):
    f = s[(s.mix == mix) & s.policy.str.startswith("fixedG")]
    return f.loc[f.p99_med.idxmin(), "policy"]


def fig_ushape(s, path):
    fig, axes = plt.subplots(1, 3, figsize=(7.2, 2.4))
    for ax, mix in zip(axes, MIXES):
        for policy, style in (("fixedG", "o-"), ("neverSplit", "s--")):
            d = s[(s.mix == mix) & s.policy.str.startswith(policy + "-")].sort_values("g_ns")
            if len(d):
                ax.errorbar(d.g_ns / 1e3, d.p99_med, yerr=[d.p99_med - d.p99_ci_lo, d.p99_ci_hi - d.p99_med],
                            fmt=style, ms=3, capsize=2, label="fixed G" if policy == "fixedG" else "batch only (no split)")
        for policy, color in (("aimd-original", "C2"), ("aimd-reversed", "C3")):
            v = s[(s.mix == mix) & (s.policy == policy)].p99_med
            ax.axhline(v.iloc[0], color=color, lw=1, ls=":", label=f"AIMD {policy[5:]}")
        ax.set(xscale="log", title=mix, xlabel="G (µs)")
    axes[0].set_ylabel("p99 latency (ms)")
    axes[1].legend(fontsize=6)   # the only panel with every line
    fig.tight_layout()
    fig.savefig(path)
    plt.close(fig)


def fig_eval(runs, path):
    labels = ["fixedG-100us", "fixedG-1000us", "fixedG-5000us", "aimd-queue"]
    names = ["G=100µs", "G=1ms", "G=5ms", "AIMD queue"]
    fig, axes = plt.subplots(1, 2, figsize=(3.4, 2.2))
    for ax, mix in zip(axes, ["mixed", "burst"]):
        ok = runs[(runs.mix == mix) & ~runs.overloaded]
        ax.boxplot([ok[ok.label == l].p99_ms for l in labels], tick_labels=names)
        ax.set_title(mix)
        ax.tick_params(axis="x", labelrotation=45, labelsize=6)
    axes[0].set_ylabel("p99 latency (ms)")
    fig.tight_layout()
    fig.savefig(path)
    plt.close(fig)


def fig_timeline(path):
    """G and queue length over time for the AIMD queue direction in one burst run (seed 11)."""
    t = pd.read_csv(next((ROOT / "results/eval-v2/timeline").glob("aimd-*-burst-*-s11-*-dqueue-*.csv")))
    fig, ax = plt.subplots(figsize=(3.4, 2.0))
    ax.plot(t.t_s, t.g_ns / 1e6, lw=0.8, label="G")
    ax.set(xlabel="time (s)", ylabel="G (ms)", yscale="log")
    ax.axvspan(20, 23, color="0.85", label="hard burst")
    ax2 = ax.twinx()
    ax2.plot(t.t_s, t.queue_len, color="C1", lw=0.8)
    ax2.set_ylabel("queue length", color="C1")
    ax.legend(fontsize=6, loc="upper right")
    fig.tight_layout()
    fig.savefig(path)
    plt.close(fig)


def fig_spread(calibration, easy_max, medium_max, path):
    t = calibration.time_ns / 1e3
    cls = np.select([calibration.guesses <= easy_max, calibration.guesses <= medium_max], ["easy", "medium"], "hard")
    bins = np.logspace(np.log10(t.min()), np.log10(t.max()), 40)
    fig, ax = plt.subplots(figsize=(3.4, 2.0))
    ax.hist([t[cls == c] for c in ("easy", "medium", "hard")], bins=bins, stacked=True, label=["easy", "medium", "hard"])
    ax.set(xscale="log", xlabel="single-thread solve time (µs)", ylabel="puzzles")
    ax.legend(fontsize=6)
    fig.tight_layout()
    fig.savefig(path)
    plt.close(fig)


def main(out):
    out = Path(out)
    out.mkdir(parents=True, exist_ok=True)
    main_runs, eval_runs = load("main-0612"), load("eval-v2")
    s = pd.concat([summary(main_runs, "main"), summary(eval_runs, "eval-v2")])
    s.to_csv(out / "summary.csv", index=False, float_format="%.4g")

    sm = s[s.experiment == "main"]
    pairs_main = [(mix, aimd, other) for mix in MIXES for aimd in ("aimd-original", "aimd-reversed")
                  for other in dict.fromkeys([best_fixed(sm, mix), "fixedG-1000us"])]
    # Splitting on or off at the same G, for the G each mix does best with.
    pairs_main += [(mix, best_fixed(sm, mix), best_fixed(sm, mix).replace("fixedG", "neverSplit")) for mix in ("mixed", "burst")]
    pairs_eval = [(mix, "aimd-queue", f) for mix in MIXES for f in ("fixedG-100us", "fixedG-1000us", "fixedG-5000us")]
    t = pd.concat([tests(main_runs, pairs_main, "main"), tests(eval_runs, pairs_eval, "eval-v2")])
    t.to_csv(out / "tests.csv", index=False, float_format="%.4g")

    calibration = pd.read_csv(ROOT / "data/pools/calibration.csv")
    th = dict(l.strip().split("=", 1) for l in open(ROOT / "data/pools/thresholds.txt") if "=" in l and not l.startswith("rule"))
    easy_max, medium_max = int(th["easyMax"]), int(th["mediumMax"])
    fig_ushape(sm, out / "fig_ushape.pdf")
    fig_eval(eval_runs, out / "fig_eval.pdf")
    fig_timeline(out / "fig_timeline.pdf")
    fig_spread(calibration, easy_max, medium_max, out / "fig_spread.pdf")

    macros = {
        "nPuzzles": f"{len(calibration):,}".replace(",", "\\,"),
        "minSolveUs": f"{calibration.time_ns.min() / 1e3:.1f}",
        "maxSolveMs": f"{calibration.time_ns.max() / 1e6:.0f}",
        "easyMax": str(easy_max),
        "mediumMax": f"{medium_max:,}".replace(",", "\\,"),
        "nRunsMain": str(len(main_runs)),
        "nRunsEval": str(len(eval_runs)),
        "nOverloaded": str(int(main_runs.overloaded.sum() + eval_runs.overloaded.sum())),
    }
    with open(out / "numbers.tex", "w", encoding="utf-8") as f:
        f.write("% Generated by analysis/analyze.py; do not edit.\n")
        f.writelines(f"\\newcommand{{\\{k}}}{{{v}}}\n" for k, v in macros.items())
    print(t[["experiment", "mix", "a", "b", "med_a", "med_b", "p", "p_holm", "A12"]].to_string(index=False, float_format="%.4g"))
    print(f"wrote summary.csv, tests.csv, fig_*.pdf, numbers.tex to {out}")


if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv) > 1 else ROOT / "analysis/out")
