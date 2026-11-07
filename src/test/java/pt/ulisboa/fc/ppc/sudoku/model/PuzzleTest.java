package pt.ulisboa.fc.ppc.sudoku.model;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PuzzleTest {

    static final String LINE = ".5..83.17...1..4..3.4..56.8....3...9.9.8245....6....7...9....5...729..861.36.72.4";

    @Test
    void parsesDotsAndZerosAsEmpty() {
        Puzzle a = Puzzle.parse(LINE);
        Puzzle b = Puzzle.parse(LINE.replace('.', '0'));
        assertEquals(a, b);
        assertEquals(0, a.get(0));
        assertEquals(5, a.get(1));
    }

    @Test
    void roundTripsThroughToLine() {
        assertEquals(LINE, Puzzle.parse(LINE).toLine());
    }

    @Test
    void countsGivens() {
        long expected = LINE.chars().filter(c -> c != '.').count();
        assertEquals(expected, Puzzle.parse(LINE).givens());
    }

    @Test
    void ignoresSurroundingWhitespace() {
        assertEquals(Puzzle.parse(LINE), Puzzle.parse("  " + LINE + "\r\n"));
    }

    @Test
    void rejectsWrongLength() {
        assertThrows(IllegalArgumentException.class, () -> Puzzle.parse(LINE.substring(1)));
        assertThrows(IllegalArgumentException.class, () -> Puzzle.parse(LINE + "1"));
    }

    @Test
    void rejectsInvalidCharacters() {
        assertThrows(IllegalArgumentException.class, () -> Puzzle.parse("x" + LINE.substring(1)));
    }

    @Test
    void isImmutable() {
        Puzzle p = Puzzle.parse(LINE);
        byte[] copy = p.toArray();
        copy[0] = 9;
        assertEquals(0, p.get(0));

        byte[] source = Puzzle.parse(LINE).toArray();
        Puzzle q = Puzzle.of(source);
        source[0] = 9;
        assertEquals(0, q.get(0));
    }
}
