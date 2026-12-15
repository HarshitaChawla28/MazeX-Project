package maze;

import java.util.List;
import java.util.Random;

/**
 * Manages the 30 progressive MazeX levels across three difficulty stages:
 *   Levels  1-10: Beginner     (11 x 11)
 *   Levels 11-20: Intermediate (21 x 21)
 *   Levels 21-30: Advanced     (31 x 31)
 *
 * Also validates player-submitted solution paths against the actual maze walls.
 */
public final class LevelManager {

    public static final int TOTAL_LEVELS = 30;

    private LevelManager() {
    }

    public static boolean isValidLevel(int level) {
        return level >= 1 && level <= TOTAL_LEVELS;
    }

    public static String getStage(int level) {
        if (level <= 10) return "Beginner";
        if (level <= 20) return "Intermediate";
        return "Advanced";
    }

    public static int getSize(int level) {
        if (!isValidLevel(level)) {
            throw new IllegalArgumentException("Level must be between 1 and " + TOTAL_LEVELS + ".");
        }
        if (level <= 10) return 11;
        if (level <= 20) return 21;
        return 31;
    }

    public static double getStraightBias(int level) {
        if (level <= 10) {
            return Math.max(0.20, 0.65 - (level - 1) * 0.05);
        }
        if (level <= 20) {
            return Math.max(0.05, 0.30 - (level - 11) * 0.025);
        }
        return Math.max(0.0, 0.12 - (level - 21) * 0.013);
    }

    public static int getExtraLoops(int level) {
        if (level <= 10) {
            return 4 + (level - 1) / 2;
        }
        if (level <= 20) {
            return 16 + (level - 11) * 2;
        }
        return 32 + (level - 21) * 3;
    }

    public static String getDescription(int level) {
        if (level <= 3) {
            return "Warm-up grid with clearer corridors. Learn arrow keys, WASD, or click-to-step.";
        }
        if (level <= 10) {
            return "Beginner challenge with gradual turns and short alternate routes.";
        }
        if (level <= 15) {
            return "Expanded 21×21 arena introducing multi-way junctions and decision points.";
        }
        if (level <= 20) {
            return "Upper Intermediate maze with longer loops and misleading branches.";
        }
        if (level <= 25) {
            return "Large 31×31 labyrinth with deep dead ends and competing paths.";
        }
        return "Master-tier 31×31 maze demanding careful route planning and memory.";
    }

    public static Maze generateLevelMaze(int level, boolean freshSeed) {
        if (!isValidLevel(level)) {
            throw new IllegalArgumentException("Level must be between 1 and " + TOTAL_LEVELS + ".");
        }
        int size = getSize(level);
        double straightBias = getStraightBias(level);
        int extraLoops = getExtraLoops(level);
        Random random = freshSeed
                ? new Random()
                : new Random(202600L + (long) level * 7919L);
        return new MazeGenerator(random).generate(size, straightBias, extraLoops);
    }

    public static Cell getStartCell(Maze maze) {
        return maze.getCell(0, 0);
    }

    public static Cell getEndCell(Maze maze) {
        int last = maze.getSize() - 1;
        return maze.getCell(last, last);
    }

    /**
     * Verifies that a player's travelled path starts at start, ends at end,
     * stays within the maze bounds, and never crosses a closed wall.
     */
    public static boolean isValidPlayerPath(Maze maze, Cell start, Cell end, List<Cell> path) {
        if (path == null || path.size() < 2) {
            return false;
        }
        if (path.get(0) != start || path.get(path.size() - 1) != end) {
            return false;
        }
        for (int i = 0; i + 1 < path.size(); i++) {
            Cell current = path.get(i);
            Cell next = path.get(i + 1);
            if (!canStep(maze, current, next)) {
                return false;
            }
        }
        return true;
    }

    private static boolean canStep(Maze maze, Cell from, Cell to) {
        for (int d = 0; d < 4; d++) {
            if (!from.hasWall(d) && maze.getNeighbor(from, d) == to) {
                return true;
            }
        }
        return false;
    }
}
