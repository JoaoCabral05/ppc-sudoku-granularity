"""Statistics, figures and the numbers quoted in the paper, from the committed results.

Usage (from the project folder):  python analysis/analyze.py [OUT_DIR]      (default: analysis/out)
Needs pandas, scipy and matplotlib (see analysis/requirements.txt).

Reads data/pools/calibration.csv, data/pools/thresholds.txt and six result sets (names in SETS):
  main      seeds 1-10: fixedG and neverSplit at 9 G, AIMD original and reversed (start G 1 ms)
  eval      seeds 11-20: fixedG at 100 us, 1 ms, 5 ms and AIMD queue (fresh seeds)
  overload  seeds 21-30: the burst at 3000 req/s, fixedG and neverSplit at 9 G, the three AIMD directions
  main-noinline, eval-noinline, overload-noinline   the 2000 req/s bursts of main, eval, and overload, again without JIT
            inlining of splitShallowest
Writes in OUT_DIR:
  summary.csv   per group: runs, overloaded runs, median p99 (all requests and per class) with a 95% bootstrap CI
  tests.csv     the comparisons: two-sided Mann-Whitney U, Holm-adjusted p within each experiment, Vargha-Delaney A12;
                and, as a check, the exact Wilcoxon test paired by seed over every run, overloaded ones included
  fig_*.pdf     the figures;  numbers.tex  LaTeX macros for the values quoted in the text
Overloaded runs are left out of latency statistics and counted per group.
Latencies in the tables are in ms. A12 = P(the first policy has the lower p99); 0.5 = no difference.
"""
import sys
from pathlib import Path

import matplotlib
matplotlib.use("Agg")
import matplotlib.pyplot as plt
import numpy as np
import pandas as pd
from scipy.stats import bootstrap, mannwhitneyu, wilcoxon

ROOT = Path(__file__).resolve().parent.parent
MIXES = ["easy", "mixed", "burst"]
CLASSES = ["easy", "medium", "hard"]
SETS = {"main": "main-20261207-1804", "eval": "eval-20261207-2347", "overload": "overload-20261208-0109",
        "main-noinline": "noinline-20261208-1011/main-burst", "eval-noinline": "noinline-20261208-1011/eval",
        "overload-noinline": "overload-noinline-20261208-1445"}
RNG = np.random.default_rng(2026)   # fixed, so the bootstrap CIs are the same on every run


def load(name):
    runs = pd.read_csv(ROOT / "results" / SETS[name] / "runs.csv")
    runs["label"] = [f"aimd-{d}" if p == "aimd" else f"{p}-{g / 1e3:g}us"
                     for p, d, g in zip(runs.policy, runs.direction, runs.g_ns)]
    runs["p99_ms"] = runs.all_p99_us / 1e3
    assert (runs.errors == 0).all(), "a run has solver errors: its results are invalid"
    assert (runs.groupby(["mix", "label"]).seed.agg(["size", "nunique"]) == 10).all(axis=None), "a group does not have 10 seeds"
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
        classes = {}
        for c in CLASSES:
            v = ok[f"{c}_p99_us"].dropna().to_numpy() / 1e3
            classes[f"{c}_p99_med"] = np.median(v) if len(v) else np.nan
            classes[f"{c}_p99_ci_lo"], classes[f"{c}_p99_ci_hi"] = ci(v)
        rows.append(dict(experiment=experiment, mix=mix, policy=label, g_ns=grp.g_ns.iloc[0], runs=len(grp),
                         overloaded=int(grp.overloaded.sum()), p99_med=ok.p99_ms.median(), p99_ci_lo=lo, p99_ci_hi=hi,
                         **classes, throughput_med=ok.throughput_per_s.median()))
    return pd.DataFrame(rows)


def a12(x, y):
    """Vargha-Delaney A12: probability that a value of x is lower than one of y (ties count half)."""
    x, y = np.asarray(x)[:, None], np.asarray(y)[None, :]
    return ((x < y).sum() + 0.5 * (x == y).sum()) / (x.size * y.size)


def holm(p):
    """The k-th smallest of m p-values is multiplied by (m - k + 1), kept monotone, capped at 1."""
    s = p.sort_values()
    return pd.Series(np.minimum(1, np.maximum.accumulate(s * np.arange(len(s), 0, -1))), index=s.index)


