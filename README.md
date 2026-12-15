# Maze Explorer: Maze Generator and Path Finder

A web-based maze application with a **Java backend** and a plain **HTML/CSS/JavaScript frontend**.
It generates random mazes, lets you pick a start and an end cell, finds a path with **BFS** or **DFS**,
animates the search, and compares the two algorithms.

No frameworks, no database, no external libraries, no internet needed. Everything runs on `localhost`.

---

## 1. Requirements

| Item | Needed |
|---|---|
| **JDK** (Java Development Kit) | **17 or newer** (tested with 21). It must include `javac`, so a JRE alone is **not** enough |
| Browser | Any modern browser (Chrome, Edge, Firefox, Safari) |
| Operating system | Windows 10/11 (`run.bat`). macOS/Linux also work (see section 3) |

Check your Java: open Command Prompt and type `javac -version`. You should see `javac 17...` or higher.

## 2. Project structure

```
MazeExplorer/
├── src/maze/
│   ├── Main.java            Starts the HTTP server
│   ├── MazeController.java  Handles requests, validates input, sends JSON, serves the web page
│   ├── Maze.java            The grid of cells, wall helpers, conversion to/from numbers
│   ├── Cell.java            One cell: row, column, 4 walls, visited flag
│   ├── MazeGenerator.java   Randomized DFS (backtracking) maze generation
│   ├── PathFinder.java      BFS and DFS in one shared method
│   ├── Json.java            Tiny JSON reader (we may not use libraries)
│   └── SelfTest.java        Automatic checks for the backend (optional)
├── public/
│   ├── index.html           Page structure
│   ├── style.css            Look and layout
│   └── script.js            Drawing, clicks, animation, calls to the Java server
├── run.bat                  Compile + start (Windows)
└── README.md
```

## 3. How to run

### Windows (easiest)
1. Unzip the project.
2. Double-click **`run.bat`**. It compiles the code and starts the server.
3. Open **http://localhost:8080** in your browser.
4. Stop the server with **Ctrl+C** in the console window.

To use another port: `run.bat 9090`, then open `http://localhost:9090`.

### By hand (any operating system)
Open a terminal **in the MazeExplorer folder** and run:

```
javac -d out src/maze/*.java
java -cp out maze.Main
```
(On Windows use `src\maze\*.java`.) Then open http://localhost:8080.

### Run the automatic backend checks (optional)
```
java -cp out maze.SelfTest
```
It builds hundreds of mazes and checks they are connected, that BFS really returns the shortest path
(compared against a separately written method), that DFS paths are valid, and that bad input is rejected.
Expected last line: `... checks run, 0 failed.`

## 4. How to use the application

1. **Maze size**: choose 15 × 15, 21 × 21 or 31 × 31. A new maze is built immediately.
2. **Add loops**: leave ticked for several possible routes (this makes BFS and DFS differ). Untick it for a
   "perfect" maze that has exactly one route between any two cells.
3. **Generate new maze**: builds another random maze. Markers and results are reset.
4. **Click the maze to place Start / End**: the first click places the start (green circle), the next places the end
   (orange square). Use the Start / End switch to move either marker. Clicking the same cell for both is refused.
5. **Algorithm**: pick BFS or DFS, then press **Find path**. Explored cells turn blue, then the route turns green.
6. **Animation speed**: Relaxed, Normal, Fast, or **Instant** (skips the animation).
7. **Results**: outcome, algorithm, path length (steps), visited cells, execution time.
8. **Compare both**: runs BFS and DFS on the same maze and positions, and fills the side-by-side table.
   "Show BFS route" / "Show DFS route" draw either result on the maze.
9. **Clear path**: removes the route but keeps start and end. **Reset maze**: removes route and markers (same maze).

## 5. The algorithms in simple words

