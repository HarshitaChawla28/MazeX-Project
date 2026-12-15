package maze;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

/**
 * Receives HTTP requests, calls the maze / pathfinding classes, and sends
 * JSON back. It also serves the HTML/CSS/JS files from the "public" folder.
 *
 * Endpoints:
 *   GET  /api/maze?size=21[&loops=true][&seed=42]  -> a new random maze
 *   POST /api/solve    {grid,start,end,algorithm}  -> BFS or DFS result
 *   POST /api/compare  {grid,start,end}            -> BFS and DFS results
 */
public class MazeController {

    private static final int MAX_BODY_BYTES = 1_000_000;
    private static final int DEFAULT_SIZE = 21;
    private static final int TIMING_RUNS = 5;

    private final Path publicDir;

    public MazeController(Path publicDir) {
        this.publicDir = publicDir.toAbsolutePath().normalize();
    }

    /** Connects every URL to the method that handles it. */
    public void register(HttpServer server) {
        server.createContext("/api/maze", api("/api/maze", "GET", this::generateMaze));
        server.createContext("/api/solve", api("/api/solve", "POST", this::solve));
        server.createContext("/api/compare", api("/api/compare", "POST", this::compare));
        server.createContext("/", this::serveStaticFile); // everything else = web page files
    }

    // ------------------------------------------------------------------
    // API actions: each one receives the request and returns a JSON string.
    // ------------------------------------------------------------------

    private String generateMaze(HttpExchange ex) {
        Map<String, String> query = parseQuery(ex.getRequestURI().getRawQuery());

        int size = DEFAULT_SIZE;
        if (query.containsKey("size")) {
            size = parseWholeNumber(query.get("size"), "size");
        }
        if (size < Maze.MIN_SIZE || size > Maze.MAX_SIZE) {
            throw new ApiException(400, "Maze size must be between " + Maze.MIN_SIZE
                    + " and " + Maze.MAX_SIZE + ".");
        }

        boolean loops = "true".equalsIgnoreCase(query.get("loops"));
        Random random = new Random();
        if (query.containsKey("seed")) { // optional: same seed = same maze (handy for demos/tests)
            random = new Random(parseWholeNumber(query.get("seed"), "seed"));
        }

        Maze maze = new MazeGenerator(random).generate(size, loops);

        StringBuilder sb = new StringBuilder();
        sb.append("{\"size\":").append(size).append(",\"loops\":").append(loops).append(",\"grid\":[");
        int[][] grid = maze.toWallGrid();
        for (int r = 0; r < size; r++) {
            if (r > 0) sb.append(',');
            sb.append('[');
            for (int c = 0; c < size; c++) {
                if (c > 0) sb.append(',');
                sb.append(grid[r][c]);
            }
            sb.append(']');
        }
        return sb.append("]}").toString();
    }

    private String solve(HttpExchange ex) throws IOException {
        Map<String, Object> body = readJsonBody(ex);
        Maze maze = readMaze(body);
        Cell start = readCell(body, "start", maze);
        Cell end = readCell(body, "end", maze);
        requireDifferent(start, end);

        Object algorithmValue = body.get("algorithm");
        PathFinder.Algorithm algorithm = PathFinder.Algorithm.fromString(
                algorithmValue instanceof String ? (String) algorithmValue : null);
        if (algorithm == null) {
            throw new ApiException(400, "'algorithm' must be \"BFS\" or \"DFS\".");
        }

        PathFinder.Result result = benchmark(new PathFinder(maze), start, end, algorithm);
        StringBuilder sb = new StringBuilder();
        appendResult(sb, result);
        return sb.toString();
    }

    private String compare(HttpExchange ex) throws IOException {
        Map<String, Object> body = readJsonBody(ex);
        Maze maze = readMaze(body);
        Cell start = readCell(body, "start", maze);
        Cell end = readCell(body, "end", maze);
        requireDifferent(start, end);

        // Same maze object, same start, same end for both algorithms.
        PathFinder finder = new PathFinder(maze);
        PathFinder.Result bfs = benchmark(finder, start, end, PathFinder.Algorithm.BFS);
        PathFinder.Result dfs = benchmark(finder, start, end, PathFinder.Algorithm.DFS);

        StringBuilder sb = new StringBuilder("{\"bfs\":");
        appendResult(sb, bfs);
        sb.append(",\"dfs\":");
        appendResult(sb, dfs);
        return sb.append('}').toString();
    }

