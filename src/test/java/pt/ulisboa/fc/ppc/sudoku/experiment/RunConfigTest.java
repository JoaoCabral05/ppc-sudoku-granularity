package pt.ulisboa.fc.ppc.sudoku.experiment;

import org.junit.jupiter.api.Test;
import pt.ulisboa.fc.ppc.sudoku.policy.Aimd;
import pt.ulisboa.fc.ppc.sudoku.policy.FixedG;
import pt.ulisboa.fc.ppc.sudoku.policy.NeverSplit;
import pt.ulisboa.fc.ppc.sudoku.runtime.PartOrder;

import static org.junit.jupiter.api.Assertions.*;

class RunConfigTest {

    @Test
    void defaultsAreUsedForMissingKeys() {
        RunConfig c = RunConfig.parse();
        assertEquals("fixedG", c.policy());
        assertEquals(200_000, c.gNs());
        assertEquals(8, c.workers());
        assertEquals("mixed", c.mix());
        assertInstanceOf(FixedG.class, c.newPolicy());
    }

    @Test
    void partOrderIsParsedAndUnknownOrdersAreRejected() {
        assertEquals(PartOrder.PARTS_FIRST, RunConfig.parse().partOrder());
        assertEquals(PartOrder.REQUESTS_FIRST, RunConfig.parse("order=requests").partOrder());
        assertThrows(IllegalArgumentException.class, () -> RunConfig.parse("order=sideways"));
    }

    @Test
    void argumentsOverrideDefaults() {
        RunConfig c = RunConfig.parse("policy=neverSplit", "g=50000", "workers=4", "mix=burst", "seed=7");
        assertInstanceOf(NeverSplit.class, c.newPolicy());
        assertEquals(50_000, c.gNs());
        assertEquals(4, c.workers());
        assertEquals("neverSplit-g50000-burst-r2000-w4-s7-wu10-m30-q10000-oparts", c.id());
        assertTrue(c.describe().contains("seed=7"));
    }

    @Test
    void runsThatDifferOnlyInLengthOrQueueGetDifferentNames() {
        String base = RunConfig.parse().id();
        assertNotEquals(base, RunConfig.parse("measure=60").id());
        assertNotEquals(base, RunConfig.parse("warmup=20").id());
        assertNotEquals(base, RunConfig.parse("queue=500").id());
    }

    @Test
    void typosAndBadValuesAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> RunConfig.parse("worker=4"));
        assertThrows(IllegalArgumentException.class, () -> RunConfig.parse("mix=hard"));
        assertThrows(IllegalArgumentException.class, () -> RunConfig.parse("policy=aimd"));
        assertThrows(IllegalArgumentException.class, () -> RunConfig.parse("g=0"));
        assertThrows(IllegalArgumentException.class, () -> RunConfig.parse("nokey"));
    }

    @Test
    void aimdNeedsATargetAndNamesEverySettingThatChangesItsResult() {
        assertThrows(IllegalArgumentException.class, () -> RunConfig.parse("policy=aimd", "g=1000000"));
        assertThrows(IllegalArgumentException.class,
                () -> RunConfig.parse("policy=aimd", "g=1000000", "target=20000000", "direction=sideways"));

        RunConfig c = RunConfig.parse("policy=aimd", "g=1000000", "target=20000000", "direction=original");
        Aimd a = assertInstanceOf(Aimd.class, c.newPolicy());
        assertEquals("aimd-original", a.name());
        assertEquals(1_000_000, a.grainNs());
        assertTrue(c.id().endsWith("-doriginal-L20000000-gmin100000-gmax5000000-a100000-i50"), c.id());
        assertNotEquals(c.id(), RunConfig.parse("policy=aimd", "g=1000000", "target=20000000",
                "direction=original", "interval=100").id());
        assertTrue(c.describe().contains("target=20000000"));
    }

    @Test
    void queueDirectionGetsTheWorkerCount() {
        RunConfig c = RunConfig.parse("policy=aimd", "g=1000000", "target=20000000", "direction=queue", "workers=8");
        Aimd a = assertInstanceOf(Aimd.class, c.newPolicy());
        assertEquals("aimd-queue", a.name());
        assertTrue(c.id().contains("-dqueue-"), c.id());
    }

    @Test
    void fixedPolicyNamesDoNotChangeWithControllerSettings() {
        assertEquals(RunConfig.parse().id(), RunConfig.parse("interval=100", "step=1", "direction=original").id());
    }

    @Test
    void burstIsHardOnlyInsideItsWindow() {
        RunConfig c = RunConfig.parse("mix=burst", "warmup=10", "measure=30");
        assertEquals(RunConfig.CALM, c.mixPattern().at(5));
        assertEquals(RunConfig.HARD_BURST, c.mixPattern().at(21));    // starts at 10 + 30/3 = 20 s
        assertEquals(RunConfig.CALM, c.mixPattern().at(23.5));        // lasts 3 s
    }
}
