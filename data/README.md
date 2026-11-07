# Puzzle datasets

Downloaded on 07/11/2026. Files in `raw/` are never modified; generated files go in `pools/`.

**Format (all files):** one puzzle per line, 81 characters, row-major, `.` (or `0`) = empty cell. Lines starting with `#` are comments.

## raw/tdoku/ — from github.com/t-dillon/tdoku (`data.zip`, 73 MB; BSD-2-Clause license)

| File | Lines | Description (from the tdoku benchmarks README) | Use |
| --- | --- | --- | --- |
| `data/puzzles0_kaggle` | 100 002 | Sample of a Kaggle ML dataset; very easy (naked singles only) | easy pool |
| `data/puzzles1_unbiased` | 1 000 000 | Uniform sample of minimal puzzles; generally very easy | easy pool / RQ3 |
| `data/puzzles2_17_clue` | 49 162 | All known 17-clue puzzles (Gordon Royle + Enjoy Sudoku forum) | easy/medium pool |
| `data/puzzles3_magictour_top1465` | 1 468 | Older magictour list; moderately hard | medium pool |
| `data/puzzles4_forum_hardest_1905` | 2 135 373 | Enjoy Sudoku forum hardest list (SE rating > 10.0) | hard pool |
| `data/puzzles5_forum_hardest_1905_11+` | 48 766 | Subset with SE rating > 11.0 | hard pool |
| `data/puzzles6_forum_hardest_1106` | 377 | Puzzles that started forum "hardest" threads | hard pool / stress |
| `data/puzzles7_serg_benchmark` | 10 002 | Puzzles with 2+ solutions | **EXCLUDED** |
| `data/puzzles8_gen_puzzles` | 500 003 | Raw generator output, mostly unsolvable | **EXCLUDED** |

Line counts include comment lines. The extracted files take about 315 MB; `data.zip` is kept so they can be re-extracted.

## raw/sudoku-extreme/test.csv — Hugging Face `sapientinc/sudoku-extreme` (79 MB; no license stated)

CSV columns: `source,question,answer,rating`. 422 786 puzzles. `answer` = the solution (used in solver tests). `rating` = number of backtracks **tdoku** needed (a much stronger solver than ours, so ratings are compressed). The 719 MB train split was not downloaded.

Rating distribution in `test.csv` (computed 07/11/2026):

| source | n | p50 | p90 | p99 | max |
| --- | --- | --- | --- | --- | --- |
| puzzles0_kaggle | 9 954 | 0 | 0 | 0 | 0 |
| puzzles1_unbiased | 99 749 | 1 | 3 | 6 | 22 |
| puzzles2_17_clue | 4 855 | 0 | 1 | 6 | 63 |
| puzzles3_magictour_top1465 | 143 | 4 | 13 | 29 | 40 |
| puzzles4_forum_hardest_1905 | 209 601 | 25 | 60 | 112 | 385 |
| puzzles5_forum_hardest_1905_11+ | 4 887 | 30 | 68 | 125 | 232 |
| puzzles6_forum_hardest_1106 | 45 | 53 | 102 | 181 | 181 |
| 01_file1 | 93 552 | 26 | 52 | 90 | 289 |

**Rule:** these ratings (and source names) must never reach the scheduler; they are for building load mixes and for analysis only.

## raw/norvig/ — from norvig.com (9 KB)

`top95.txt` (95 hard puzzles) and `hardest.txt` (11), from Peter Norvig's essay "Solving Every Sudoku Puzzle". Used for demos and sanity checks.

## How to cite

tdoku (T. Dillon, github.com/t-dillon/tdoku); Hugging Face dataset `sapientinc/sudoku-extreme`; G. Royle's 17-clue collection; P. Norvig, "Solving Every Sudoku Puzzle".
