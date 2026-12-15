package maze;

/**
 * The maze itself: a square grid of Cell objects.
 *
 * Besides storing the cells, this class converts the maze to and from a
 * simple array of numbers ("wall grid") so it can travel as JSON. Each number
 * is a 4-bit mask: bit 1 = north wall, 2 = east, 4 = south, 8 = west.
 * Example: 15 means walls on all four sides, 0 means no walls at all.
 */
public class Maze {

    public static final int MIN_SIZE = 5;
    public static final int MAX_SIZE = 51;

    private final int size;
    private final Cell[][] cells;

    public Maze(int size) {
        if (size < MIN_SIZE || size > MAX_SIZE) {
            throw new IllegalArgumentException(
                    "Maze size must be between " + MIN_SIZE + " and " + MAX_SIZE + ".");
        }
        this.size = size;
        this.cells = new Cell[size][size];
        for (int r = 0; r < size; r++) {
            for (int c = 0; c < size; c++) {
                cells[r][c] = new Cell(r, c);
            }
        }
    }

    public int getSize() {
        return size;
    }

    public Cell getCell(int row, int col) {
        return cells[row][col];
    }

    public boolean inBounds(int row, int col) {
        return row >= 0 && row < size && col >= 0 && col < size;
    }

    /** The neighbouring cell in the given direction, or null at the edge of the maze. */
    public Cell getNeighbor(Cell cell, int direction) {
        int r = cell.getRow() + Cell.ROW_STEP[direction];
        int c = cell.getCol() + Cell.COL_STEP[direction];
        return inBounds(r, c) ? cells[r][c] : null;
    }

    /** Knocks down the wall between a cell and its neighbour (both sides of the wall). */
    public void removeWall(Cell cell, int direction) {
        Cell neighbor = getNeighbor(cell, direction);
        if (neighbor == null) {
            throw new IllegalArgumentException("Cannot remove the outer boundary wall.");
        }
        cell.setWall(direction, false);
        neighbor.setWall(Cell.opposite(direction), false);
    }

    public void resetVisited() {
        for (Cell[] row : cells) {
            for (Cell cell : row) {
                cell.setVisited(false);
            }
        }
    }

    /** Converts the maze to an array of wall bit masks (see class comment). */
    public int[][] toWallGrid() {
        int[][] grid = new int[size][size];
        for (int r = 0; r < size; r++) {
            for (int c = 0; c < size; c++) {
                int mask = 0;
                for (int d = 0; d < 4; d++) {
                    if (cells[r][c].hasWall(d)) {
                        mask |= 1 << d;
                    }
                }
                grid[r][c] = mask;
            }
        }
        return grid;
    }

    /**
     * Rebuilds a maze from a wall grid sent by the browser. Throws
     * IllegalArgumentException if the grid is not a valid maze.
     */
    public static Maze fromWallGrid(int[][] grid) {
        if (grid == null) {
            throw new IllegalArgumentException("The maze grid is missing.");
        }
        int n = grid.length;
        Maze maze = new Maze(n); // also checks the size range
        for (int r = 0; r < n; r++) {
            if (grid[r] == null || grid[r].length != n) {
                throw new IllegalArgumentException("The maze grid must be square (same number of rows and columns).");
            }
            for (int c = 0; c < n; c++) {
                int mask = grid[r][c];
                if (mask < 0 || mask > 15) {
                    throw new IllegalArgumentException("Wall values must be whole numbers from 0 to 15.");
                }
                for (int d = 0; d < 4; d++) {
                    maze.cells[r][c].setWall(d, (mask & (1 << d)) != 0);
                }
            }
        }
        // A wall between two cells must be recorded on BOTH cells, otherwise a
        // search could walk through a wall in one direction only.
        for (int r = 0; r < n; r++) {
            for (int c = 0; c < n; c++) {
                Cell cell = maze.cells[r][c];
                for (int d = Cell.EAST; d <= Cell.SOUTH; d++) { // east and south are enough
                    Cell neighbor = maze.getNeighbor(cell, d);
                    if (neighbor != null && cell.hasWall(d) != neighbor.hasWall(Cell.opposite(d))) {
                        throw new IllegalArgumentException("The walls between cells " + cell
                                + " and " + neighbor + " do not match.");
                    }
                }
            }
        }
        return maze;
    }
}
