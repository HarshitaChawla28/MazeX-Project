package maze;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.PriorityQueue;

/**
 * Finds paths between two cells in a maze using five pathfinding algorithms:
 *   1. Breadth-First Search (BFS)
 *   2. Depth-First Search (DFS)
 *   3. Hill Climbing Search
 *   4. Bidirectional Search
 *   5. A* Search
 *
 * BFS and DFS preserve the shared frontier-based implementation.
 * All algorithms respect the maze walls and track visited/explored cells and execution time.
 */
public class PathFinder {

    public enum Algorithm {
        BFS("Breadth-First Search", "O(V + E)", "O(V)", true),
        DFS("Depth-First Search", "O(V + E)", "O(V)", false),
        HILL_CLIMBING("Hill Climbing Search", "O(V + E)", "O(V)", false),
        BIDIRECTIONAL("Bidirectional Search", "O(V + E)", "O(V)", true),
        A_STAR("A* Search", "O((V + E) log V)", "O(V)", true);

        private final String fullName;
        private final String timeComplexity;
        private final String spaceComplexity;
        private final boolean guaranteesShortest;

        Algorithm(String fullName, String timeComplexity, String spaceComplexity, boolean guaranteesShortest) {
            this.fullName = fullName;
            this.timeComplexity = timeComplexity;
            this.spaceComplexity = spaceComplexity;
            this.guaranteesShortest = guaranteesShortest;
        }

        public String getFullName() {
            return fullName;
        }

        public String getTimeComplexity() {
            return timeComplexity;
        }

        public String getSpaceComplexity() {
            return spaceComplexity;
        }

        public boolean guaranteesShortest() {
            return guaranteesShortest;
        }

        /** Returns null when the text is not a known algorithm. */
        public static Algorithm fromString(String text) {
            if (text == null) {
                return null;
            }
            String normalized = text.trim().toUpperCase();
            switch (normalized) {
                case "BFS":
                case "BREADTH-FIRST SEARCH":
                    return BFS;
                case "DFS":
                case "DEPTH-FIRST SEARCH":
                    return DFS;
                case "HILL_CLIMBING":
                case "HILL CLIMBING":
                case "HILLCLIMBING":
                case "HILL CLIMBING SEARCH":
                    return HILL_CLIMBING;
                case "BIDIRECTIONAL":
                case "BIDIRECTIONAL SEARCH":
                    return BIDIRECTIONAL;
                case "A_STAR":
                case "ASTAR":
                case "A*":
                case "A* SEARCH":
                    return A_STAR;
                default:
                    return null;
            }
        }
    }

    /** Everything one search produces. Read-only once created. */
    public static class Result {
        private final Algorithm algorithm;
        private final boolean found;
        private final List<Cell> path;         // start ... end (empty if not found)
        private final List<Cell> visitedOrder; // cells in the order they were expanded/visited
        private final int exploredCount;       // total distinct cells discovered/inspected
        private final long timeNanos;
        private final String note;
        private final List<Cell> visitedStart; // bidirectional forward wave
        private final List<Cell> visitedEnd;   // bidirectional backward wave

        Result(Algorithm algorithm, boolean found, List<Cell> path,
               List<Cell> visitedOrder, long timeNanos) {
            this(algorithm, found, path, visitedOrder, visitedOrder.size(), timeNanos,
                    found ? "Path found." : "No path found.",
                    Collections.emptyList(), Collections.emptyList());
        }

        Result(Algorithm algorithm, boolean found, List<Cell> path,
               List<Cell> visitedOrder, int exploredCount, long timeNanos, String note,
               List<Cell> visitedStart, List<Cell> visitedEnd) {
            this.algorithm = algorithm;
            this.found = found;
            this.path = path;
            this.visitedOrder = visitedOrder;
            this.exploredCount = exploredCount;
            this.timeNanos = timeNanos;
            this.note = note;
            this.visitedStart = visitedStart;
            this.visitedEnd = visitedEnd;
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

        public int getExploredCount() {
            return exploredCount;
        }

        public long getTimeNanos() {
            return timeNanos;
        }

        public double getTimeMs() {
            return timeNanos / 1_000_000.0;
        }

        public String getNote() {
            return note;
        }

        public List<Cell> getVisitedStart() {
            return visitedStart;
        }

        public List<Cell> getVisitedEnd() {
            return visitedEnd;
        }
    }

    private final Maze maze;

    public PathFinder(Maze maze) {
        this.maze = maze;
    }

