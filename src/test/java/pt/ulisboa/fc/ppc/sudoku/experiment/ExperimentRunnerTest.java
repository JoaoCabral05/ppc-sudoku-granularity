package pt.ulisboa.fc.ppc.sudoku.experiment;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pt.ulisboa.fc.ppc.sudoku.io.Pools.Entry;
import pt.ulisboa.fc.ppc.sudoku.model.DifficultyClass;
import pt.ulisboa.fc.ppc.sudoku.model.Puzzle;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ExperimentRunnerTest {

    @TempDir
    Path tmp;

    /** Small real pools: an easy puzzle and a moderately hard one. */
    static Map<DifficultyClass, List<Entry>> pools() {
        Puzzle easy = Puzzle.parse(".5..83.17...1..4..3.4..56.8....3...9.9.8245....6....7...9....5...729..861.36.72.4");
        Puzzle hard = Puzzle.parse("85...24..72......9..4.........1.7..23.5...9...4...........8..7..17..........36.4.");
        Map<DifficultyClass, List<Entry>> p = new EnumMap<>(DifficultyClass.class);
        p.put(DifficultyClass.EASY, List.of(new Entry(easy, 0, "test")));
        p.put(DifficultyClass.MEDIUM, List.of(new Entry(easy, 0, "test")));
        p.put(DifficultyClass.HARD, List.of(new Entry(hard, 1, "test")));
        return p;
    }

    @Test
    void shortRunWritesSummaryTimelineAndConfig() throws Exception {
        RunConfig c = RunConfig.parse("workers=4", "rate=2000", "mix=mixed", "warmup=0.3", "measure=1", "interval=100");
        ExperimentRunner.Result r = ExperimentRunner.run(c, pools(), tmp);

        assertFalse(r.overloaded());
        assertEquals(0, r.dropped());
        assertEquals(r.sent(), r.completed());
        assertEquals(2600, r.sent(), 300);                       // about rate x 1.3 s

        List<String> runs = Files.readAllLines(tmp.resolve("runs.csv"));
        assertEquals(ExperimentRunner.RUNS_HEADER, runs.get(0));
        assertEquals(2, runs.size());
        assertEquals(ExperimentRunner.RUNS_HEADER.split(",").length, runs.get(1).split(",", -1).length);

        List<String> timeline = Files.readAllLines(tmp.resolve("timeline/" + c.id() + ".csv"));
        assertEquals(ExperimentRunner.TIMELINE_HEADER, timeline.get(0));
        assertTrue(timeline.size() > 8, "about 13 ticks of 100 ms, got " + (timeline.size() - 1));
        for (String row : timeline.subList(1, timeline.size())) {
            String[] cells = row.split(",", -1);
            assertEquals(ExperimentRunner.TIMELINE_HEADER.split(",").length, cells.length);
            assertEquals("200000", cells[1], "G of the default fixedG run");
        }
        assertTrue(Files.readAllLines(tmp.resolve("config/" + c.id() + ".txt")).contains("rate=2000.0"));
    }

    @Test
    void aimdRunLogsItsSettingsAndKeepsGWithinBounds() throws Exception {
        RunConfig c = RunConfig.parse("policy=aimd", "g=1000000", "target=20000000", "gmin=200000", "gmax=4000000",
                "workers=4", "rate=2000", "mix=burst", "warmup=0.3", "measure=1.5");
        ExperimentRunner.Result r = ExperimentRunner.run(c, pools(), tmp);
        assertEquals(r.sent(), r.completed());

        String[] header = ExperimentRunner.RUNS_HEADER.split(",");
        String[] row = Files.readAllLines(tmp.resolve("runs.csv")).get(1).split(",", -1);
        assertEquals("reversed", row[List.of(header).indexOf("direction")]);
        assertEquals("20000000", row[List.of(header).indexOf("target_ns")]);

        List<String> timeline = Files.readAllLines(tmp.resolve("timeline/" + c.id() + ".csv"));
        for (String line : timeline.subList(1, timeline.size())) {
            long g = Long.parseLong(line.split(",")[1]);
            assertTrue(g >= 200_000 && g <= 4_000_000, "G out of bounds: " + g);
        }
    }

    @Test
    void anOldSummaryHeaderIsRejectedBeforeTheRunStarts() throws Exception {
        Files.write(tmp.resolve("runs.csv"), List.of("run_id,policy"));
        RunConfig c = RunConfig.parse("workers=2", "rate=500", "mix=easy", "warmup=0", "measure=5");
        long t0 = System.nanoTime();
        assertThrows(IllegalStateException.class, () -> ExperimentRunner.run(c, pools(), tmp));
        assertTrue(System.nanoTime() - t0 < 2_000_000_000L, "must fail before the 5 s run, not after it");
        assertFalse(Files.exists(tmp.resolve("config/" + c.id() + ".txt")));
    }

    @Test
    void secondRunAppendsToTheSameSummary() throws Exception {
        RunConfig a = RunConfig.parse("workers=2", "rate=500", "mix=easy", "warmup=0", "measure=0.5", "seed=1");
        RunConfig b = RunConfig.parse("workers=2", "rate=500", "mix=easy", "warmup=0", "measure=0.5", "seed=2");
        ExperimentRunner.run(a, pools(), tmp);
        ExperimentRunner.run(b, pools(), tmp);
        assertEquals(3, Files.readAllLines(tmp.resolve("runs.csv")).size());
    }
}
