package maze;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;

/**
 * Finds a path between two cells with BFS or DFS.
 *
 * Both algorithms share ONE method, because they are almost the same:
 * they keep a list of cells still to explore (the "frontier").
 *   BFS takes the OLDEST cell from the frontier (queue: first in, first out).
 *   DFS takes the NEWEST cell from the frontier (stack: last in, first out).
 * That single difference is what makes BFS spread out evenly (shortest path)
 * and DFS dive deep down one corridor at a time.
 *
 * Time: O(V + E). Space: O(V). V = cells, E = open passages between cells.
 */
public class PathFinder {

    public enum Algorithm {
        BFS("Breadth-First Search"),
        DFS("Depth-First Search");

        private final String fullName;

        Algorithm(String fullName) {
            this.fullName = fullName;
        }

        public String getFullName() {
            return fullName;
        }

        /** Returns null when the text is not a known algorithm. */
        public static Algorithm fromString(String text) {
            if (text == null) {
                return null;
            }
            for (Algorithm a : values()) {
                if (a.name().equalsIgnoreCase(text.trim())) {
                    return a;
                }
            }
            return null;
        }
    }

    /** Everything one search produces. Read-only once created. */
    public static class Result {
        private final Algorithm algorithm;
        private final boolean found;
        private final List<Cell> path;         // start ... end (empty if not found)
        private final List<Cell> visitedOrder; // cells in the order they were explored
        private final long timeNanos;

        Result(Algorithm algorithm, boolean found, List<Cell> path,
               List<Cell> visitedOrder, long timeNanos) {
            this.algorithm = algorithm;
            this.found = found;
            this.path = path;
            this.visitedOrder = visitedOrder;
            this.timeNanos = timeNanos;
        }

        public Algorithm getAlgorithm() {
            return algorithm;
        }

        public boolean isFound() {
            return found;
        }

        public List<Cell> getPath() {
            return path;
        }

        public List<Cell> getVisitedOrder() {
            return visitedOrder;
        }

        /** Number of steps (moves) in the path; 0 when no path was found. */
        public int getPathLength() {
            return found ? path.size() - 1 : 0;
        }

        public int getVisitedCount() {
            return visitedOrder.size();
        }

        public long getTimeNanos() {
            return timeNanos;
        }

        public double getTimeMs() {
            return timeNanos / 1_000_000.0;
        }
    }

    private final Maze maze;

    public PathFinder(Maze maze) {
        this.maze = maze;
    }

    public Result solve(Cell start, Cell end, Algorithm algorithm) {
        long startTime = System.nanoTime();

        int size = maze.getSize();
        boolean isBfs = (algorithm == Algorithm.BFS);

        boolean[][] seen = new boolean[size][size];   // has this cell been reached?
        Cell[][] parent = new Cell[size][size];       // which cell did we come from?
        List<Cell> visitedOrder = new ArrayList<>();  // exploration order, for the animation
        Deque<Cell> frontier = new ArrayDeque<>();

        frontier.addLast(start);
        if (isBfs) {
            seen[start.getRow()][start.getCol()] = true;
        }

        boolean found = false;
        while (!frontier.isEmpty()) {
            // The ONLY difference between the algorithms is this line:
            Cell current = isBfs ? frontier.pollFirst() : frontier.pollLast();

            if (!isBfs) {
                // DFS may push the same cell more than once, so skip repeats.
                if (seen[current.getRow()][current.getCol()]) {
                    continue;
                }
                seen[current.getRow()][current.getCol()] = true;
            }

            visitedOrder.add(current);
            if (current == end) {
                found = true;
                break;
            }

            for (int d = 0; d < 4; d++) {
                if (current.hasWall(d)) {
                    continue; // never walk through a wall
                }
                Cell next = maze.getNeighbor(current, d);
                if (next == null || seen[next.getRow()][next.getCol()]) {
                    continue;
                }
                parent[next.getRow()][next.getCol()] = current;
                if (isBfs) {
                    seen[next.getRow()][next.getCol()] = true; // BFS marks when queued
                }
                frontier.addLast(next);
            }
        }

        List<Cell> path = found ? buildPath(parent, start, end) : new ArrayList<>();
        long elapsed = System.nanoTime() - startTime;
        return new Result(algorithm, found, path, visitedOrder, elapsed);
    }

    /** Walks backwards from the end to the start using the parent links. O(path length). */
    private List<Cell> buildPath(Cell[][] parent, Cell start, Cell end) {
        List<Cell> path = new ArrayList<>();
        Cell current = end;
        while (current != null) {
            path.add(current);
            if (current == start) {
                break;
            }
            current = parent[current.getRow()][current.getCol()];
        }
        Collections.reverse(path); // we collected it end -> start
        return path;
    }
}