    public Result solve(Cell start, Cell end, Algorithm algorithm) {
        if (algorithm == null) {
            throw new IllegalArgumentException("Algorithm must not be null.");
        }
        switch (algorithm) {
            case BFS:
            case DFS:
                return solveBfsOrDfs(start, end, algorithm);
            case HILL_CLIMBING:
                return solveHillClimbing(start, end);
            case BIDIRECTIONAL:
                return solveBidirectional(start, end);
            case A_STAR:
                return solveAStar(start, end);
            default:
                throw new IllegalArgumentException("Unsupported algorithm: " + algorithm);
        }
    }

    /**
     * Preserved shared frontier implementation for BFS (FIFO queue) and DFS (LIFO stack).
     */
    private Result solveBfsOrDfs(Cell start, Cell end, Algorithm algorithm) {
        long startTime = System.nanoTime();

        int size = maze.getSize();
        boolean isBfs = (algorithm == Algorithm.BFS);

        boolean[][] seen = new boolean[size][size];      // has this cell been reached?
        boolean[][] discovered = new boolean[size][size]; // distinct cells placed into frontier
        Cell[][] parent = new Cell[size][size];          // which cell did we come from?
        List<Cell> visitedOrder = new ArrayList<>();     // exploration order, for the animation
        Deque<Cell> frontier = new ArrayDeque<>();

        frontier.addLast(start);
        discovered[start.getRow()][start.getCol()] = true;
        int exploredCount = 1;
        if (isBfs) {
            seen[start.getRow()][start.getCol()] = true;
        }

        boolean found = false;
        while (!frontier.isEmpty()) {
            // The ONLY difference between BFS and DFS is taking oldest vs newest from frontier:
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
                if (!discovered[next.getRow()][next.getCol()]) {
                    discovered[next.getRow()][next.getCol()] = true;
                    exploredCount++;
                }
                if (isBfs) {
                    seen[next.getRow()][next.getCol()] = true; // BFS marks when queued
                }
                frontier.addLast(next);
            }
        }

        List<Cell> path = found ? buildPath(parent, start, end) : new ArrayList<>();
        long elapsed = System.nanoTime() - startTime;
        String note = found
                ? (isBfs
                    ? "Found guaranteed shortest path of " + (path.size() - 1) + " steps."
                    : "Found a valid path of " + (path.size() - 1) + " steps (DFS does not guarantee shortest).")
                : "No route exists between start and destination.";
        return new Result(algorithm, found, path, visitedOrder, exploredCount, elapsed, note,
                Collections.emptyList(), Collections.emptyList());
    }

    /**
     * Hill Climbing Search using Manhattan distance heuristic.
     * Greedily moves to the unvisited open neighbour with the smallest Manhattan distance
     * to the destination, without backtracking. If it enters a dead end or local trap where
     * all open neighbours are already visited, it stops and reports getting stuck.
     */
    private Result solveHillClimbing(Cell start, Cell end) {
        long startTime = System.nanoTime();

        int size = maze.getSize();
        boolean[][] visited = new boolean[size][size];
        boolean[][] seen = new boolean[size][size];
        Cell[][] parent = new Cell[size][size];
        List<Cell> visitedOrder = new ArrayList<>();

        Cell current = start;
        visited[current.getRow()][current.getCol()] = true;
        seen[current.getRow()][current.getCol()] = true;
        visitedOrder.add(current);
        int exploredCount = 1;

        boolean found = (current == end);
        while (!found) {
            Cell bestNext = null;
            int bestHeuristic = Integer.MAX_VALUE;

            for (int d = 0; d < 4; d++) {
                if (current.hasWall(d)) {
                    continue;
                }
                Cell next = maze.getNeighbor(current, d);
                if (next == null) {
                    continue;
                }
                int nr = next.getRow();
                int nc = next.getCol();
                if (!seen[nr][nc]) {
                    seen[nr][nc] = true;
                    exploredCount++;
                }
                if (visited[nr][nc]) {
                    continue;
                }
                int h = manhattan(next, end);
                if (h < bestHeuristic) {
                    bestHeuristic = h;
                    bestNext = next;
                }
            }

            if (bestNext == null) {
                // Dead end or surrounded by already-visited cells (local minimum / trap).
                break;
            }

            parent[bestNext.getRow()][bestNext.getCol()] = current;
            current = bestNext;
            visited[current.getRow()][current.getCol()] = true;
            visitedOrder.add(current);

            if (current == end) {
                found = true;
            }
        }

        List<Cell> path = found ? buildPath(parent, start, end) : new ArrayList<>();
        long elapsed = System.nanoTime() - startTime;
        String note = found
                ? "Reached destination greedily in " + (path.size() - 1)
                    + " steps (Hill Climbing does not guarantee the shortest path)."
                : "Got stuck at cell " + current
                    + ": no unvisited open neighbours remain (hit a dead end or local trap without backtracking).";
        return new Result(Algorithm.HILL_CLIMBING, found, path, visitedOrder, exploredCount, elapsed, note,
                Collections.emptyList(), Collections.emptyList());
    }

