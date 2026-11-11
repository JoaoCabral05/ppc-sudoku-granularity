package pt.ulisboa.fc.ppc.sudoku.runtime;

import pt.ulisboa.fc.ppc.sudoku.model.Request;
import pt.ulisboa.fc.ppc.sudoku.solver.Solver.Part;

/** A piece of a split request's search, waiting in the parts queue. */
record SearchPart(Request request, Part part) {}
