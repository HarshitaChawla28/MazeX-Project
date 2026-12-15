package maze;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * Automatic checks for the Java backend (no server needed).
 * Run with:   java -cp out maze.SelfTest
 *
 * The expected shortest distances are computed by a DIFFERENT method
 * (repeated relaxation, like Bellman-Ford) so BFS is not checked against itself.
 */
public class SelfTest {

    private static int checks = 0;
    private static int failures = 0;

    public static void main(String[] args) {
        testGeneration();
        testPathfinding();
        testNoPath();
        testWallGridValidation();

        System.out.println();
        System.out.println(checks + " checks run, " + failures + " failed.");
        System.exit(failures == 0 ? 0 : 1);
    }

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) {
            failures++;
            System.out.println("FAIL: " + message);
        }
    }

    // ---- 1. Maze generation ------------------------------------------------

    private static void testGeneration() {
        int[] sizes = {5, 15, 21, 31, 51};
        for (int size : sizes) {
            for (long seed = 1; seed <= 20; seed++) {
                for (boolean loops : new boolean[]{false, true}) {
                    Maze maze = new MazeGenerator(new Random(seed)).generate(size, loops);
                    int[][] grid = maze.toWallGrid();
                    String label = size + "x" + size + " seed " + seed + " loops " + loops;

                    check(countReachable(grid, 0, 0) == size * size, "all cells reachable: " + label);

                    int passages = countPassages(grid);
                    int cells = size * size;
                    if (!loops) {
                        check(passages == cells - 1, "perfect maze has V-1 passages: " + label);
                    } else {
                        check(passages > cells - 1, "loop maze has extra passages: " + label);
                    }
                    check(boundaryIsClosed(grid), "outer boundary closed: " + label);
                    check(wallsMatch(grid), "walls symmetric: " + label);
                }
            }
        }
        System.out.println("Generation checks done.");
    }

    // ---- 2. BFS and DFS on many random mazes -------------------------------

    private static void testPathfinding() {
        Random pick = new Random(7);
        int[] sizes = {5, 15, 21, 31};
        int dfsLonger = 0;
        int trials = 0;
        for (int size : sizes) {
            for (long seed = 100; seed < 130; seed++) {
                boolean loops = (seed % 2 == 0);
                Maze maze = new MazeGenerator(new Random(seed)).generate(size, loops);
                int[][] grid = maze.toWallGrid();
                PathFinder finder = new PathFinder(maze);

                for (int t = 0; t < 5; t++) {
                    Cell start = maze.getCell(pick.nextInt(size), pick.nextInt(size));
                    Cell end = maze.getCell(pick.nextInt(size), pick.nextInt(size));
                    if (start == end) continue;
                    trials++;

                    int expected = referenceDistance(grid, start, end);
                    PathFinder.Result bfs = finder.solve(start, end, PathFinder.Algorithm.BFS);
                    PathFinder.Result dfs = finder.solve(start, end, PathFinder.Algorithm.DFS);
                    String label = size + "x" + size + " seed " + seed + " " + start + "->" + end;

                    check(bfs.isFound() && dfs.isFound(), "both found a path: " + label);
                    check(bfs.getPathLength() == expected, "BFS is shortest (" + bfs.getPathLength()
                            + " vs " + expected + "): " + label);
                    check(validPath(grid, bfs.getPath(), start, end), "BFS path valid: " + label);
                    check(validPath(grid, dfs.getPath(), start, end), "DFS path valid: " + label);
                    check(dfs.getPathLength() >= bfs.getPathLength(), "DFS not shorter than BFS: " + label);
                    if (dfs.getPathLength() > bfs.getPathLength()) dfsLonger++;

                    check(validVisited(bfs, end), "BFS visited list sane: " + label);
                    check(validVisited(dfs, end), "DFS visited list sane: " + label);
                    check(bfs.getVisitedCount() >= bfs.getPathLength() + 1, "BFS visited >= path cells: " + label);
                    check(dfs.getVisitedCount() >= dfs.getPathLength() + 1, "DFS visited >= path cells: " + label);
                    check(bfs.getVisitedCount() <= size * size && dfs.getVisitedCount() <= size * size,
                            "visited <= V: " + label);
                }
            }
        }
        System.out.println("Pathfinding checks done (" + trials + " start/end pairs; DFS found a longer path than BFS in "
                + dfsLonger + " of them).");
    }

    // ---- 3. No path --------------------------------------------------------

    private static void testNoPath() {
        int n = 5;
        int[][] grid = new int[n][n];
        for (int[] row : grid) Arrays.fill(row, 15); // every cell fully walled in
        Maze maze = Maze.fromWallGrid(grid);
        PathFinder finder = new PathFinder(maze);
        for (PathFinder.Algorithm a : PathFinder.Algorithm.values()) {
            PathFinder.Result r = finder.solve(maze.getCell(0, 0), maze.getCell(4, 4), a);
            check(!r.isFound(), a + " reports no path");
            check(r.getPath().isEmpty() && r.getPathLength() == 0, a + " empty path when not found");
            check(r.getVisitedCount() == 1, a + " only visited the start cell");
        }
        System.out.println("No-path checks done.");
    }

    // ---- 4. Wall grid conversion and validation ----------------------------

    private static void testWallGridValidation() {
        Maze maze = new MazeGenerator(new Random(5)).generate(15, true);
        int[][] grid = maze.toWallGrid();
        check(Arrays.deepEquals(grid, Maze.fromWallGrid(grid).toWallGrid()), "grid round trip");

        expectError(() -> Maze.fromWallGrid(null), "null grid rejected");
        expectError(() -> Maze.fromWallGrid(new int[3][3]), "too small rejected");
        expectError(() -> Maze.fromWallGrid(new int[60][60]), "too large rejected");
        expectError(() -> Maze.fromWallGrid(new int[6][5]), "non-square rejected");

        int[][] bad = new int[6][6];
        for (int[] row : bad) Arrays.fill(row, 15);
        bad[2][2] = 16;
        expectError(() -> Maze.fromWallGrid(bad), "wall value 16 rejected");

        int[][] asymmetric = new int[6][6];
        for (int[] row : asymmetric) Arrays.fill(row, 15);
        asymmetric[2][2] = 15 & ~2; // opens the east wall of (2,2) only
        expectError(() -> Maze.fromWallGrid(asymmetric), "mismatched walls rejected");

        expectError(() -> new Maze(4), "size 4 rejected");
        expectError(() -> new Maze(52), "size 52 rejected");
        System.out.println("Validation checks done.");
    }

    private static void expectError(Runnable action, String label) {
        try {
            action.run();
            check(false, label);
        } catch (IllegalArgumentException e) {
            check(true, label);
        }
    }

    // ---- Helpers that work on the plain int grid (independent of PathFinder) ----

    private static boolean open(int[][] grid, int r, int c, int dir) {
        int nr = r + Cell.ROW_STEP[dir], nc = c + Cell.COL_STEP[dir];
        return nr >= 0 && nr < grid.length && nc >= 0 && nc < grid.length
                && (grid[r][c] & (1 << dir)) == 0;
    }

    private static int countReachable(int[][] grid, int sr, int sc) {
        int n = grid.length;
        boolean[][] seen = new boolean[n][n];
        ArrayDeque<int[]> todo = new ArrayDeque<>();
        todo.add(new int[]{sr, sc});
        seen[sr][sc] = true;
        int count = 0;
        while (!todo.isEmpty()) {
            int[] p = todo.poll();
            count++;
            for (int d = 0; d < 4; d++) {
                if (open(grid, p[0], p[1], d)) {
                    int nr = p[0] + Cell.ROW_STEP[d], nc = p[1] + Cell.COL_STEP[d];
                    if (!seen[nr][nc]) {
                        seen[nr][nc] = true;
                        todo.add(new int[]{nr, nc});
                    }
                }
            }
        }
        return count;
    }

    private static int countPassages(int[][] grid) {
        int passages = 0;
        for (int r = 0; r < grid.length; r++) {
            for (int c = 0; c < grid.length; c++) {
                if (open(grid, r, c, Cell.EAST)) passages++;
                if (open(grid, r, c, Cell.SOUTH)) passages++;
            }
        }
        return passages;
    }

    private static boolean boundaryIsClosed(int[][] grid) {
        int n = grid.length;
        for (int i = 0; i < n; i++) {
            if ((grid[0][i] & 1) == 0 || (grid[n - 1][i] & 4) == 0
                    || (grid[i][0] & 8) == 0 || (grid[i][n - 1] & 2) == 0) {
                return false;
            }
        }
        return true;
    }

    private static boolean wallsMatch(int[][] grid) {
        for (int r = 0; r < grid.length; r++) {
            for (int c = 0; c < grid.length; c++) {
                for (int d = 1; d <= 2; d++) { // east and south
                    int nr = r + Cell.ROW_STEP[d], nc = c + Cell.COL_STEP[d];
                    if (nr < grid.length && nc < grid.length) {
                        boolean mine = (grid[r][c] & (1 << d)) != 0;
                        boolean theirs = (grid[nr][nc] & (1 << Cell.opposite(d))) != 0;
                        if (mine != theirs) return false;
                    }
                }
            }
        }
        return true;
    }

    /** Shortest distance by repeated relaxation (a different method from BFS). */
    private static int referenceDistance(int[][] grid, Cell start, Cell end) {
        int n = grid.length;
        int inf = Integer.MAX_VALUE / 2;
        int[][] dist = new int[n][n];
        for (int[] row : dist) Arrays.fill(row, inf);
        dist[start.getRow()][start.getCol()] = 0;
        boolean changed = true;
        while (changed) {
            changed = false;
            for (int r = 0; r < n; r++) {
                for (int c = 0; c < n; c++) {
                    for (int d = 0; d < 4; d++) {
                        if (open(grid, r, c, d)) {
                            int nr = r + Cell.ROW_STEP[d], nc = c + Cell.COL_STEP[d];
                            if (dist[r][c] + 1 < dist[nr][nc]) {
                                dist[nr][nc] = dist[r][c] + 1;
                                changed = true;
                            }
                        }
                    }
                }
            }
        }
        return dist[end.getRow()][end.getCol()];
    }

    /** Path starts at start, ends at end, and every step crosses an open passage. */
    private static boolean validPath(int[][] grid, List<Cell> path, Cell start, Cell end) {
        if (path.isEmpty() || path.get(0) != start || path.get(path.size() - 1) != end) return false;
        Set<Cell> unique = new HashSet<>(path);
        if (unique.size() != path.size()) return false; // no cell used twice
        for (int i = 0; i + 1 < path.size(); i++) {
            Cell a = path.get(i), b = path.get(i + 1);
            boolean stepOk = false;
            for (int d = 0; d < 4; d++) {
                if (open(grid, a.getRow(), a.getCol(), d)
                        && a.getRow() + Cell.ROW_STEP[d] == b.getRow()
                        && a.getCol() + Cell.COL_STEP[d] == b.getCol()) {
                    stepOk = true;
                }
            }
            if (!stepOk) return false;
        }
        return true;
    }

    private static boolean validVisited(PathFinder.Result r, Cell end) {
        List<Cell> v = r.getVisitedOrder();
        return !v.isEmpty() && new HashSet<>(v).size() == v.size() && v.get(v.size() - 1) == end;
    }
}
