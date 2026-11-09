package pt.ulisboa.fc.ppc.sudoku.io;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pt.ulisboa.fc.ppc.sudoku.io.Pools.Entry;
import pt.ulisboa.fc.ppc.sudoku.io.Pools.Thresholds;
import pt.ulisboa.fc.ppc.sudoku.model.DifficultyClass;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class PoolsTest {

    static final String P = ".5..83.17...1..4..3.4..56.8....3...9.9.8245....6....7...9....5...729..861.36.72.4";

    @TempDir
    Path tmp;

    @Test
    void thresholdsAreTheMedianAndNinetiethPercentile() {
        Thresholds t = Pools.thresholds(new long[] {10, 9, 8, 7, 6, 5, 4, 3, 2, 1});
        assertEquals(new Thresholds(5, 9), t);
    }

    @Test
    void boundariesBelongToTheLowerClass() {
        Thresholds t = new Thresholds(5, 9);
        assertEquals(DifficultyClass.EASY, t.classify(0));
        assertEquals(DifficultyClass.EASY, t.classify(5));
        assertEquals(DifficultyClass.MEDIUM, t.classify(6));
        assertEquals(DifficultyClass.MEDIUM, t.classify(9));
        assertEquals(DifficultyClass.HARD, t.classify(10));
    }

    @Test
    void buildsPoolsFromCalibrationAndReadsThemBack() throws IOException {
        Path csv = tmp.resolve("calibration.csv");
        StringBuilder sb = new StringBuilder("source,puzzle,nodes,guesses,time_ns\n");
        for (int g = 1; g <= 10; g++) sb.append("src").append(g).append(',').append(P).append(",99,").append(g).append(",1000\n");
        Files.writeString(csv, sb);

        Thresholds t = Pools.thresholds(Pools.calibrationGuesses(csv));
        Map<DifficultyClass, List<Entry>> pools = Pools.fromCalibration(csv, t);
        assertEquals(5, pools.get(DifficultyClass.EASY).size());
        assertEquals(4, pools.get(DifficultyClass.MEDIUM).size());
        assertEquals(1, pools.get(DifficultyClass.HARD).size());

        Pools.write(tmp.resolve("pools"), pools, t);
        assertEquals(pools, Pools.read(tmp.resolve("pools")));
        assertTrue(Files.readString(tmp.resolve("pools/thresholds.txt")).contains("easyMax=5"));
    }

    @Test
    void rejectsAFileWithTheWrongHeader() throws IOException {
        Path csv = Files.writeString(tmp.resolve("bad.csv"), "a,b,c\n");
        assertThrows(IllegalArgumentException.class, () -> Pools.calibrationGuesses(csv));
    }
}
