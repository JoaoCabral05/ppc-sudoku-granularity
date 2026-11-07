# Adaptive Granularity for Sudoku Solving

PPC project (Programação Paralela e Concorrente, FCUL, 2026/27).

A Java worker pool solves a stream of Sudoku puzzles. Every puzzle has the same size, but solving times differ by orders of magnitude, and the system cannot know a puzzle's cost before solving it. The study measures whether adapting granularity at runtime (batching easy puzzles, splitting hard ones into parallel sub-searches, based only on measured times) beats the best fixed setting.

## Requirements

- Java 17 (OpenJDK), Maven 3.9
- Bash with `curl`, `sha256sum` and `unzip` (Git Bash on Windows) to download the data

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