    /**
     * Bidirectional Search: expands breadth-first simultaneously from start and destination
     * one layer at a time until the two search frontiers meet.
     */
    private Result solveBidirectional(Cell start, Cell end) {
        long startTime = System.nanoTime();

        if (start == end) {
            List<Cell> single = Collections.singletonList(start);
            return new Result(Algorithm.BIDIRECTIONAL, true, new ArrayList<>(single),
                    new ArrayList<>(single), 1, System.nanoTime() - startTime,
                    "Start and destination are the same cell.",
                    new ArrayList<>(single), new ArrayList<>(single));
        }

        int size = maze.getSize();
        boolean[][] seenStart = new boolean[size][size];
        boolean[][] seenEnd = new boolean[size][size];
        int[][] distStart = new int[size][size];
        int[][] distEnd = new int[size][size];
        Cell[][] parentStart = new Cell[size][size];
        Cell[][] parentEnd = new Cell[size][size];
        boolean[][] recorded = new boolean[size][size];

        Deque<Cell> qStart = new ArrayDeque<>();
        Deque<Cell> qEnd = new ArrayDeque<>();
        List<Cell> visitedOrder = new ArrayList<>();
        List<Cell> visitedStart = new ArrayList<>();
        List<Cell> visitedEnd = new ArrayList<>();

        seenStart[start.getRow()][start.getCol()] = true;
        qStart.addLast(start);
        seenEnd[end.getRow()][end.getCol()] = true;
        qEnd.addLast(end);
        int exploredCount = 2;

        Cell bestLeft = null;
        Cell bestRight = null;
        int bestTotalDist = Integer.MAX_VALUE;

        while (!qStart.isEmpty() && !qEnd.isEmpty()) {
            boolean expandStart = qStart.size() <= qEnd.size();
            Deque<Cell> activeQueue = expandStart ? qStart : qEnd;
            int levelCount = activeQueue.size();

            for (int i = 0; i < levelCount; i++) {
                Cell current = activeQueue.pollFirst();
                int cr = current.getRow();
                int cc = current.getCol();

                if (!recorded[cr][cc]) {
                    recorded[cr][cc] = true;
                    visitedOrder.add(current);
                }
                if (expandStart) {
                    visitedStart.add(current);
                } else {
                    visitedEnd.add(current);
                }

                for (int d = 0; d < 4; d++) {
                    if (current.hasWall(d)) {
                        continue;
                    }
                    Cell next = maze.getNeighbor(current, d);
                    if (next == null) {
                        continue;
                    }
                    int nr = next.getRow();
                    int nc = next.getCol();

                    if (expandStart) {
                        if (seenEnd[nr][nc]) {
                            int total = distStart[cr][cc] + 1 + distEnd[nr][nc];
                            if (total < bestTotalDist) {
                                bestTotalDist = total;
                                bestLeft = current;
                                bestRight = next;
                            }
                        } else if (!seenStart[nr][nc]) {
                            seenStart[nr][nc] = true;
                            distStart[nr][nc] = distStart[cr][cc] + 1;
                            parentStart[nr][nc] = current;
                            qStart.addLast(next);
                            if (!seenEnd[nr][nc]) {
                                exploredCount++;
                            }
                        }
                    } else {
                        if (seenStart[nr][nc]) {
                            int total = distStart[nr][nc] + 1 + distEnd[cr][cc];
                            if (total < bestTotalDist) {
                                bestTotalDist = total;
                                bestLeft = next;
                                bestRight = current;
                            }
                        } else if (!seenEnd[nr][nc]) {
                            seenEnd[nr][nc] = true;
                            distEnd[nr][nc] = distEnd[cr][cc] + 1;
                            parentEnd[nr][nc] = current;
                            qEnd.addLast(next);
                            if (!seenStart[nr][nc]) {
                                exploredCount++;
                            }
                        }
                    }
                }
            }

            if (bestLeft != null) {
                break;
            }
        }

        boolean found = (bestLeft != null && bestRight != null);
        List<Cell> path = new ArrayList<>();
        if (found) {
            if (!recorded[bestLeft.getRow()][bestLeft.getCol()]) {
                recorded[bestLeft.getRow()][bestLeft.getCol()] = true;
                visitedOrder.add(bestLeft);
            }
            if (!recorded[bestRight.getRow()][bestRight.getCol()]) {
                recorded[bestRight.getRow()][bestRight.getCol()] = true;
                visitedOrder.add(bestRight);
            }
            path.addAll(buildPath(parentStart, start, bestLeft));
            Cell step = bestRight;
            while (step != null) {
                path.add(step);
                if (step == end) {
                    break;
                }
                step = parentEnd[step.getRow()][step.getCol()];
            }
        }

        long elapsed = System.nanoTime() - startTime;
        String note = found
                ? "Forward and backward searches met at " + bestLeft + " ↔ " + bestRight
                    + " with shortest path of " + (path.size() - 1) + " steps."
                : "No route exists between start and destination.";
        return new Result(Algorithm.BIDIRECTIONAL, found, path, visitedOrder, exploredCount, elapsed, note,
                visitedStart, visitedEnd);
    }

