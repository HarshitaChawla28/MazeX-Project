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
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

/**
 * Receives HTTP requests, calls the maze / pathfinding / auth / level services,
 * and sends JSON back. Also serves the static HTML/CSS/JS files from "public".
 */
public class MazeController {

    private static final int MAX_BODY_BYTES = 1_000_000;
    private static final int DEFAULT_SIZE = 21;
    private static final int TIMING_RUNS = 5;
    private static final String SESSION_COOKIE = "mazex_session";

    private final Path publicDir;
    private final UserStore userStore;

    public MazeController(Path publicDir) throws IOException {
        this(publicDir, new UserStore(Paths.get("data", "users.json")));
    }

    public MazeController(Path publicDir, UserStore userStore) {
        this.publicDir = publicDir.toAbsolutePath().normalize();
        this.userStore = userStore;
    }

    /** Connects every URL to the method that handles it. */
    public void register(HttpServer server) {
        // Authentication endpoints
        server.createContext("/api/auth/signup", api("/api/auth/signup", "POST", this::signup));
        server.createContext("/api/auth/login", api("/api/auth/login", "POST", this::login));
        server.createContext("/api/auth/logout", api("/api/auth/logout", "POST", this::logout));
        server.createContext("/api/auth/me", api("/api/auth/me", "GET", this::me));

        // Protected progression & level endpoints
        server.createContext("/api/progress", api("/api/progress", "GET", this::getProgress));
        server.createContext("/api/levels/play", api("/api/levels/play", "GET", this::playLevel));
        server.createContext("/api/levels/complete", api("/api/levels/complete", "POST", this::completeLevel));

        // Protected maze generation & pathfinding endpoints
        server.createContext("/api/maze", api("/api/maze", "GET", this::generateMaze));
        server.createContext("/api/solve", api("/api/solve", "POST", this::solve));
        server.createContext("/api/compare", api("/api/compare", "POST", this::compare));
        server.createContext("/api/compare-all", api("/api/compare-all", "POST", this::compareAll));

        // Static web frontend
        server.createContext("/", this::serveStaticFile);
    }

    // ------------------------------------------------------------------
    // Authentication handlers
    // ------------------------------------------------------------------

    private String signup(HttpExchange ex) throws IOException {
        Map<String, Object> body = readJsonBody(ex);
        String username = requireString(body, "username");
        String email = requireString(body, "email");
        String password = requireString(body, "password");
        String confirmPassword = requireString(body, "confirmPassword");

        UserStore.UserAccount user = userStore.signup(username, email, password, confirmPassword);
        String token = userStore.createSession(user);
        setSessionCookie(ex, token);

        StringBuilder sb = new StringBuilder();
        sb.append("{\"authenticated\":true,\"message\":\"Account created successfully. Welcome to MazeX!\",\"user\":");
        appendUserSummary(sb, user);
        sb.append(",\"progress\":");
        appendProgress(sb, user);
        return sb.append('}').toString();
    }

    private String login(HttpExchange ex) throws IOException {
        Map<String, Object> body = readJsonBody(ex);
        String username = requireString(body, "username");
        String password = requireString(body, "password");

        UserStore.UserAccount user = userStore.authenticate(username, password);
        if (user == null) {
            throw new ApiException(401, "Invalid username/email or password.");
        }
        String token = userStore.createSession(user);
        setSessionCookie(ex, token);

        StringBuilder sb = new StringBuilder();
        sb.append("{\"authenticated\":true,\"message\":\"Signed in successfully.\",\"user\":");
        appendUserSummary(sb, user);
        sb.append(",\"progress\":");
        appendProgress(sb, user);
        return sb.append('}').toString();
    }

    private String logout(HttpExchange ex) {
        String token = extractSessionToken(ex);
        userStore.invalidateSession(token);
        clearSessionCookie(ex);
        return "{\"authenticated\":false,\"message\":\"You have been logged out.\"}";
    }

