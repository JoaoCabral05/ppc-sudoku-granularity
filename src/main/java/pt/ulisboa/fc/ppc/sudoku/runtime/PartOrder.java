package pt.ulisboa.fc.ppc.sudoku.runtime;

/** Which work a free worker takes first: waiting parts of split requests, or new requests. */
public enum PartOrder {
    /** Finish started puzzles first; split parts go ahead of waiting new requests. */
    PARTS_FIRST,
    /** Serve waiting new requests first; parts run only when the submission queue is empty. */
    REQUESTS_FIRST
}