    /**
     * Runs a search several times and keeps the fastest run.
     * Why? The very first run is slowed down by Java warming up (JIT
     * compilation), and the computer's other work adds random noise. The first
     * run is thrown away and the best of the next few is reported.
     * The path and visited cells are identical on every run.
     */
    private PathFinder.Result benchmark(PathFinder finder, Cell start, Cell end,
                                        PathFinder.Algorithm algorithm) {
        finder.solve(start, end, algorithm); // warm-up run, result ignored
        PathFinder.Result best = null;
        for (int i = 0; i < TIMING_RUNS; i++) {
            PathFinder.Result r = finder.solve(start, end, algorithm);
            if (best == null || r.getTimeNanos() < best.getTimeNanos()) {
                best = r;
            }
        }
        return best;
    }

    // ------------------------------------------------------------------
    // Reading and validating the request
    // ------------------------------------------------------------------

    private Map<String, Object> readJsonBody(HttpExchange ex) throws IOException {
        byte[] bytes = ex.getRequestBody().readNBytes(MAX_BODY_BYTES + 1);
        if (bytes.length > MAX_BODY_BYTES) {
            throw new ApiException(413, "The request is too large.");
        }
        if (bytes.length == 0) {
            throw new ApiException(400, "The request body is empty. Send a JSON object.");
        }
        Object parsed = Json.parse(new String(bytes, StandardCharsets.UTF_8));
        if (!(parsed instanceof Map)) {
            throw new ApiException(400, "The request body must be a JSON object.");
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> map = (Map<String, Object>) parsed;
        return map;
    }

    private Maze readMaze(Map<String, Object> body) {
        Object gridValue = body.get("grid");
        if (!(gridValue instanceof List)) {
            throw new ApiException(400, "'grid' is missing. Generate a maze first.");
        }
        List<?> rows = (List<?>) gridValue;
        if (rows.size() < Maze.MIN_SIZE || rows.size() > Maze.MAX_SIZE) {
            throw new ApiException(400, "Maze size must be between " + Maze.MIN_SIZE
                    + " and " + Maze.MAX_SIZE + ".");
        }
        int[][] grid = new int[rows.size()][];
        for (int r = 0; r < rows.size(); r++) {
            if (!(rows.get(r) instanceof List)) {
                throw new ApiException(400, "'grid' must be an array of arrays.");
            }
            List<?> row = (List<?>) rows.get(r);
            grid[r] = new int[row.size()];
            for (int c = 0; c < row.size(); c++) {
                grid[r][c] = toInt(row.get(c), "grid value");
            }
        }
        return Maze.fromWallGrid(grid); // throws IllegalArgumentException -> HTTP 400
    }

    private Cell readCell(Map<String, Object> body, String name, Maze maze) {
        Object value = body.get(name);
        if (!(value instanceof Map)) {
            throw new ApiException(400, "'" + name + "' is missing. Select a " + name + " cell first.");
        }
        Map<?, ?> position = (Map<?, ?>) value;
        int row = toInt(position.get("row"), name + ".row");
        int col = toInt(position.get("col"), name + ".col");
        if (!maze.inBounds(row, col)) {
            throw new ApiException(400, "The " + name + " cell (" + row + ", " + col
                    + ") is outside the maze.");
        }
        return maze.getCell(row, col);
    }

    private void requireDifferent(Cell start, Cell end) {
        if (start == end) {
            throw new ApiException(400, "Start and end must be different cells.");
        }
    }

    private int toInt(Object value, String label) {
        if (!(value instanceof Double)) {
            throw new ApiException(400, "'" + label + "' must be a number.");
        }
        double d = (Double) value;
        if (d != Math.rint(d) || Math.abs(d) > 1_000_000) {
            throw new ApiException(400, "'" + label + "' must be a whole number.");
        }
        return (int) d;
    }

    private int parseWholeNumber(String text, String label) {
        try {
            return Integer.parseInt(text.trim());
        } catch (NumberFormatException e) {
            throw new ApiException(400, "'" + label + "' must be a whole number.");
        }
    }

    private Map<String, String> parseQuery(String rawQuery) {
        Map<String, String> map = new HashMap<>();
        if (rawQuery == null || rawQuery.isEmpty()) {
            return map;
        }
        for (String pair : rawQuery.split("&")) {
            int eq = pair.indexOf('=');
            String key = eq < 0 ? pair : pair.substring(0, eq);
            String value = eq < 0 ? "" : pair.substring(eq + 1);
            map.put(URLDecoder.decode(key, StandardCharsets.UTF_8),
                    URLDecoder.decode(value, StandardCharsets.UTF_8));
        }
        return map;
    }

    // ------------------------------------------------------------------
    // Building the response
    // ------------------------------------------------------------------

    private void appendResult(StringBuilder sb, PathFinder.Result r) {
        sb.append("{\"algorithm\":\"").append(r.getAlgorithm().name()).append('"')
          .append(",\"found\":").append(r.isFound())
          .append(",\"pathLength\":").append(r.getPathLength())
          .append(",\"visitedCount\":").append(r.getVisitedCount())
          .append(",\"timeMs\":").append(String.format(Locale.ROOT, "%.3f", r.getTimeMs()))
          .append(",\"visited\":");
        appendCells(sb, r.getVisitedOrder());
        sb.append(",\"path\":");
        appendCells(sb, r.getPath());
        sb.append('}');
    }

    private void appendCells(StringBuilder sb, List<Cell> cells) {
        sb.append('[');
        for (int i = 0; i < cells.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append('[').append(cells.get(i).getRow()).append(',').append(cells.get(i).getCol()).append(']');
        }
        sb.append(']');
    }

    private void send(HttpExchange ex, int status, String contentType, byte[] data) throws IOException {
        ex.getResponseHeaders().set("Content-Type", contentType);
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.sendResponseHeaders(status, data.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(data);
        }
        System.out.println(ex.getRequestMethod() + " " + ex.getRequestURI().getPath() + " -> " + status);
    }

    private void sendJson(HttpExchange ex, int status, String json) throws IOException {
        send(ex, status, "application/json; charset=utf-8", json.getBytes(StandardCharsets.UTF_8));
    }

    // ------------------------------------------------------------------
    // Shared wrapper for API actions: checks URL + method, and turns any
    // problem into a JSON error message. The server never crashes on bad input.
    // ------------------------------------------------------------------

    private interface Action {
        String run(HttpExchange ex) throws Exception;
    }

    /** A problem with the request. Carries the HTTP status code to send back. */
    private static class ApiException extends RuntimeException {
        private static final long serialVersionUID = 1L;
        private final int status;

        ApiException(int status, String message) {
            super(message);
            this.status = status;
        }
    }

    private HttpHandler api(String exactPath, String method, Action action) {
        return ex -> {
            int status = 200;
            String body;
            try {
                if (!ex.getRequestURI().getPath().equals(exactPath)) {
                    throw new ApiException(404, "Unknown API address.");
                }
                if (!ex.getRequestMethod().equals(method)) {
                    ex.getResponseHeaders().set("Allow", method);
                    throw new ApiException(405, "Use " + method + " for this address.");
                }
                body = action.run(ex);
            } catch (ApiException e) {
                status = e.status;
                body = "{\"error\":" + Json.quote(e.getMessage()) + "}";
            } catch (IllegalArgumentException e) { // bad JSON, bad maze, bad query text
                status = 400;
                body = "{\"error\":" + Json.quote(e.getMessage()) + "}";
            } catch (Exception e) {
                e.printStackTrace();
                status = 500;
                body = "{\"error\":\"Unexpected server error. Check the console window.\"}";
            }
            sendJson(ex, status, body);
        };
    }

    // ------------------------------------------------------------------
    // Serving the web page (index.html, style.css, script.js)
    // ------------------------------------------------------------------

    private void serveStaticFile(HttpExchange ex) throws IOException {
        try {
            if (!ex.getRequestMethod().equals("GET")) {
                send(ex, 405, "text/plain; charset=utf-8", "Method not allowed".getBytes(StandardCharsets.UTF_8));
                return;
            }
            String urlPath = ex.getRequestURI().getPath();
            if (urlPath.equals("/")) {
                urlPath = "/index.html";
            }
            Path file = publicDir.resolve(urlPath.substring(1)).normalize();
            // Safety check: never serve files outside the "public" folder (blocks "../" tricks).
            if (!file.startsWith(publicDir) || !Files.isRegularFile(file)) {
                send(ex, 404, "text/plain; charset=utf-8", "Not found".getBytes(StandardCharsets.UTF_8));
                return;
            }
            send(ex, 200, contentType(file.getFileName().toString()), Files.readAllBytes(file));
        } catch (InvalidPathException e) {
            send(ex, 404, "text/plain; charset=utf-8", "Not found".getBytes(StandardCharsets.UTF_8));
        }
    }

    private String contentType(String fileName) {
        String name = fileName.toLowerCase(Locale.ROOT);
        if (name.endsWith(".html")) return "text/html; charset=utf-8";
        if (name.endsWith(".css")) return "text/css; charset=utf-8";
        if (name.endsWith(".js")) return "application/javascript; charset=utf-8";
        if (name.endsWith(".svg")) return "image/svg+xml";
        if (name.endsWith(".png")) return "image/png";
        if (name.endsWith(".ico")) return "image/x-icon";
        return "application/octet-stream";
    }
}