### Maze generation: randomized DFS with backtracking
1. Every cell starts with four walls.
2. Start at a random cell and mark it visited.
3. Look at the neighbours that are not visited yet. If there are some, pick one at random,
   knock down the wall between the two cells, move into it, and mark it visited.
4. If there are none (dead end), step **back** to the previous cell (backtrack) and try again.
5. Stop when we have backtracked all the way to the start. Every cell has been visited, so every cell is connected.

We use a stack (`ArrayDeque`) instead of recursion so large grids cannot overflow the call stack.
The result is a *perfect maze*: a spanning tree with `V − 1` passages and exactly one route between two cells.
The optional "loops" step then removes about `V / 12` extra walls. It only ever removes walls, so the maze stays connected.

### BFS (Breadth-First Search)
Uses a **queue** (first in, first out). It explores all cells 1 step away, then all cells 2 steps away, and so on,
like ripples in water. The first time it reaches the end it has used the fewest possible steps, so **BFS always finds the
shortest path in an unweighted maze**.

### DFS (Depth-First Search)
Uses a **stack** (last in, first out). It follows one corridor as far as it can, and when it hits a dead end it goes back
to the most recent junction. It **finds a path if one exists, but not necessarily the shortest one**.

### One shared method
In `PathFinder.solve(...)` the only difference is one line:
`Cell current = isBfs ? frontier.pollFirst() : frontier.pollLast();`
Take the oldest cell from the frontier (queue = BFS) or the newest (stack = DFS).
A `parent` array remembers where each cell was reached from. The route is rebuilt by walking back from the end to the start.

### What the numbers mean
- **Visited cells**: cells the algorithm actually took out of its frontier and examined (the end cell included).
- **Path length**: number of steps (moves) from start to end.
- **Execution time**: time spent inside the Java search and path rebuild only (not the network or the animation).
  The first run is discarded (Java is still "warming up") and the best of the next 5 runs is reported.
  The times are tiny (fractions of a millisecond) and vary a little between runs, so do not read too much into small differences.

## 6. Time and space complexity

V = number of cells, E = open passages between neighbouring cells. Every cell has at most 4 neighbours, so E ≤ 2V.

| Part | Time | Extra space | Why |
|---|---|---|---|
| Maze generation (DFS) | O(V + E), i.e. O(V) | O(V) | Each cell is pushed and popped once; each check looks at 4 neighbours |
| Adding loops | O(V) | O(1) | About V/12 random attempts |
| BFS | O(V + E) | O(V) | Each cell enters the queue once; each passage is looked at at most twice |
| DFS | O(V + E) | O(V) | A cell can be pushed more than once, but at most once per passage, so the stack holds O(E) = O(V) entries |
| Path reconstruction | O(V) worst case | O(V) | Walk back through parent links |
| Validating a maze from the browser | O(V) | O(V) | One pass over the grid |

## 7. How the pieces talk to each other

```
Browser (script.js) ──HTTP + JSON──► MazeController ──► MazeGenerator / PathFinder ──► Maze + Cell
```

| Endpoint | Purpose |
|---|---|
| `GET /api/maze?size=21` | New maze. Optional `loops=true`, optional `seed=42` (same seed gives the same maze). Size 5 to 51 |
| `POST /api/solve` | Body: `{"grid":[[..]],"start":{"row":0,"col":0},"end":{"row":20,"col":20},"algorithm":"BFS"}` |
| `POST /api/compare` | Same body without `algorithm`. Returns `{"bfs":{...},"dfs":{...}}` |

The maze travels as a grid of numbers. Each number is a 4-bit wall mask: 1 = north, 2 = east, 4 = south, 8 = west
(so `15` is a fully closed cell and `0` has no walls). Errors come back as `{"error":"..."}` with status 400, 404, 405, 413 or 500.

Try it in a browser: http://localhost:8080/api/maze?size=5&seed=1

## 8. Edge cases that are handled

