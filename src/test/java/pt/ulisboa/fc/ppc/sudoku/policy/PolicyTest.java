package pt.ulisboa.fc.ppc.sudoku.policy;

import org.junit.jupiter.api.Test;
import pt.ulisboa.fc.ppc.sudoku.model.Puzzle;
import pt.ulisboa.fc.ppc.sudoku.model.Request;

import static org.junit.jupiter.api.Assertions.*;

class PolicyTest {

    static CostEstimate costOf(long ns) {
        CostEstimate c = new CostEstimate();
        c.add(ns);
        return c;
    }

    @Test
    void firstSampleIsTheAverageThenRecentSamplesWeighMore() {
        CostEstimate c = new CostEstimate();
        assertFalse(c.known());
        c.add(1_000);
        assertEquals(1_000, c.averageNs());
        c.add(11_000);                       // 0.1 * 11000 + 0.9 * 1000
        assertEquals(2_000, c.averageNs(), 1e-9);
    }

    @Test
    void averageFollowsAChangeInCostWithinAFewDozenSamples() {
        CostEstimate c = new CostEstimate();
        for (int i = 0; i < 1_000; i++) c.add(5_000);         // easy puzzles
        for (int i = 0; i < 30; i++) c.add(2_000_000);        // then hard ones
        assertTrue(c.averageNs() > 0.9 * 2_000_000, "average " + c.averageNs());
    }

    @Test
    void batchIsGrainOverCostWithinOneAndMax() {
        assertEquals(40, Policy.batchFor(200_000, costOf(5_000)));        // 200 us / 5 us
        assertEquals(1, Policy.batchFor(200_000, costOf(2_000_000)));     // a puzzle costs more than G
        assertEquals(Policy.MAX_BATCH, Policy.batchFor(10_000_000, costOf(1_000)));
        assertEquals(1, Policy.batchFor(200_000, new CostEstimate()));    // nothing measured yet
    }

    @Test
    void fixedGSplitsAfterGAndNeverSplitDoesNot() {
        Request r = Request.of(1, Puzzle.parse(".".repeat(81)), 0, null);
        assertEquals(500_000, new FixedG(500_000).splitBudgetNs(r));
        assertEquals(Long.MAX_VALUE, new NeverSplit(500_000).splitBudgetNs(r));
        assertEquals(40, new NeverSplit(200_000).batchSize(costOf(5_000)));
    }

    @Test
    void grainMustBePositive() {
        assertThrows(IllegalArgumentException.class, () -> new FixedG(0));
        assertThrows(IllegalArgumentException.class, () -> new NeverSplit(-1));
    }
}
