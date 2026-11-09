package pt.ulisboa.fc.ppc.sudoku.load;

import org.junit.jupiter.api.Test;
import pt.ulisboa.fc.ppc.sudoku.io.Pools.Entry;
import pt.ulisboa.fc.ppc.sudoku.load.MixPattern.Mix;
import pt.ulisboa.fc.ppc.sudoku.load.Schedule.Item;
import pt.ulisboa.fc.ppc.sudoku.model.DifficultyClass;
import pt.ulisboa.fc.ppc.sudoku.model.Puzzle;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ScheduleTest {

    static final Mix ALL_EASY = new Mix(1, 0, 0);
    static final Mix HALF_HARD = new Mix(0.5, 0, 0.5);

    /** One distinct puzzle per class, so the class of an item can be read from its puzzle. */
    static Map<DifficultyClass, List<Entry>> pools() {
        Map<DifficultyClass, List<Entry>> p = new EnumMap<>(DifficultyClass.class);
        int i = 0;
        for (DifficultyClass c : DifficultyClass.values()) {
            char[] cells = ".".repeat(Puzzle.CELLS).toCharArray();
            cells[i++] = '1';
            p.put(c, List.of(new Entry(Puzzle.parse(new String(cells)), 0, c.name().toLowerCase())));
        }
        return p;
    }

    @Test
    void sameSeedSameSchedule() {
        List<Item> a = Schedule.build(RatePattern.constant(1000), MixPattern.constant(HALF_HARD), pools(), 2, 42);
        assertEquals(a, Schedule.build(RatePattern.constant(1000), MixPattern.constant(HALF_HARD), pools(), 2, 42));
        assertNotEquals(a, Schedule.build(RatePattern.constant(1000), MixPattern.constant(HALF_HARD), pools(), 2, 43));
    }

    @Test
    void arrivalsAreOrderedAndInsideTheRun() {
        List<Item> items = Schedule.build(RatePattern.constant(5000), MixPattern.constant(ALL_EASY), pools(), 1, 1);
        for (int i = 1; i < items.size(); i++) {
            assertTrue(items.get(i).offsetNs() >= items.get(i - 1).offsetNs());
        }
        assertTrue(items.get(items.size() - 1).offsetNs() < 1_000_000_000L);
    }

    @Test
    void averageRateMatchesThePattern() {
        // Poisson with mean 50 000: the standard deviation is about 224, so 2% is over 4 sigma.
        int n = Schedule.build(RatePattern.constant(10_000), MixPattern.constant(ALL_EASY), pools(), 5, 7).size();
        assertEquals(50_000, n, 1_000);
    }

    @Test
    void mixSharesMatchThePattern() {
        List<Item> items = Schedule.build(RatePattern.constant(10_000), MixPattern.constant(HALF_HARD), pools(), 2, 3);
        long hard = items.stream().filter(i -> i.tag().difficulty() == DifficultyClass.HARD).count();
        assertEquals(0.5, (double) hard / items.size(), 0.02);
        assertTrue(items.stream().noneMatch(i -> i.tag().difficulty() == DifficultyClass.MEDIUM));
    }

    @Test
    void burstOnlyChangesTheMixInsideItsWindow() {
        MixPattern mix = MixPattern.burst(ALL_EASY, new Mix(0, 0, 1), 1.0, 0.5);
        for (Item i : Schedule.build(RatePattern.constant(2000), mix, pools(), 2, 5)) {
            boolean inBurst = i.offsetNs() >= 1_000_000_000L && i.offsetNs() < 1_500_000_000L;
            assertEquals(inBurst ? DifficultyClass.HARD : DifficultyClass.EASY, i.tag().difficulty());
        }
    }

    @Test
    void spikeMultipliesTheRateInsideItsWindow() {
        RatePattern rate = RatePattern.spike(2000, 4, 1.0, 1.0);
        List<Item> items = Schedule.build(rate, MixPattern.constant(ALL_EASY), pools(), 2, 9);
        long inSpike = items.stream().filter(i -> i.offsetNs() >= 1_000_000_000L).count();
        long before = items.size() - inSpike;
        assertEquals(4.0, (double) inSpike / before, 0.3);
    }

    @Test
    void tagCarriesClassAndSource() {
        Item i = Schedule.build(RatePattern.constant(100), MixPattern.constant(new Mix(0, 1, 0)), pools(), 1, 1).get(0);
        assertEquals(DifficultyClass.MEDIUM, i.tag().difficulty());
        assertEquals("medium", i.tag().source());
    }

    @Test
    void invalidMixesAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> new Mix(0.5, 0.5, 0.5));
        assertThrows(IllegalArgumentException.class, () -> new Mix(-0.1, 0.6, 0.5));
    }
}