| Situation | What happens |
|---|---|
| Find path before a maze exists, or before choosing both cells | Friendly message under the maze; nothing is sent |
| Start and end are the same | Refused in the browser **and** by the server (HTTP 400) |
| Invalid size (`size=4`, `size=abc`, `size=999`) | HTTP 400 with a clear message |
| No path exists | "No path found" is shown. Only possible with a custom grid sent to the API, since generated mazes are always connected |
| New maze while an animation runs | The animation stops and the old reply is ignored; it cannot paint onto the new maze |
| Repeated clicks on Find path | Button is disabled while a search is running |
| Malformed or hostile API requests | Bad JSON, wrong types, out-of-range cells, mismatched walls, oversized or deeply nested bodies all return a JSON error; the server keeps running |
| Server not running | The page shows "Not connected" and tells you to check the server |
| Files outside `public/` (`../` tricks) | Blocked (404) |

## 9. Common errors and solutions

| Problem | Solution |
|---|---|
| `'javac' is not recognized` | You only have a JRE, or Java is not on your PATH. Install a JDK 17+ (e.g. Eclipse Temurin or Oracle JDK) and reopen the terminal |
| `release version 17 not supported` or `UnsupportedClassVersionError` | Your Java is older than 17. Install a newer JDK |
| `Port 8080 is already in use` | Another program uses it. Run `run.bat 9090` and open `http://localhost:9090` |
| `Cannot find the 'public' folder` | Start the program from the MazeExplorer folder, not from inside `src` or `out` |
| `Could not find or load main class maze.Main` | Compile first (`javac -d out src/maze/*.java`) and run from the project folder with `-cp out` |
| Page says "Not connected" | The server window was closed or crashed. Start `run.bat` again and refresh |
| Browser cannot open `localhost` | Try `http://127.0.0.1:8080` instead (the server listens on IPv4 loopback) |
| Windows Firewall popup | The server only listens on this computer, so you can safely cancel or allow it |
| Page looks unstyled or old after editing files | Hard refresh with Ctrl+F5 |
| Garbled characters in the console | Harmless; the web page itself is UTF-8 |

## 10. Verification status

Checked while building this project, in a Linux environment with JDK 21:
- All Java files compile with `javac -Xlint:all` and no warnings.
- `SelfTest`: 6,745 checks, 0 failures (connectivity, V−1 passages in perfect mazes, BFS shortest vs. an independent method,
  DFS path validity, no-path case, input validation).
- All three endpoints were called with `curl`, including 25+ invalid requests.
- The real `index.html` and `script.js` were run in a headless DOM (jsdom) against the live Java server:
  rendering, start/end selection, BFS, DFS, compare, animation cancel, repeated clicks, clear/reset, server-down message. All passed.

**Not verified:** the page was not opened in a real graphical browser or on a real phone, and `run.bat` was not run on real Windows
(its commands are standard). The visual styling and the responsive layout were written carefully but still need your own look.
If something looks off, tell me what you see and I will fix it.

## 11. Likely viva questions

- **Why is the generated maze always solvable?** DFS visits every cell and every step opens a wall to a new cell, so the passages form a spanning tree. All cells are connected.
- **Why a stack instead of recursion?** A 51 × 51 maze could need 2,601 nested calls; an explicit `ArrayDeque` cannot cause a `StackOverflowError`.
- **Why does BFS give the shortest path?** It explores in order of distance from the start, so the first time it reaches the end, no shorter route can exist.
- **Why did BFS and DFS give the same length in a perfect maze?** A perfect maze has only one route between two cells. Turn on "Add loops" to see them differ.
- **Is BFS faster than DFS?** Not always. BFS can visit more cells, DFS can wander far; it depends on the maze and the positions.
- **Why walls on both neighbouring cells?** So a search can never pass through a wall in one direction only. The server rejects grids where they do not match.
- **Where does JavaScript run any algorithm?** Nowhere. It only draws and animates. Generation and searching happen in Java.
