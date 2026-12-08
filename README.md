# Adaptive Granularity for Sudoku Solving

PPC project (Programação Paralela e Concorrente, FCUL, 2026/27).

A Java worker pool solves a stream of Sudoku puzzles. Every puzzle has the same size (81 cells), but solving times differ by more than four orders of magnitude, and the system cannot know a puzzle's cost before solving it. The study measures whether adapting granularity at runtime beats the best fixed setting.

Granularity has two directions, controlled by one knob **G** (a time):

- **Batching** (coarser): a worker takes as many requests as fit in G at the measured average cost, paying the queue's synchronization cost once per batch.
- **Splitting** (finer): a search that runs longer than G hands its untried branches to idle workers, so one hard puzzle is solved in parallel and does not block the easy ones.

The scheduler never sees a puzzle's difficulty: it only knows what it measures while running (solve times, queue length, latency).

## Research questions

1. Under a changing difficulty mix, does adapting G at runtime achieve lower p99 latency than the best single fixed G, at the same throughput, and does it protect easy puzzles from hard ones?
2. After a sudden burst of hard puzzles, how quickly does latency recover, and does G oscillate?
3. If the adaptive policy is tuned on one dataset, does it still choose good granularity on a dataset with a different difficulty distribution? (Planned, but not evaluated.)

## How it works

```
 Load generator ──requests──▶ Submission queue ──batch of up to G──▶ N worker threads ──▶ latency per class
 (open loop, Poisson          (ArrayBlockingQueue)                     │        ▲            (HdrHistogram)
  arrivals, intended                                          split    │        │ parts first
  send times)                                                          ▼        │
                                                                    Parts queue (sub-searches)
```

- **Solver** (`solver/`): bitmask board with exact undo, MRV heuristic, explicit search stack. A running search can hand the untried candidates of its shallowest level to another thread, and a handed-over part can be searched (and split again) like a whole puzzle.
- **Difficulty classes** (`experiment/Calibration`, `io/Pools`): every puzzle of a sample is solved alone and its number of guesses is recorded; EASY is up to the median, HARD above the 90th percentile. Classes describe what is hard for this solver (dataset ratings are not used) and are used only to build load mixes and to analyse results.
- **Load** (`load/`): the whole schedule is built before a run from a seed (same sequence for every policy); requests are sent on time even if the system falls behind, and latency is measured from the intended send time (no coordinated omission). A full queue drops a request instead of blocking.
- **Runtime** (`runtime/`): N platform threads; a policy (`policy/`) sets batch size and split budget from G. Completion of split requests uses a CAS (one winner) and a counter of outstanding parts (detects lost or unsolvable work); other parts are cancelled once the puzzle is solved.
- **Metrics** (`metrics/`): one HdrHistogram recorder per worker and difficulty class, with interval snapshots for time series.

## Requirements

- Java 21 (OpenJDK), Maven 3.9
- Bash with `curl`, `sha256sum` and `unzip` (Git Bash on Windows) to download the data
- Windows PowerShell for the experiment scripts

## Getting the data

```bash
bash scripts/download-data.sh
```

Downloads the datasets into `data/raw/` and checks their checksums. See [`data/README.md`](data/README.md) for sources, formats and licenses.

## Build and test

```bash
mvn test
```

Tests that use the real datasets are skipped if the data has not been downloaded.

## Reproducing the experiments

All commands run from the project folder, with `JAVA_HOME` pointing to a JDK 21. Build the classpath once:

```powershell
mvn -q compile dependency:build-classpath "-Dmdep.outputFile=target/classpath.txt"
$cp = "target\classes;" + (Get-Content target\classpath.txt -Raw).Trim()
$java = "$env:JAVA_HOME\bin\java.exe"
```

1. **Calibrate** (skip this step to reuse the committed pools of the paper; it overwrites them) the solving cost of a sample of puzzles (single thread), then build the difficulty pools:

   ```powershell
   & $java -cp $cp pt.ulisboa.fc.ppc.sudoku.experiment.Calibration   # data/pools/calibration.csv
   & $java -cp $cp pt.ulisboa.fc.ppc.sudoku.io.Pools                 # data/pools/{easy,medium,hard}.csv
   ```

2. **Run one experiment** (arguments are `key=value`; unknown keys are rejected):

   ```powershell
   & $java -Xms4g -Xmx4g -cp $cp pt.ulisboa.fc.ppc.sudoku.experiment.ExperimentRunner policy=fixedG g=1000000 mix=burst rate=2000 workers=8 seed=1
   ```

   | Key | Meaning | Default |
   | --- | --- | --- |
   | `policy` | `fixedG` (batching and splitting with grain G), `neverSplit` (batching only) or `aimd` (G changes at every controller tick, starting from `g`) | `fixedG` |
   | `g` | grain G in ns | `200000` |
   | `mix` | `easy`, `mixed` (85/10/5 % easy/medium/hard) or `burst` (hard burst of up to 3 s a third into the measured phase) | `mixed` |
   | `rate` | requests per second | `2000` |
   | `workers` | worker threads | `8` |
   | `warmup`, `measure` | durations in seconds | `10`, `30` |
   | `seed` | seed of the load schedule | `1` |
   | `queue` | submission queue capacity | `10000` |
   | `interval` | controller period and time-series interval in ms | `50` |
   | `order` | what a free worker takes first: `parts` (split parts) or `requests` | `parts` |
   | `direction` | AIMD only: `reversed`, `original` or `queue` (see `policy/Aimd.java`) | `reversed` |
   | `target`, `gmin`, `gmax`, `step` | AIMD only, in ns: target window p99 (must be above 0; `queue` does not use it), bounds and step of G | `0`, `100000`, `5000000`, `100000` |

