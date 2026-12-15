package maze;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Random;

/**
 * Builds random mazes with the randomized depth-first search algorithm
 * ("recursive backtracker"), written with an explicit stack instead of
 * recursion so big mazes cannot cause a StackOverflowError.
 *
 * Time: O(V) where V = number of cells (each cell is pushed and popped once,
 * and each check looks at only 4 neighbours). Extra memory: O(V) for the stack.
 */
public class MazeGenerator {

    private final Random random;

    public MazeGenerator(Random random) {
        this.random = random;
    }

    /**
     * @param size     number of rows and columns
     * @param addLoops if true, knock down a few extra walls so the maze has
     *                 more than one route between cells
     */
    public Maze generate(int size, boolean addLoops) {
        Maze maze = new Maze(size); // step 1: every cell starts with all four walls
        carvePassages(maze);
        if (addLoops) {
            addLoops(maze);
        }
        maze.resetVisited(); // leave the maze clean for anyone who reuses it
        return maze;
    }

    private void carvePassages(Maze maze) {
        int size = maze.getSize();
        Deque<Cell> stack = new ArrayDeque<>();

        // Step 2: start from a random cell.
        Cell first = maze.getCell(random.nextInt(size), random.nextInt(size));
        first.setVisited(true);
        stack.push(first);

        int[] options = new int[4]; // reused every loop to avoid creating garbage

        while (!stack.isEmpty()) {
            Cell current = stack.peek();

            // Step 3: collect the directions that lead to an unvisited neighbour.
            int count = 0;
            for (int d = 0; d < 4; d++) {
                Cell neighbor = maze.getNeighbor(current, d);
                if (neighbor != null && !neighbor.isVisited()) {
                    options[count++] = d;
                }
            }

            if (count == 0) {
                stack.pop(); // Step 6: dead end, backtrack
            } else {
                int direction = options[random.nextInt(count)]; // pick one at random
                Cell next = maze.getNeighbor(current, direction);
                maze.removeWall(current, direction);             // Step 4: open the wall
                next.setVisited(true);
                stack.push(next);                                 // Step 5: keep going
            }
        }
    }

    /**
     * Removes some inner walls that are still standing. The maze stays fully
     * connected (we only ever remove walls), but now there can be several
     * routes, which makes BFS vs DFS comparisons more interesting.
     */
    private void addLoops(Maze maze) {
        int size = maze.getSize();
        int wanted = (size * size) / 12;
        int removed = 0;
        int attempts = 0;
        while (removed < wanted && attempts < wanted * 20) {
            attempts++;
            Cell cell = maze.getCell(random.nextInt(size), random.nextInt(size));
            int direction = random.nextInt(4);
            Cell neighbor = maze.getNeighbor(cell, direction);
            if (neighbor != null && cell.hasWall(direction)) {
                maze.removeWall(cell, direction);
                removed++;
            }
        }
    }
}