    /**
     * A* Search using f(n) = g(n) + h(n), where g(n) is the distance from start
     * and h(n) is the Manhattan distance to the destination.
     */
    private Result solveAStar(Cell start, Cell end) {
        long startTime = System.nanoTime();

        int size = maze.getSize();
        int[][] gScore = new int[size][size];
        for (int[] row : gScore) {
            Arrays.fill(row, Integer.MAX_VALUE);
        }
        boolean[][] closed = new boolean[size][size];
        boolean[][] discovered = new boolean[size][size];
        Cell[][] parent = new Cell[size][size];
        List<Cell> visitedOrder = new ArrayList<>();

        PriorityQueue<AStarNode> open = new PriorityQueue<>(
                Comparator.comparingInt((AStarNode n) -> n.f)
                        .thenComparingInt(n -> n.h)
                        .thenComparingInt(n -> n.seq));

        int seq = 0;
        int startH = manhattan(start, end);
        gScore[start.getRow()][start.getCol()] = 0;
        discovered[start.getRow()][start.getCol()] = true;
        int exploredCount = 1;
        open.add(new AStarNode(start, 0, startH, seq++));

        boolean found = false;
        while (!open.isEmpty()) {
            AStarNode currentNode = open.poll();
            Cell current = currentNode.cell;
            int cr = current.getRow();
            int cc = current.getCol();

            if (closed[cr][cc]) {
                continue;
            }
            closed[cr][cc] = true;
            visitedOrder.add(current);

            if (current == end) {
                found = true;
                break;
            }

            int tentativeG = gScore[cr][cc] + 1;
            for (int d = 0; d < 4; d++) {
                if (current.hasWall(d)) {
                    continue;
                }
                Cell next = maze.getNeighbor(current, d);
                if (next == null) {
                    continue;
                }
                int nr = next.getRow();
                int nc = next.getCol();
                if (closed[nr][nc]) {
                    continue;
                }
                if (!discovered[nr][nc]) {
                    discovered[nr][nc] = true;
                    exploredCount++;
                }
                if (tentativeG < gScore[nr][nc]) {
                    gScore[nr][nc] = tentativeG;
                    parent[nr][nc] = current;
                    int h = manhattan(next, end);
                    open.add(new AStarNode(next, tentativeG, tentativeG + h, seq++));
                }
            }
        }

        List<Cell> path = found ? buildPath(parent, start, end) : new ArrayList<>();
        long elapsed = System.nanoTime() - startTime;
        String note = found
                ? "Found optimal shortest path of " + (path.size() - 1) + " steps guided by f(n) = g(n) + h(n)."
                : "No route exists between start and destination.";
        return new Result(Algorithm.A_STAR, found, path, visitedOrder, exploredCount, elapsed, note,
                Collections.emptyList(), Collections.emptyList());
    }

    private static int manhattan(Cell a, Cell b) {
        return Math.abs(a.getRow() - b.getRow()) + Math.abs(a.getCol() - b.getCol());
    }

    private static final class AStarNode {
        final Cell cell;
        final int g;
        final int f;
        final int h;
        final int seq;

        AStarNode(Cell cell, int g, int f, int seq) {
            this.cell = cell;
            this.g = g;
            this.f = f;
            this.h = f - g;
            this.seq = seq;
        }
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