    private String me(HttpExchange ex) {
        UserStore.UserAccount user = getAuthenticatedUser(ex);
        if (user == null) {
            return "{\"authenticated\":false}";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("{\"authenticated\":true,\"user\":");
        appendUserSummary(sb, user);
        sb.append(",\"progress\":");
        appendProgress(sb, user);
        return sb.append('}').toString();
    }

    // ------------------------------------------------------------------
    // Level & player progress handlers
    // ------------------------------------------------------------------

    private String getProgress(HttpExchange ex) {
        UserStore.UserAccount user = requireAuth(ex);
        StringBuilder sb = new StringBuilder();
        sb.append("{\"user\":");
        appendUserSummary(sb, user);
        sb.append(",\"progress\":");
        appendProgress(sb, user);
        return sb.append('}').toString();
    }

    private String playLevel(HttpExchange ex) {
        UserStore.UserAccount user = requireAuth(ex);
        Map<String, String> query = parseQuery(ex.getRequestURI().getRawQuery());

        int level = user.currentLevel;
        if (query.containsKey("level")) {
            level = parseWholeNumber(query.get("level"), "level");
        }
        if (!LevelManager.isValidLevel(level)) {
            throw new ApiException(400, "Level must be between 1 and " + LevelManager.TOTAL_LEVELS + ".");
        }
        if (level > user.highestUnlockedLevel) {
            throw new ApiException(403, "Level " + level + " is locked. Complete level "
                    + user.highestUnlockedLevel + " first.");
        }

        boolean freshSeed = "true".equalsIgnoreCase(query.get("fresh"));
        userStore.setCurrentLevel(user, level);

        Maze maze = LevelManager.generateLevelMaze(level, freshSeed);
        Cell start = LevelManager.getStartCell(maze);
        Cell end = LevelManager.getEndCell(maze);
        int size = maze.getSize();

        StringBuilder sb = new StringBuilder();
        sb.append("{\"level\":").append(level)
          .append(",\"stage\":").append(Json.quote(LevelManager.getStage(level)))
          .append(",\"size\":").append(size)
          .append(",\"description\":").append(Json.quote(LevelManager.getDescription(level)))
          .append(",\"start\":{\"row\":").append(start.getRow()).append(",\"col\":").append(start.getCol()).append('}')
          .append(",\"end\":{\"row\":").append(end.getRow()).append(",\"col\":").append(end.getCol()).append('}')
          .append(",\"grid\":");
        appendGrid(sb, maze.toWallGrid());
        return sb.append('}').toString();
    }

    private String completeLevel(HttpExchange ex) throws IOException {
        UserStore.UserAccount user = requireAuth(ex);
        Map<String, Object> body = readJsonBody(ex);

        int level = toInt(body.get("level"), "level");
        if (!LevelManager.isValidLevel(level)) {
            throw new ApiException(400, "Level must be between 1 and " + LevelManager.TOTAL_LEVELS + ".");
        }
        if (level > user.highestUnlockedLevel) {
            throw new ApiException(403, "Level " + level + " is locked.");
        }

        Maze maze = readMaze(body);
        int expectedSize = LevelManager.getSize(level);
        if (maze.getSize() != expectedSize) {
            throw new ApiException(400, "Level " + level + " expects a "
                    + expectedSize + "x" + expectedSize + " maze.");
        }

        Cell start = LevelManager.getStartCell(maze);
        Cell end = LevelManager.getEndCell(maze);
        List<Cell> playerPath = readPath(body, "path", maze);

        if (!LevelManager.isValidPlayerPath(maze, start, end, playerPath)) {
            throw new ApiException(400, "Submitted path is invalid or crosses a maze wall.");
        }

        long timeMs = toLong(body.get("timeMs"), "timeMs", 1L, 86_400_000L);
        int moves = toInt(body.get("moves"), "moves");
        if (moves < playerPath.size() - 1) {
            throw new ApiException(400, "Moves cannot be fewer than the travelled path steps.");
        }

        int travelledLength = playerPath.size() - 1;
        PathFinder.Result bfs = new PathFinder(maze).solve(start, end, PathFinder.Algorithm.BFS);
        int optimalLength = bfs.isFound() ? bfs.getPathLength() : travelledLength;

        UserStore.CompletionOutcome outcome = userStore.recordCompletion(
                user, level, timeMs, moves, travelledLength, optimalLength);

        StringBuilder sb = new StringBuilder();
        sb.append("{\"ok\":true")
          .append(",\"level\":").append(level)
          .append(",\"stage\":").append(Json.quote(LevelManager.getStage(level)))
          .append(",\"size\":").append(expectedSize)
          .append(",\"timeMs\":").append(timeMs)
          .append(",\"moves\":").append(moves)
          .append(",\"pathLength\":").append(travelledLength)
          .append(",\"optimalLength\":").append(optimalLength)
          .append(",\"unlockedLevel\":").append(outcome.unlockedLevel)
          .append(",\"newBadges\":");
        appendStringArray(sb, outcome.newBadges);
        sb.append(",\"progress\":");
        appendProgress(sb, user);
        return sb.append('}').toString();
    }

    // ------------------------------------------------------------------
    // Maze generation and pathfinding handlers
    // ------------------------------------------------------------------

    private String generateMaze(HttpExchange ex) {
        requireAuth(ex);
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
        if (query.containsKey("seed")) {
            random = new Random(parseWholeNumber(query.get("seed"), "seed"));
        }

        Maze maze = new MazeGenerator(random).generate(size, loops);

        StringBuilder sb = new StringBuilder();
        sb.append("{\"size\":").append(size).append(",\"loops\":").append(loops).append(",\"grid\":");
        appendGrid(sb, maze.toWallGrid());
        return sb.append('}').toString();
    }

    private String solve(HttpExchange ex) throws IOException {
        requireAuth(ex);
        Map<String, Object> body = readJsonBody(ex);
        Maze maze = readMaze(body);
        Cell start = readCell(body, "start", maze);
        Cell end = readCell(body, "end", maze);
        requireDifferent(start, end);

        Object algorithmValue = body.get("algorithm");
        PathFinder.Algorithm algorithm = PathFinder.Algorithm.fromString(
                algorithmValue instanceof String ? (String) algorithmValue : null);
        if (algorithm == null) {
            throw new ApiException(400,
                    "'algorithm' must be one of BFS, DFS, HILL_CLIMBING, BIDIRECTIONAL, or A_STAR.");
        }

        PathFinder.Result result = benchmark(new PathFinder(maze), start, end, algorithm);
        StringBuilder sb = new StringBuilder();
        appendResult(sb, result);
        return sb.toString();
    }

    private String compare(HttpExchange ex) throws IOException {
        requireAuth(ex);
        Map<String, Object> body = readJsonBody(ex);
        Maze maze = readMaze(body);
        Cell start = readCell(body, "start", maze);
        Cell end = readCell(body, "end", maze);
        requireDifferent(start, end);

        PathFinder finder = new PathFinder(maze);
        PathFinder.Result bfs = benchmark(finder, start, end, PathFinder.Algorithm.BFS);
        PathFinder.Result dfs = benchmark(finder, start, end, PathFinder.Algorithm.DFS);

        StringBuilder sb = new StringBuilder("{\"bfs\":");
        appendResult(sb, bfs);
        sb.append(",\"dfs\":");
        appendResult(sb, dfs);
        return sb.append('}').toString();
    }

    private String compareAll(HttpExchange ex) throws IOException {
        UserStore.UserAccount user = requireAuth(ex);
        Map<String, Object> body = readJsonBody(ex);
        Maze maze = readMaze(body);
        Cell start = readCell(body, "start", maze);
        Cell end = readCell(body, "end", maze);
        requireDifferent(start, end);

        // Run all five algorithms on the exact same Maze, start, and end.
        PathFinder finder = new PathFinder(maze);
        PathFinder.Result bfs = benchmark(finder, start, end, PathFinder.Algorithm.BFS);
        PathFinder.Result dfs = benchmark(finder, start, end, PathFinder.Algorithm.DFS);
        PathFinder.Result hill = benchmark(finder, start, end, PathFinder.Algorithm.HILL_CLIMBING);
        PathFinder.Result bidi = benchmark(finder, start, end, PathFinder.Algorithm.BIDIRECTIONAL);
        PathFinder.Result astar = benchmark(finder, start, end, PathFinder.Algorithm.A_STAR);

        userStore.recordLabRun(user);

        StringBuilder sb = new StringBuilder();
        sb.append("{\"size\":").append(maze.getSize())
          .append(",\"cellCount\":").append(maze.getSize() * maze.getSize())
          .append(",\"results\":[");
        appendResult(sb, bfs); sb.append(',');
        appendResult(sb, dfs); sb.append(',');
        appendResult(sb, hill); sb.append(',');
        appendResult(sb, bidi); sb.append(',');
        appendResult(sb, astar);
        sb.append("],\"byKey\":{\"bfs\":");
        appendResult(sb, bfs);
        sb.append(",\"dfs\":");
        appendResult(sb, dfs);
        sb.append(",\"hillClimbing\":");
        appendResult(sb, hill);
        sb.append(",\"bidirectional\":");
        appendResult(sb, bidi);
        sb.append(",\"aStar\":");
        appendResult(sb, astar);
        sb.append("},\"progress\":");
        appendProgress(sb, user);
        return sb.append('}').toString();
    }

    /**
     * Runs a search several times and keeps the fastest run to reduce JIT/OS jitter.
     */
    private PathFinder.Result benchmark(PathFinder finder, Cell start, Cell end,
                                        PathFinder.Algorithm algorithm) {
        finder.solve(start, end, algorithm); // warm-up run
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
    // Session helpers
    // ------------------------------------------------------------------

    private UserStore.UserAccount requireAuth(HttpExchange ex) {
        UserStore.UserAccount user = getAuthenticatedUser(ex);
        if (user == null) {
            throw new ApiException(401, "Authentication required. Please log in to continue.");
        }
        return user;
    }

    private UserStore.UserAccount getAuthenticatedUser(HttpExchange ex) {
        String token = extractSessionToken(ex);
        return userStore.getUserByToken(token);
    }

    private String extractSessionToken(HttpExchange ex) {
        String headerToken = ex.getRequestHeaders().getFirst("X-Auth-Token");
        if (headerToken != null && !headerToken.trim().isEmpty()) {
            return headerToken.trim();
        }
        List<String> cookieHeaders = ex.getRequestHeaders().get("Cookie");
        if (cookieHeaders == null) {
            return null;
        }
        for (String header : cookieHeaders) {
            for (String part : header.split(";")) {
                String trimmed = part.trim();
                int eq = trimmed.indexOf('=');
                if (eq > 0 && trimmed.substring(0, eq).trim().equals(SESSION_COOKIE)) {
                    return trimmed.substring(eq + 1).trim();
                }
            }
        }
        return null;
    }

    private void setSessionCookie(HttpExchange ex, String token) {
        ex.getResponseHeaders().add("Set-Cookie",
                SESSION_COOKIE + "=" + token + "; Path=/; HttpOnly; SameSite=Lax");
    }

    private void clearSessionCookie(HttpExchange ex) {
        ex.getResponseHeaders().add("Set-Cookie",
                SESSION_COOKIE + "=; Path=/; Max-Age=0; HttpOnly; SameSite=Lax");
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

    private String requireString(Map<String, Object> body, String field) {
        Object val = body.get(field);
        if (!(val instanceof String)) {
            throw new ApiException(400, "'" + field + "' is required.");
        }
        return (String) val;
    }

    private Maze readMaze(Map<String, Object> body) {
        Object gridValue = body.get("grid");
        if (!(gridValue instanceof List)) {
            throw new ApiException(400, "'grid' is missing. Generate or load a maze first.");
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
        return Maze.fromWallGrid(grid);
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

    private List<Cell> readPath(Map<String, Object> body, String name, Maze maze) {
        Object value = body.get(name);
        if (!(value instanceof List)) {
            throw new ApiException(400, "'" + name + "' must be an array of [row, col] coordinates.");
        }
        List<?> raw = (List<?>) value;
        if (raw.size() < 2 || raw.size() > 25_000) {
            throw new ApiException(400, "Player path length is invalid.");
        }
        List<Cell> path = new ArrayList<>(raw.size());
        for (int i = 0; i < raw.size(); i++) {
            Object item = raw.get(i);
            if (!(item instanceof List) || ((List<?>) item).size() != 2) {
                throw new ApiException(400, "Each path entry must be a [row, col] pair.");
            }
            List<?> pair = (List<?>) item;
            int row = toInt(pair.get(0), name + "[" + i + "][0]");
            int col = toInt(pair.get(1), name + "[" + i + "][1]");
            if (!maze.inBounds(row, col)) {
                throw new ApiException(400, "Path cell (" + row + ", " + col + ") is outside the maze.");
            }
            path.add(maze.getCell(row, col));
        }
        return path;
    }

    private void requireDifferent(Cell start, Cell end) {
        if (start == end) {
            throw new ApiException(400, "Start and end must be different cells.");
        }
    }

    private int toInt(Object value, String label) {
        return (int) toLong(value, label, -1_000_000L, 1_000_000L);
    }

    private long toLong(Object value, String label, long min, long max) {
        if (!(value instanceof Double)) {
            throw new ApiException(400, "'" + label + "' must be a number.");
        }
        double d = (Double) value;
        if (d != Math.rint(d) || d < min || d > max) {
            throw new ApiException(400, "'" + label + "' must be a whole number between "
                    + min + " and " + max + ".");
        }
        return (long) d;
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
    // JSON response builders
    // ------------------------------------------------------------------

    private void appendUserSummary(StringBuilder sb, UserStore.UserAccount user) {
        sb.append("{\"username\":").append(Json.quote(user.username))
          .append(",\"email\":").append(Json.quote(user.email))
          .append(",\"createdAt\":").append(Json.quote(user.createdAt))
          .append('}');
    }

    private void appendProgress(StringBuilder sb, UserStore.UserAccount user) {
        int completedCount = user.completedLevels.size();
        int pct = (int) Math.round((completedCount * 100.0) / LevelManager.TOTAL_LEVELS);
        List<String> badges = userStore.computeUnlockedBadgeIds(user);

        sb.append("{\"username\":").append(Json.quote(user.username))
          .append(",\"currentLevel\":").append(user.currentLevel)
          .append(",\"highestUnlockedLevel\":").append(user.highestUnlockedLevel)
          .append(",\"totalLevels\":").append(LevelManager.TOTAL_LEVELS)
          .append(",\"completedCount\":").append(completedCount)
          .append(",\"completionPercent\":").append(pct)
          .append(",\"totalGamesPlayed\":").append(user.totalGamesPlayed)
          .append(",\"bestTimeMs\":").append(user.bestTimeMs)
          .append(",\"totalMoves\":").append(user.totalMoves)
          .append(",\"labRuns\":").append(user.labRuns)
          .append(",\"badges\":");
        appendStringArray(sb, badges);

        sb.append(",\"recentCompletions\":[");
        for (int i = 0; i < user.recentCompletions.size(); i++) {
            if (i > 0) sb.append(',');
            UserStore.RecentEntry r = user.recentCompletions.get(i);
            sb.append("{\"level\":").append(r.level)
              .append(",\"stage\":").append(Json.quote(r.stage))
              .append(",\"size\":").append(r.size)
              .append(",\"timeMs\":").append(r.timeMs)
              .append(",\"moves\":").append(r.moves)
              .append(",\"pathLength\":").append(r.pathLength)
              .append(",\"optimalLength\":").append(r.optimalLength)
              .append(",\"completedAt\":").append(Json.quote(r.completedAt))
              .append('}');
        }
        sb.append("],\"levels\":[");
        for (int lvl = 1; lvl <= LevelManager.TOTAL_LEVELS; lvl++) {
            if (lvl > 1) sb.append(',');
            UserStore.LevelRecord rec = user.completedLevels.get(lvl);
            boolean unlocked = lvl <= user.highestUnlockedLevel;
            boolean completed = rec != null;
            sb.append("{\"level\":").append(lvl)
              .append(",\"stage\":").append(Json.quote(LevelManager.getStage(lvl)))
              .append(",\"size\":").append(LevelManager.getSize(lvl))
              .append(",\"unlocked\":").append(unlocked)
              .append(",\"completed\":").append(completed);
            if (rec != null) {
                sb.append(",\"bestTimeMs\":").append(rec.bestTimeMs)
                  .append(",\"bestMoves\":").append(rec.bestMoves)
                  .append(",\"bestPathLength\":").append(rec.bestPathLength)
                  .append(",\"optimalLength\":").append(rec.optimalLength)
                  .append(",\"completions\":").append(rec.completions);
            }
            sb.append('}');
        }
        sb.append("]}");
    }

    private void appendGrid(StringBuilder sb, int[][] grid) {
        sb.append('[');
        for (int r = 0; r < grid.length; r++) {
            if (r > 0) sb.append(',');
            sb.append('[');
            for (int c = 0; c < grid[r].length; c++) {
                if (c > 0) sb.append(',');
                sb.append(grid[r][c]);
            }
            sb.append(']');
        }
        sb.append(']');
    }

    private void appendStringArray(StringBuilder sb, List<String> items) {
        sb.append('[');
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(Json.quote(items.get(i)));
        }
        sb.append(']');
    }

    private void appendResult(StringBuilder sb, PathFinder.Result r) {
        PathFinder.Algorithm alg = r.getAlgorithm();
        sb.append("{\"algorithm\":").append(Json.quote(alg.name()))
          .append(",\"algorithmName\":").append(Json.quote(alg.getFullName()))
          .append(",\"found\":").append(r.isFound())
          .append(",\"pathLength\":").append(r.getPathLength())
          .append(",\"visitedCount\":").append(r.getVisitedCount())
          .append(",\"exploredCount\":").append(r.getExploredCount())
          .append(",\"timeMs\":").append(String.format(Locale.ROOT, "%.3f", r.getTimeMs()))
          .append(",\"timeNanos\":").append(r.getTimeNanos())
          .append(",\"timeComplexity\":").append(Json.quote(alg.getTimeComplexity()))
          .append(",\"spaceComplexity\":").append(Json.quote(alg.getSpaceComplexity()))
          .append(",\"guaranteesShortest\":").append(alg.guaranteesShortest())
          .append(",\"note\":").append(Json.quote(r.getNote()))
          .append(",\"visited\":");
        appendCells(sb, r.getVisitedOrder());
        sb.append(",\"path\":");
        appendCells(sb, r.getPath());
        sb.append(",\"visitedStart\":");
        appendCells(sb, r.getVisitedStart());
        sb.append(",\"visitedEnd\":");
        appendCells(sb, r.getVisitedEnd());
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
    // Shared wrapper for API actions
    // ------------------------------------------------------------------

    private interface Action {
        String run(HttpExchange ex) throws Exception;
    }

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
            } catch (IllegalArgumentException e) {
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
    // Serving the web page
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
