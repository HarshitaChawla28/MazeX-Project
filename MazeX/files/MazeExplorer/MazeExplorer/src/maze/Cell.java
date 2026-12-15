package maze;

/**
 * One square of the maze grid.
 *
 * A cell knows its position (row, col), which of its four walls are still
 * standing, and whether the maze generator has already visited it.
 *
 * Directions are numbers so we can loop over them: 0 = north, 1 = east,
 * 2 = south, 3 = west. ROW_STEP / COL_STEP tell us how the row and column
 * change when we move one cell in a direction.
 */
public class Cell {

    public static final int NORTH = 0;
    public static final int EAST = 1;
    public static final int SOUTH = 2;
    public static final int WEST = 3;

    /** Row change when moving in direction 0..3 (north, east, south, west). */
    public static final int[] ROW_STEP = {-1, 0, 1, 0};
    /** Column change when moving in direction 0..3 (north, east, south, west). */
    public static final int[] COL_STEP = {0, 1, 0, -1};

    private final int row;
    private final int col;
    private final boolean[] walls = {true, true, true, true}; // every cell starts fully walled in
    private boolean visited; // used only while the maze is being generated

    public Cell(int row, int col) {
        this.row = row;
        this.col = col;
    }

    public int getRow() {
        return row;
    }

    public int getCol() {
        return col;
    }

    public boolean hasWall(int direction) {
        return walls[direction];
    }

    public void setWall(int direction, boolean present) {
        walls[direction] = present;
    }

    public boolean isVisited() {
        return visited;
    }

    public void setVisited(boolean visited) {
        this.visited = visited;
    }

    /** The opposite direction: north<->south and east<->west. */
    public static int opposite(int direction) {
        return (direction + 2) % 4;
    }

    @Override
    public String toString() {
        return "(" + row + ", " + col + ")";
    }
}
