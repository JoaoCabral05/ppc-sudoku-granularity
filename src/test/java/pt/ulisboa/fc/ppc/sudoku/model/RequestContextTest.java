package pt.ulisboa.fc.ppc.sudoku.model;

import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class RequestContextTest {

    static final Puzzle P = Puzzle.parse(".".repeat(81));

    @Test
    void startsWithOneUnsolvedPart() {
        RequestContext ctx = new RequestContext();
        assertFalse(ctx.isSolved());
        assertNull(ctx.solution());
        assertEquals(1, ctx.outstandingParts());
    }

    @Test
    void onlyTheFirstSolverWins() {
        RequestContext ctx = new RequestContext();
        Puzzle other = Puzzle.parse("1" + ".".repeat(80));
        assertTrue(ctx.trySolve(P));
        assertFalse(ctx.trySolve(other));
        assertTrue(ctx.isSolved());
        assertSame(P, ctx.solution());
    }

    @Test
    void lastEndedPartIsReported() {
        RequestContext ctx = new RequestContext();
        ctx.addParts(2);                 // the first part split off two more
        assertFalse(ctx.endPart());
        assertFalse(ctx.endPart());
        assertTrue(ctx.endPart());
        assertEquals(0, ctx.outstandingParts());
    }

    @Test
    void endingTooManyPartsIsAnError() {
        RequestContext ctx = new RequestContext();
        assertTrue(ctx.endPart());
        assertThrows(IllegalStateException.class, ctx::endPart);
    }

    @Test
    void partReservationsStopAtTheMaximum() {
        RequestContext ctx = new RequestContext();
        for (int i = 1; i < RequestContext.MAX_PARTS; i++) {   // the whole puzzle is already one part
            assertTrue(ctx.tryReservePart(), "reservation " + i);
        }
        assertFalse(ctx.tryReservePart());
        assertFalse(ctx.tryReservePart());
    }

    /** Parts of one request may try to split at the same instant: the cap must still hold exactly. */
    @RepeatedTest(20)
    void reservationsNeverExceedTheMaximumUnderContention() throws InterruptedException {
        RequestContext ctx = new RequestContext();
        AtomicInteger granted = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);
        List<Thread> ts = new ArrayList<>();
        for (int i = 0; i < 16; i++) {
            ts.add(Thread.ofPlatform().start(() -> {
                await(start);
                for (int k = 0; k < 10; k++) {
                    if (ctx.tryReservePart()) granted.incrementAndGet();
                }
            }));
        }
        start.countDown();
        for (Thread t : ts) t.join();
        assertEquals(RequestContext.MAX_PARTS - 1, granted.get());
    }

    @Test
    void aCappedRequestIsCountedOnce() {
        RequestContext ctx = new RequestContext();
        assertTrue(ctx.markCapped());
        assertFalse(ctx.markCapped());
    }

    @Test
    void addPartsRejectsNonPositiveCounts() {
        assertThrows(IllegalArgumentException.class, () -> new RequestContext().addParts(0));
    }

    @Test
    void wastedWorkIsCountedSeparately() {
        RequestContext ctx = new RequestContext();
        ctx.addWork(100, 10, false);
        ctx.addWork(40, 4, true);
        assertEquals(140, ctx.nodes());
        assertEquals(14, ctx.guesses());
        assertEquals(40, ctx.wastedNodes());
    }

    /** Many threads race to solve at the same instant: exactly one may win. */
    @RepeatedTest(20)
    void exactlyOneWinnerUnderContention() throws InterruptedException {
        RequestContext ctx = new RequestContext();
        int threads = 16;
        AtomicInteger winners = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);
        List<Thread> ts = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            ts.add(Thread.ofPlatform().start(() -> {
                await(start);
                if (ctx.trySolve(P)) winners.incrementAndGet();
            }));
        }
        start.countDown();
        for (Thread t : ts) t.join();
        assertEquals(1, winners.get());
    }

    /** Many parts end concurrently: exactly one of them must see itself as the last. */
    @RepeatedTest(20)
    void exactlyOneLastPartUnderContention() throws InterruptedException {
        RequestContext ctx = new RequestContext();
        int parts = 16;
        ctx.addParts(parts - 1);
        AtomicInteger lasts = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);
        List<Thread> ts = new ArrayList<>();
        for (int i = 0; i < parts; i++) {
            ts.add(Thread.ofPlatform().start(() -> {
                await(start);
                if (ctx.endPart()) lasts.incrementAndGet();
            }));
        }
        start.countDown();
        for (Thread t : ts) t.join();
        assertEquals(1, lasts.get());
        assertEquals(0, ctx.outstandingParts());
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