3. **Run a grid** of experiments, one JVM per run, in a seeded shuffled order (an interrupted sweep resumes where it stopped):

   ```powershell
   powershell -ExecutionPolicy Bypass -File scripts\sweep.ps1 -Policy fixedG -Mixes burst -Rates 2000 -Gs 200000,1000000 -Seeds 1,2,3
   ```

4. **Rerun the paper's experiments**, one set at a time:

   | `-Set` | Runs | Time |
   | --- | --- | --- |
   | `pilot` | fixed G and AIMD, few seeds; gives the AIMD target (8 ms) | 30 min |
   | `main` | seeds 1–10: fixed G, never split, AIMD original and reversed | 6 h |
   | `eval` | seeds 11–20: AIMD queue against three fixed G | 1.5 h |
   | `overload` | seeds 21–30: every policy in a burst at 3000 req/s | 2.5 h |
   | `noinline` | `eval` and the 2000 req/s bursts of `main` (without never split), with the JVM option below | 2 h 40 min |
   | `overload-noinline` | `overload` with the JVM option below | 2.5 h |

   The `noinline` sets stop the JIT from inlining `splitShallowest` into the search loop (`-XX:CompileCommand=dontinline,...`). With the inlining, the JVM sometimes recompiles the loop into a version about twice as slow.

   ```powershell
   powershell -ExecutionPolicy Bypass -File scripts\paper-runs.ps1 -Set main
   ```

5. **Statistics and figures** (Python 3.11 with `pip install -r analysis/requirements.txt`):

   ```powershell
   python analysis/analyze.py      # analysis/out: summary.csv, tests.csv, fig_*.pdf, numbers.tex
   python analysis/recovery.py     # analysis/recovery.csv: recovery after the burst; needs all timelines, so rerun the sets first
   ```

### The paper's results

Committed in `results/`, one folder per set with its start time (`main-20261207-1804`, ...): `runs.csv`, `config/`, and the commit (`HEAD.txt`) and uncommitted change (`code.diff`) the set was run with. `jit-check-20261208` is the test of the JIT effect (2000 req/s bursts with and without the inlining). Of the timelines only the run in the G-over-time figure is committed; the recovery times computed from all of them are in `analysis/recovery.csv`. To analyse a rerun, put its folder name in `SETS` in `analysis/analyze.py`. The difficulty pools used are in `data/pools/`. Measurement PC: Intel Core Ultra 9 275HX, 32 GB, Windows 11, JDK 21.0.13, mains power, Windows Balanced plan in Best performance mode, runs pinned to the 8 P-cores plus one E-core for the load generator.

### Output (`results/`)

| File | Content |
| --- | --- |
| `runs.csv` | one row per run: configuration, sent / dropped / completed requests, overload flag, throughput, latency percentiles per difficulty class, batches, busy and queue time, splits, parts run, wasted search nodes |
| `timeline/<run>.csv` | G, queue length and per-class request count and p99 latency for every interval |
| `config/<run>.txt` | the full configuration of the run |
| `sweep.log` | progress of the sweeps |

A run is flagged as overloaded if a request was dropped, the queue did not drain, or it was more than half full at the end of the measured phase.

## Project layout

```
src/main/java/pt/ulisboa/fc/ppc/sudoku/
  model/       Puzzle, Request, RequestContext, PuzzleTask, AnalysisTag, DifficultyClass
  io/          dataset readers, difficulty pools
  solver/      Board, Solver (explicit-stack search, splitting), SolutionChecker
  load/        rate and mix patterns, Schedule, LoadGenerator
  policy/      Policy, CostEstimate, FixedG, NeverSplit, Aimd
  control/     Controller, MetricsSnapshot (the feedback loop of the adaptive policy)
  runtime/     Engine, Worker, SearchPart, PartOrder
  metrics/     LatencyRecorder
  experiment/  Calibration, RunConfig, ExperimentRunner
scripts/       download-data.sh, sweep.ps1, paper-runs.ps1
analysis/      analyze.py (statistics and figures), out/ (its output), recovery.py (recovery after the burst)
data/          README.md, pools/ (the difficulty pools used; raw data is downloaded, not versioned)
results/       the paper's run summaries (other result folders are not versioned)
```