def tests(runs, pairs, experiment):
    rows = []
    for mix, a, b in pairs:
        x = runs[(runs.mix == mix) & (runs.label == a) & ~runs.overloaded].p99_ms
        y = runs[(runs.mix == mix) & (runs.label == b) & ~runs.overloaded].p99_ms
        # Every run, matched by seed: an overloaded run has the worst p99 anyway, so it counts as a loss.
        u, v = (runs[(runs.mix == mix) & (runs.label == l)].set_index("seed").p99_ms.sort_index() for l in (a, b))
        rows.append(dict(experiment=experiment, mix=mix, a=a, b=b, n_a=len(x), n_b=len(y), med_a=x.median(),
                         med_b=y.median(), U=mannwhitneyu(x, y).statistic, p=mannwhitneyu(x, y).pvalue, A12=a12(x, y),
                         wins_a=(u < v).sum(), p_paired=wilcoxon(u, v, method="exact").pvalue))
    t = pd.DataFrame(rows)
    t["p_holm"], t["p_paired_holm"] = holm(t.p), holm(t.p_paired)
    return t


def best_fixed(s, mix):
    f = s[(s.mix == mix) & s.policy.str.startswith("fixedG")]
    return f.loc[f.p99_med.idxmin(), "policy"]


def fig_ushape(s, path):
    """p99 against G on the three loads where it matters (the easy load is flat)."""
    split, batch, fixed = ("fixedG", "o-", "fixed G"), ("neverSplit", "s--", "never split"), ("fixedG", "^-", "fixed G, no inlining")
    panels = [("mixed, 2000 req/s", "mixed", [("main", *split), ("main", *batch)]),
              ("burst, 2000 req/s", "burst", [("main", *split), ("main", *batch), ("main-noinline", *fixed)]),
              ("burst, 3000 req/s", "burst", [("overload", *split), ("overload", *batch), ("overload-noinline", *fixed)])]
    fig, axes = plt.subplots(1, 3, figsize=(7.2, 2.4))
    for ax, (title, mix, lines) in zip(axes, panels):
        for experiment, policy, style, label in lines:
            d = s[(s.experiment == experiment) & (s.mix == mix) & s.policy.str.startswith(policy + "-")].sort_values("g_ns")
            ax.errorbar(d.g_ns / 1e6, d.p99_med, yerr=[d.p99_med - d.p99_ci_lo, d.p99_ci_hi - d.p99_med],
                        fmt=style, ms=3, lw=1, capsize=2, label=label)
        ax.set(xscale="log", title=title, xlabel="G (ms)")
        ax.set_yscale("log") if "burst, 2000" in title else ax.set_ylim(0)
        ax.legend(fontsize=6)
    axes[0].set_ylabel("p99 latency (ms)")
    fig.tight_layout()
    fig.savefig(path)
    plt.close(fig)


def fig_eval(runs, runs_noinline, path):
    labels = ["fixedG-100us", "fixedG-1000us", "fixedG-5000us", "aimd-queue"]
    names = ["G=100µs", "G=1ms", "G=5ms", "AIMD queue"]
    fig, axes = plt.subplots(1, 2, figsize=(3.4, 2.3))
    for ax, mix in zip(axes, ["mixed", "burst"]):
        for d, shift, color, name in ((runs, -0.2, "C0", "normal JVM"), (runs_noinline, 0.2, "C2", "no inlining")):
            ok = d[(d.mix == mix) & ~d.overloaded]
            ax.boxplot([ok[ok.label == l].p99_ms for l in labels], positions=np.arange(4) + shift, widths=0.3, manage_ticks=False,
                       flierprops=dict(ms=3, markeredgecolor=color), medianprops=dict(color="k"), boxprops=dict(color=color))
            ax.plot([], [], color=color, label=name)
        ax.set(title=mix, yscale="log" if mix == "burst" else "linear", xticks=range(4), xticklabels=names)
        ax.tick_params(axis="x", labelrotation=45, labelsize=6)
    axes[0].set_ylabel("p99 latency (ms)")
    axes[0].set_ylim(top=8.8)   # room for the legend
    axes[0].legend(fontsize=5, loc="upper left")
    fig.tight_layout()
    fig.savefig(path)
    plt.close(fig)


def fig_timeline(path):
    """G and queue length over time for the AIMD queue direction in one burst run (seed 11)."""
    t = pd.read_csv(next((ROOT / "results" / SETS["eval"] / "timeline").glob("aimd-*-burst-*-s11-*-dqueue-*.csv")))
    fig, ax = plt.subplots(figsize=(3.4, 2.0))
    ax.plot(t.t_s, t.g_ns / 1e6, lw=0.8, label="G")
    ax.set(xlabel="time (s)", ylabel="G (ms)", yscale="log")
    ax.axvspan(20, 23, color="0.85", label="hard burst")
    ax2 = ax.twinx()
    ax2.plot(t.t_s, t.queue_len, color="C1", lw=0.8)
    ax2.set_ylabel("queue length", color="C1")
    ax.legend(fontsize=6, loc="upper left")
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


