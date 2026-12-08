"""RQ2: how each policy recovers from the bursts, and how G moves. Needs the full timelines (not in git).

Usage (from the project folder):  python analysis/recovery.py      writes analysis/recovery.csv, one row per run

recover_s   time from the end of the burst until the window p99 (median of 10 windows, 0.5 s) is back under twice
            its median in the 5 s before the burst
drain_s     time from the end of the burst until the last window with more requests queued than workers (8) before
            recovery; 0 = no backlog left when the burst ended
g_*         AIMD only: median, lowest and highest G in the 5 s before the burst, highest and lowest G from the start
            of the burst to 5 s after it, and how often G doubled (original: halved) in the 5 s before the burst
"""
import pandas as pd

from analyze import ROOT, SETS, load

START, END = 20, 23   # s since the start of the run: 10 s warm-up + 10 s calm, then 3 s of burst
rows = []
for name in ("main", "eval", "main-noinline", "eval-noinline", "overload", "overload-noinline"):
    for r in load(name).query("mix == 'burst'").itertuples():
        t = pd.read_csv(ROOT / "results" / SETS[name] / "timeline" / f"{r.run_id}.csv")
        calm = t[(t.t_s > START - 5) & (t.t_s <= START)]
        smooth = t.all_p99_us.rolling(10).median().shift(-9)   # over the 10 windows that start here
        back = t.t_s[(t.t_s > END) & (smooth <= 2 * calm.all_p99_us.median())].min()
        queued = t.t_s[(t.t_s > END) & (t.t_s <= back) & (t.queue_len > 8)].max()
        row = dict(experiment=name, policy=r.label, seed=r.seed, busy_ms=r.busy_ms, p99_ms=r.p99_ms,
                   recover_s=back - END, drain_s=0 if pd.isna(queued) else queued - END)
        if r.policy == "aimd":
            g = t[(t.t_s > START) & (t.t_s <= END + 5)].g_ns / 1e6
            ratio = calm.g_ns / calm.g_ns.shift()   # not the size of the change: 20 to 40 us is a doubling too
            jumps = (ratio <= 0.51).sum() if r.direction == "original" else (ratio >= 1.9).sum()
            row |= dict(g_calm_med=calm.g_ns.median() / 1e6, g_calm_min=calm.g_ns.min() / 1e6, g_calm_max=calm.g_ns.max() / 1e6,
                        g_burst_max=g.max(), g_burst_min=g.min(), g_calm_jumps=jumps)
        rows.append(row)
out = pd.DataFrame(rows)
out.to_csv(ROOT / "analysis/recovery.csv", index=False, float_format="%.4g")
print(out.drop(columns="seed").groupby(["experiment", "policy"]).median().to_string(float_format="%.3g"))
