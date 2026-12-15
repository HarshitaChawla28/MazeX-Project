package maze;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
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
 * (repeated relaxation, like Bellman-Ford) so shortest-path algorithms
 * are never checked only against themselves.
 */
public class SelfTest {

    private static int checks = 0;
    private static int failures = 0;

    public static void main(String[] args) throws Exception {
        testGeneration();
        testPathfinding();
        testHillClimbingBehavior();
        testNoPath();
        testWallGridValidation();
        testLevelManager();
        testUserStoreAndAuth();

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
        int[] sizes = {5, 11, 15, 21, 31, 51};
        for (int size : sizes) {
            for (long seed = 1; seed <= 15; seed++) {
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

    // ---- 2. All 5 algorithms on random mazes -------------------------------

    private static void testPathfinding() {
        Random pick = new Random(7);
        int[] sizes = {5, 11, 21, 31};
        int dfsLonger = 0;
        int hillSolved = 0;
        int trials = 0;
        for (int size : sizes) {
            for (long seed = 100; seed < 120; seed++) {
                boolean loops = (seed % 2 == 0);
                Maze maze = new MazeGenerator(new Random(seed)).generate(size, loops);
                int[][] grid = maze.toWallGrid();
                PathFinder finder = new PathFinder(maze);

                for (int t = 0; t < 4; t++) {
                    Cell start = maze.getCell(pick.nextInt(size), pick.nextInt(size));
                    Cell end = maze.getCell(pick.nextInt(size), pick.nextInt(size));
                    if (start == end) continue;
                    trials++;

                    int expected = referenceDistance(grid, start, end);
                    PathFinder.Result bfs = finder.solve(start, end, PathFinder.Algorithm.BFS);
                    PathFinder.Result dfs = finder.solve(start, end, PathFinder.Algorithm.DFS);
                    PathFinder.Result hill = finder.solve(start, end, PathFinder.Algorithm.HILL_CLIMBING);
                    PathFinder.Result bidi = finder.solve(start, end, PathFinder.Algorithm.BIDIRECTIONAL);
                    PathFinder.Result astar = finder.solve(start, end, PathFinder.Algorithm.A_STAR);

                    String label = size + "x" + size + " seed " + seed + " " + start + "->" + end;

                    check(bfs.isFound() && dfs.isFound() && bidi.isFound() && astar.isFound(),
                            "complete algorithms found a path: " + label);

                    check(bfs.getPathLength() == expected, "BFS is shortest (" + bfs.getPathLength()
                            + " vs " + expected + "): " + label);
                    check(bidi.getPathLength() == expected, "Bidirectional is shortest (" + bidi.getPathLength()
                            + " vs " + expected + "): " + label);
                    check(astar.getPathLength() == expected, "A* is shortest (" + astar.getPathLength()
                            + " vs " + expected + "): " + label);

                    check(validPath(grid, bfs.getPath(), start, end), "BFS path valid: " + label);
                    check(validPath(grid, dfs.getPath(), start, end), "DFS path valid: " + label);
                    check(validPath(grid, bidi.getPath(), start, end), "Bidirectional path valid: " + label);
                    check(validPath(grid, astar.getPath(), start, end), "A* path valid: " + label);

                    check(dfs.getPathLength() >= expected, "DFS not shorter than shortest: " + label);
                    if (dfs.getPathLength() > expected) dfsLonger++;

                    if (hill.isFound()) {
                        hillSolved++;
                        check(validPath(grid, hill.getPath(), start, end), "Hill Climbing path valid: " + label);
                        check(hill.getPathLength() >= expected, "Hill Climbing not shorter than shortest: " + label);
                    } else {
                        check(hill.getPath().isEmpty() && hill.getPathLength() == 0,
                                "Hill Climbing empty path when stuck: " + label);
                    }

                    check(validVisited(bfs, end), "BFS visited list sane: " + label);
                    check(validVisited(dfs, end), "DFS visited list sane: " + label);
                    check(validVisited(astar, end), "A* visited list sane: " + label);
                    check(validUniqueVisited(bidi), "Bidirectional visited list unique: " + label);
                    check(validUniqueVisited(hill), "Hill Climbing visited list unique: " + label);

                    check(bfs.getVisitedCount() <= size * size && dfs.getVisitedCount() <= size * size
                            && bidi.getVisitedCount() <= size * size && astar.getVisitedCount() <= size * size
                            && hill.getVisitedCount() <= size * size, "visited <= V: " + label);
                    check(astar.getExploredCount() >= astar.getVisitedCount(), "explored >= visited for A*: " + label);
                }
            }
        }
        System.out.println("Pathfinding checks done (" + trials + " trials; DFS longer in "
                + dfsLonger + ", Hill Climbing solved " + hillSolved + ").");
    }

    // ---- 3. Hill Climbing success & local-minimum trap ---------------------

    private static void testHillClimbingBehavior() {
        // 5x5 open grid: Hill Climbing goes straight to (4,4)
        Maze open = new Maze(5);
        for (int r = 0; r < 5; r++) {
            for (int c = 0; c < 5; c++) {
                if (c + 1 < 5) open.removeWall(open.getCell(r, c), Cell.EAST);
                if (r + 1 < 5) open.removeWall(open.getCell(r, c), Cell.SOUTH);
            }
        }
        PathFinder.Result openRes = new PathFinder(open).solve(
                open.getCell(0, 0), open.getCell(4, 4), PathFinder.Algorithm.HILL_CLIMBING);
        check(openRes.isFound() && openRes.getPathLength() == 8, "Hill Climbing solves open grid in 8 steps");

        // 5x5 trap: (0,0) -> (0,1) -> (0,2) dead end pointing toward (4,4),
        // while the real route goes South from (0,0) -> (1,0) -> ... -> (4,4).
        Maze trap = new Maze(5);
        // Dead end branch east from (0,0): (0,0)-(0,1)-(0,2)
        trap.removeWall(trap.getCell(0, 0), Cell.EAST);
        trap.removeWall(trap.getCell(0, 1), Cell.EAST);
        // Real path south from (0,0) along col 0, then east along row 4
        trap.removeWall(trap.getCell(0, 0), Cell.SOUTH);
        trap.removeWall(trap.getCell(1, 0), Cell.SOUTH);
        trap.removeWall(trap.getCell(2, 0), Cell.SOUTH);
        trap.removeWall(trap.getCell(3, 0), Cell.SOUTH);
        trap.removeWall(trap.getCell(4, 0), Cell.EAST);
        trap.removeWall(trap.getCell(4, 1), Cell.EAST);
        trap.removeWall(trap.getCell(4, 2), Cell.EAST);
        trap.removeWall(trap.getCell(4, 3), Cell.EAST);

        // At (0,0), east (0,1) and south (1,0) both have h=7; tie-break EAST picks (0,1),
        // then (0,2) has h=6 -> dead end!
        PathFinder.Result trapRes = new PathFinder(trap).solve(
                trap.getCell(0, 0), trap.getCell(4, 4), PathFinder.Algorithm.HILL_CLIMBING);
        check(!trapRes.isFound(), "Hill Climbing gets stuck in dead-end trap");
        check(trapRes.getNote().toLowerCase().contains("stuck"), "Hill Climbing reports getting stuck");

        // BFS must still find the real path on that exact maze
        PathFinder.Result bfsTrap = new PathFinder(trap).solve(
                trap.getCell(0, 0), trap.getCell(4, 4), PathFinder.Algorithm.BFS);
        check(bfsTrap.isFound() && bfsTrap.getPathLength() == 8, "BFS solves the trap maze");
        System.out.println("Hill Climbing behavior checks done.");
    }

    // ---- 4. No path --------------------------------------------------------

    private static void testNoPath() {
        int n = 5;
        int[][] grid = new int[n][n];
        for (int[] row : grid) Arrays.fill(row, 15);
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

    // ---- 5. Wall grid validation -------------------------------------------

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
        asymmetric[2][2] = 15 & ~2;
        expectError(() -> Maze.fromWallGrid(asymmetric), "mismatched walls rejected");

        expectError(() -> new Maze(4), "size 4 rejected");
        expectError(() -> new Maze(52), "size 52 rejected");
        System.out.println("Validation checks done.");
    }

    // ---- 6. Level progression & player path validation ---------------------

    private static void testLevelManager() {
        for (int lvl = 1; lvl <= LevelManager.TOTAL_LEVELS; lvl++) {
            int expectedSize = lvl <= 10 ? 11 : (lvl <= 20 ? 21 : 31);
            String expectedStage = lvl <= 10 ? "Beginner" : (lvl <= 20 ? "Intermediate" : "Advanced");
            check(LevelManager.getSize(lvl) == expectedSize, "level " + lvl + " size is " + expectedSize);
            check(LevelManager.getStage(lvl).equals(expectedStage), "level " + lvl + " stage is " + expectedStage);

            Maze maze = LevelManager.generateLevelMaze(lvl, false);
            Cell start = LevelManager.getStartCell(maze);
            Cell end = LevelManager.getEndCell(maze);
            PathFinder.Result bfs = new PathFinder(maze).solve(start, end, PathFinder.Algorithm.BFS);

            check(bfs.isFound(), "level " + lvl + " is solvable");
            check(LevelManager.isValidPlayerPath(maze, start, end, bfs.getPath()),
                    "level " + lvl + " accepts valid path");

            // Jumping straight from start to end without respecting walls must be rejected
            List<Cell> illegalJump = Arrays.asList(start, end);
            check(!LevelManager.isValidPlayerPath(maze, start, end, illegalJump),
                    "level " + lvl + " rejects wall-crossing jump");
        }
        System.out.println("LevelManager checks done.");
    }

    // ---- 7. Auth, PBKDF2 hashing & persistence -----------------------------

    private static void testUserStoreAndAuth() throws IOException {
        Path tempFile = Files.createTempFile("mazex-users-test-", ".json");
        Files.deleteIfExists(tempFile);
        try {
            UserStore store = new UserStore(tempFile);
            expectError(() -> store.signup("ab", "a@b.com", "secret123", "secret123"), "short username rejected");
            expectError(() -> store.signup("valid_user", "bad-email", "secret123", "secret123"), "bad email rejected");
            expectError(() -> store.signup("valid_user", "u@test.com", "123", "123"), "short password rejected");
            expectError(() -> store.signup("valid_user", "u@test.com", "secret123", "mismatch"),
                    "password mismatch rejected");

            UserStore.UserAccount created = store.signup("Alex_01", "alex@college.edu", "MyPass123", "MyPass123");
            check(created.highestUnlockedLevel == 1, "new user starts at level 1");
            expectError(() -> store.signup("alex_01", "other@college.edu", "MyPass123", "MyPass123"),
                    "duplicate username rejected");

            String rawDisk = Files.readString(tempFile, StandardCharsets.UTF_8);
            check(!rawDisk.contains("MyPass123"), "plaintext password is never written to disk");

            check(store.authenticate("Alex_01", "WrongPass") == null, "wrong password rejected");
            UserStore.UserAccount authed = store.authenticate("alex@college.edu", "MyPass123");
            check(authed != null && authed.username.equals("Alex_01"), "login by email succeeds");

            String token = store.createSession(authed);
            check(store.getUserByToken(token) == authed, "session resolves user");

            UserStore.CompletionOutcome outcome = store.recordCompletion(authed, 1, 12_400, 24, 22, 22);
            check(outcome.unlockedLevel == 2, "completing level 1 unlocks level 2");
            check(outcome.newBadges.contains("first_maze"), "first_maze badge unlocked");
            check(outcome.newBadges.contains("optimal_mind"), "optimal_mind badge unlocked");
            check(outcome.newBadges.contains("speed_solver"), "speed_solver badge unlocked");

            expectError(() -> store.recordCompletion(authed, 5, 5000, 20, 20, 20),
                    "cannot complete locked level");

            store.invalidateSession(token);
            check(store.getUserByToken(token) == null, "logout invalidates session");

            // Reload from disk into a fresh UserStore instance
            UserStore reloaded = new UserStore(tempFile);
            UserStore.UserAccount reloadedUser = reloaded.authenticate("Alex_01", "MyPass123");
            check(reloadedUser != null, "user persists across reload");
            check(reloadedUser.highestUnlockedLevel == 2, "unlocked level persists across reload");
            check(reloadedUser.completedLevels.containsKey(1), "completed level record persists");
        } finally {
            Files.deleteIfExists(tempFile);
        }
        System.out.println("UserStore & auth checks done.");
    }

    private static void expectError(Runnable action, String label) {
        try {
            action.run();
            check(false, label);
        } catch (IllegalArgumentException e) {
            check(true, label);
        }
    }

    // ---- Helpers independent of PathFinder -------------------------------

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
                for (int d = 1; d <= 2; d++) {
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

    private static boolean validPath(int[][] grid, List<Cell> path, Cell start, Cell end) {
        if (path.isEmpty() || path.get(0) != start || path.get(path.size() - 1) != end) return false;
        Set<Cell> unique = new HashSet<>(path);
        if (unique.size() != path.size()) return false;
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

    private static boolean validUniqueVisited(PathFinder.Result r) {
        List<Cell> v = r.getVisitedOrder();
        return !v.isEmpty() && new HashSet<>(v).size() == v.size();
    }
}