def overload_pairs(s, experiment):
    """Each AIMD direction against the best fixed G and 1 ms, and splitting on or off at the best G."""
    best = best_fixed(s[s.experiment == experiment], "burst")
    pairs = [("burst", f"aimd-{d}", f) for d in ("original", "reversed", "queue") for f in dict.fromkeys([best, "fixedG-1000us"])]
    return pairs + [("burst", best, best.replace("fixedG", "neverSplit"))]


def noinline_tests(main_runs, eval_runs, over_runs, main_no, eval_no, over_no, pairs_eval, pairs_over_no):
    """The runs without inlining: the same comparisons, small G against 1 ms with and without it, and each policy against itself."""
    best = best_fixed(summary(main_no, "main-noinline"), "burst")
    aimd = [("burst", f"aimd-{d}", f) for d in ("original", "reversed") for f in dict.fromkeys([best, "fixedG-1000us"])]
    small = [("burst", f"fixedG-{g}us", "fixedG-1000us") for g in (20, 50, 100, 200, 500)]
    result = [tests(main_no, aimd, "main-noinline"), tests(eval_no, pairs_eval, "eval-noinline"),
              tests(main_runs, small, "small-G"), tests(main_no, small, "small-G-noinline"),
              tests(over_no, pairs_over_no, "overload-noinline"),
              tests(over_runs, small, "small-G-overload"), tests(over_no, small, "small-G-overload-noinline")]
    for name, before, after in (("main", main_runs, main_no), ("eval", eval_runs, eval_no), ("overload", over_runs, over_no)):
        both = pd.concat([before, after.assign(label=after.label + "-noinline")])
        pairs = [(mix, f"{l}-noinline", l) for mix, l in after.groupby(["mix", "label"]).groups]
        result.append(tests(both, pairs, f"inlining-{name}"))
    return result


def main(out):
    out = Path(out)
    out.mkdir(parents=True, exist_ok=True)
    main_runs, eval_runs, over_runs = load("main"), load("eval"), load("overload")
    s = pd.concat([summary(main_runs, "main"), summary(eval_runs, "eval"), summary(over_runs, "overload")])
    main_no, eval_no, over_no = load("main-noinline"), load("eval-noinline"), load("overload-noinline")
    s = pd.concat([s, summary(main_no, "main-noinline"), summary(eval_no, "eval-noinline"),
                   summary(over_no, "overload-noinline")])
    s.to_csv(out / "summary.csv", index=False, float_format="%.4g")

    sm = s[s.experiment == "main"]
    pairs_main = [(mix, aimd, other) for mix in MIXES for aimd in ("aimd-original", "aimd-reversed")
                  for other in dict.fromkeys([best_fixed(sm, mix), "fixedG-1000us"])]
    # Splitting on or off at the same G, for the G each mix does best with.
    pairs_main += [(mix, best_fixed(sm, mix), best_fixed(sm, mix).replace("fixedG", "neverSplit")) for mix in ("mixed", "burst")]
    pairs_eval = [(mix, "aimd-queue", f) for mix in MIXES for f in ("fixedG-100us", "fixedG-1000us", "fixedG-5000us")]
    t = pd.concat([tests(main_runs, pairs_main, "main"), tests(eval_runs, pairs_eval, "eval"), tests(over_runs, overload_pairs(s, "overload"), "overload")]
                  + noinline_tests(main_runs, eval_runs, over_runs, main_no, eval_no, over_no, pairs_eval,
                                     overload_pairs(s, "overload-noinline")))
    t.to_csv(out / "tests.csv", index=False, float_format="%.4g")

    calibration = pd.read_csv(ROOT / "data/pools/calibration.csv")
    th = dict(l.strip().split("=", 1) for l in open(ROOT / "data/pools/thresholds.txt") if "=" in l and not l.startswith("rule"))
    easy_max, medium_max = int(th["easyMax"]), int(th["mediumMax"])
    fig_ushape(s, out / "fig_ushape.pdf")
    fig_eval(eval_runs, eval_no, out / "fig_eval.pdf")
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
        "nRunsOverload": str(len(over_runs)),
        "nOverloaded": str(int(sum(r.overloaded.sum() for r in (main_runs, eval_runs, over_runs)))),
    }
    with open(out / "numbers.tex", "w", encoding="utf-8") as f:
        f.write("% Generated by analysis/analyze.py; do not edit.\n")
        f.writelines(f"\\newcommand{{\\{k}}}{{{v}}}\n" for k, v in macros.items())
    print(t[["experiment", "mix", "a", "b", "med_a", "med_b", "p", "p_holm", "A12", "wins_a", "p_paired_holm"]].to_string(index=False, float_format="%.4g"))
    print(f"wrote summary.csv, tests.csv, fig_*.pdf, numbers.tex to {out}")


if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv) > 1 else ROOT / "analysis/out")
