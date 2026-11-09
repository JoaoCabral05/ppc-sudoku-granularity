package pt.ulisboa.fc.ppc.sudoku.model;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class RequestTest {

    static final Puzzle P = Puzzle.parse(".".repeat(81));

    @Test
    void ofCreatesAFreshContext() {
        AnalysisTag tag = new AnalysisTag(DifficultyClass.HARD, "puzzles2_17_clue");
        Request r = Request.of(7, P, 123L, tag);
        assertEquals(7, r.id());
        assertSame(P, r.puzzle());
        assertEquals(123L, r.intendedSendNs());
        assertEquals(tag, r.tag());
        assertEquals(1, r.ctx().outstandingParts());
        assertNotSame(r.ctx(), Request.of(8, P, 124L, tag).ctx());
    }

    @Test
    void theSchedulerViewExposesNoDifficulty() {
        // The scheduler only gets PuzzleTask; it must offer nothing beyond id and puzzle.
        PuzzleTask task = Request.of(1, P, 0, new AnalysisTag(DifficultyClass.EASY, "x"));
        assertEquals(1, task.id());
        String[] methods = Arrays.stream(PuzzleTask.class.getMethods()).map(Method::getName).sorted().toArray(String[]::new);
        assertArrayEquals(new String[] {"id", "puzzle"}, methods);
    }
}
