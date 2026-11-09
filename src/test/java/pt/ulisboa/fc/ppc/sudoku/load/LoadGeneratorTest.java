package pt.ulisboa.fc.ppc.sudoku.load;

import org.junit.jupiter.api.Test;
import pt.ulisboa.fc.ppc.sudoku.load.MixPattern.Mix;
import pt.ulisboa.fc.ppc.sudoku.load.Schedule.Item;
import pt.ulisboa.fc.ppc.sudoku.model.Request;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;

import static org.junit.jupiter.api.Assertions.*;

class LoadGeneratorTest {

    static List<Item> schedule(double rate, double seconds) {
        return Schedule.build(RatePattern.constant(rate), MixPattern.constant(new Mix(1, 0, 0)),
                ScheduleTest.pools(), seconds, 11);
    }

    @Test
    void sendsEveryItemInOrderWithItsIntendedTime() throws InterruptedException {
        List<Item> items = schedule(2000, 0.2);
        ArrayBlockingQueue<Request> q = new ArrayBlockingQueue<>(items.size());
        long start = System.nanoTime() + 5_000_000;
        LoadGenerator g = new LoadGenerator(items, q, start);
        Thread t = Thread.ofPlatform().start(g);
        t.join();

        assertEquals(items.size(), g.sent());
        assertEquals(0, g.dropped());
        List<Request> got = new ArrayList<>(q);
        for (int i = 0; i < items.size(); i++) {
            assertEquals(i, got.get(i).id());
            assertEquals(start + items.get(i).offsetNs(), got.get(i).intendedSendNs());
            assertSame(items.get(i).puzzle(), got.get(i).puzzle());
        }
    }

    @Test
    void neverSendsEarlyAndIsMostlyOnTime() throws InterruptedException {
        List<Item> items = schedule(5000, 0.5);
        LoadGenerator g = new LoadGenerator(items, new ArrayBlockingQueue<>(items.size()), System.nanoTime() + 5_000_000);
        Thread t = Thread.ofPlatform().start(g);
        t.join();

        long[] late = g.latenessNs();
        assertTrue(Arrays.stream(late).allMatch(ns -> ns >= 0), "a request was sent before its time");
        Arrays.sort(late);
        // Generous bound so a busy test machine does not fail it; real runs report the full distribution.
        assertTrue(late[late.length / 2] < 50_000, "median lateness " + late[late.length / 2] + " ns");
    }

    @Test
    void fullQueueDropsInsteadOfBlocking() throws InterruptedException {
        List<Item> items = schedule(10_000, 0.05);
        ArrayBlockingQueue<Request> q = new ArrayBlockingQueue<>(3);   // nobody takes from it
        LoadGenerator g = new LoadGenerator(items, q, System.nanoTime());
        Thread t = Thread.ofPlatform().start(g);
        t.join(5_000);

        assertFalse(t.isAlive(), "the generator blocked on a full queue");
        assertEquals(3, g.sent());
        assertEquals(items.size() - 3, g.dropped());
        assertEquals(items.size(), g.latenessNs().length);
    }

    @Test
    void stopEndsTheRunEarly() throws InterruptedException {
        List<Item> items = schedule(1000, 10);                 // a 10 s schedule
        LoadGenerator g = new LoadGenerator(items, new ArrayBlockingQueue<>(items.size()), System.nanoTime());
        Thread t = Thread.ofPlatform().start(g);
        Thread.sleep(50);
        g.stop();
        t.join(2_000);

        assertFalse(t.isAlive());
        assertTrue(g.sent() < items.size());
    }
}
