package maze;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/**
 * Local persistent user accounts, PBKDF2 password hashing, basic session tokens,
 * and per-user game progression storage for MazeX.
 *
 * NOTE: This uses a local JSON file and in-memory session tokens for a college
 * localhost demonstration; it is not intended as a production authentication system.
 */
public class UserStore {

    private static final int PBKDF2_ITERATIONS = 65_536;
    private static final int KEY_LENGTH_BITS = 256;
    private static final int SALT_BYTES = 16;
    private static final long SESSION_TTL_MILLIS = 24L * 60 * 60 * 1000;
    private static final int MAX_RECENT = 8;

    private static final Pattern USERNAME_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{3,24}$");
    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    private final Path storageFile;
    private final SecureRandom secureRandom = new SecureRandom();
    private final Map<String, UserAccount> usersByKey = new LinkedHashMap<>();
    private final Map<String, Session> sessions = new ConcurrentHashMap<>();

    public UserStore(Path storageFile) throws IOException {
        this.storageFile = storageFile.toAbsolutePath().normalize();
        load();
    }

    public static final class Session {
        public final String token;
        public final String userKey;
        public final long expiresAtMillis;

        Session(String token, String userKey, long expiresAtMillis) {
            this.token = token;
            this.userKey = userKey;
            this.expiresAtMillis = expiresAtMillis;
        }
    }

    public static final class LevelRecord {
        public final int level;
        public long bestTimeMs;
        public int bestMoves;
        public int bestPathLength;
        public int optimalLength;
        public int completions;
        public String lastCompletedAt;

        LevelRecord(int level, long bestTimeMs, int bestMoves, int bestPathLength,
                    int optimalLength, int completions, String lastCompletedAt) {
            this.level = level;
            this.bestTimeMs = bestTimeMs;
            this.bestMoves = bestMoves;
            this.bestPathLength = bestPathLength;
            this.optimalLength = optimalLength;
            this.completions = completions;
            this.lastCompletedAt = lastCompletedAt;
        }
    }

    public static final class RecentEntry {
        public final int level;
        public final String stage;
        public final int size;
        public final long timeMs;
        public final int moves;
        public final int pathLength;
        public final int optimalLength;
        public final String completedAt;

        RecentEntry(int level, String stage, int size, long timeMs, int moves,
                    int pathLength, int optimalLength, String completedAt) {
            this.level = level;
            this.stage = stage;
            this.size = size;
            this.timeMs = timeMs;
            this.moves = moves;
            this.pathLength = pathLength;
            this.optimalLength = optimalLength;
            this.completedAt = completedAt;
        }
    }

    public static final class UserAccount {
        public final String username;
        public final String email;
        public final String saltBase64;
        public final String hashBase64;
        public final String createdAt;
        public int currentLevel;
        public int highestUnlockedLevel;
        public int totalGamesPlayed;
        public long totalMoves;
        public long bestTimeMs;
        public int labRuns;
        public boolean matchedOptimalOnce;
        public final Map<Integer, LevelRecord> completedLevels = new LinkedHashMap<>();
        public final List<RecentEntry> recentCompletions = new ArrayList<>();

        UserAccount(String username, String email, String saltBase64, String hashBase64, String createdAt) {
            this.username = username;
            this.email = email;
            this.saltBase64 = saltBase64;
            this.hashBase64 = hashBase64;
            this.createdAt = createdAt;
            this.currentLevel = 1;
            this.highestUnlockedLevel = 1;
        }
    }

    public static final class CompletionOutcome {
        public final UserAccount user;
        public final List<String> newBadges;
        public final int unlockedLevel;

        CompletionOutcome(UserAccount user, List<String> newBadges, int unlockedLevel) {
            this.user = user;
            this.newBadges = newBadges;
            this.unlockedLevel = unlockedLevel;
        }
    }

    public synchronized UserAccount signup(String username, String email, String password, String confirmPassword) {
        String cleanUsername = username == null ? "" : username.trim();
        String cleanEmail = email == null ? "" : email.trim().toLowerCase(Locale.ROOT);

        if (!USERNAME_PATTERN.matcher(cleanUsername).matches()) {
            throw new IllegalArgumentException(
                    "Username must be 3 to 24 characters (letters, numbers, underscore, or hyphen).");
        }
        if (!EMAIL_PATTERN.matcher(cleanEmail).matches() || cleanEmail.length() > 120) {
            throw new IllegalArgumentException("Please enter a valid email address.");
        }
        if (password == null || password.length() < 6 || password.length() > 100) {
            throw new IllegalArgumentException("Password must be between 6 and 100 characters.");
        }
        if (!password.equals(confirmPassword)) {
            throw new IllegalArgumentException("Password and confirm password do not match.");
        }

        String key = cleanUsername.toLowerCase(Locale.ROOT);
        if (usersByKey.containsKey(key)) {
            throw new IllegalArgumentException("That username is already taken.");
        }
        for (UserAccount existing : usersByKey.values()) {
            if (existing.email.equalsIgnoreCase(cleanEmail)) {
                throw new IllegalArgumentException("An account with that email already exists.");
            }
        }

        byte[] salt = new byte[SALT_BYTES];
        secureRandom.nextBytes(salt);
        String saltB64 = Base64.getEncoder().encodeToString(salt);
        String hashB64 = hashPassword(password, salt);

        UserAccount account = new UserAccount(
                cleanUsername, cleanEmail, saltB64, hashB64, Instant.now().toString());
        usersByKey.put(key, account);
        saveQuietly();
        return account;
    }

    public synchronized UserAccount authenticate(String identifier, String password) {
        if (identifier == null || identifier.trim().isEmpty() || password == null || password.isEmpty()) {
            throw new IllegalArgumentException("Please enter both username (or email) and password.");
        }
        String lookup = identifier.trim().toLowerCase(Locale.ROOT);
        UserAccount account = usersByKey.get(lookup);
        if (account == null) {
            for (UserAccount candidate : usersByKey.values()) {
                if (candidate.email.equalsIgnoreCase(lookup)) {
                    account = candidate;
                    break;
                }
            }
        }
        if (account == null) {
            return null;
        }

        byte[] salt = Base64.getDecoder().decode(account.saltBase64);
        byte[] expected = Base64.getDecoder().decode(account.hashBase64);
        byte[] actual = hashPasswordBytes(password, salt);
        if (!MessageDigest.isEqual(expected, actual)) {
            return null;
        }
        return account;
    }

    public String createSession(UserAccount account) {
        byte[] tokenBytes = new byte[32];
        secureRandom.nextBytes(tokenBytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(tokenBytes);
        String key = account.username.toLowerCase(Locale.ROOT);
        sessions.put(token, new Session(token, key, System.currentTimeMillis() + SESSION_TTL_MILLIS));
        return token;
    }

    public synchronized UserAccount getUserByToken(String token) {
        if (token == null || token.isEmpty()) {
            return null;
        }
        Session session = sessions.get(token);
        if (session == null) {
            return null;
        }
        if (System.currentTimeMillis() > session.expiresAtMillis) {
            sessions.remove(token);
            return null;
        }
        return usersByKey.get(session.userKey);
    }

    public void invalidateSession(String token) {
        if (token != null && !token.isEmpty()) {
            sessions.remove(token);
        }
    }

    public synchronized void setCurrentLevel(UserAccount user, int level) {
        if (!LevelManager.isValidLevel(level)) {
            throw new IllegalArgumentException("Invalid level number.");
        }
        if (level > user.highestUnlockedLevel) {
            throw new IllegalArgumentException("Level " + level + " is still locked.");
        }
        user.currentLevel = level;
        saveQuietly();
    }

    public synchronized CompletionOutcome recordCompletion(
            UserAccount user, int level, long timeMs, int moves, int pathLength, int optimalLength) {
        if (!LevelManager.isValidLevel(level)) {
            throw new IllegalArgumentException("Invalid level number.");
        }
        if (level > user.highestUnlockedLevel) {
            throw new IllegalArgumentException("Level " + level + " is locked.");
        }

        List<String> beforeBadges = computeUnlockedBadgeIds(user);

        long safeTimeMs = Math.max(1L, timeMs);
        int safeMoves = Math.max(1, moves);
        int safePathLen = Math.max(1, pathLength);
        String now = Instant.now().toString();

        user.totalGamesPlayed++;
        user.totalMoves += safeMoves;
        if (user.bestTimeMs == 0 || safeTimeMs < user.bestTimeMs) {
            user.bestTimeMs = safeTimeMs;
        }
        if (optimalLength > 0 && safePathLen <= optimalLength) {
            user.matchedOptimalOnce = true;
        }

        LevelRecord existing = user.completedLevels.get(level);
        if (existing == null) {
            user.completedLevels.put(level, new LevelRecord(
                    level, safeTimeMs, safeMoves, safePathLen, optimalLength, 1, now));
        } else {
            existing.completions++;
            existing.lastCompletedAt = now;
            if (safeTimeMs < existing.bestTimeMs) {
                existing.bestTimeMs = safeTimeMs;
            }
            if (safeMoves < existing.bestMoves) {
                existing.bestMoves = safeMoves;
            }
            if (safePathLen < existing.bestPathLength) {
                existing.bestPathLength = safePathLen;
            }
            if (optimalLength > 0) {
                existing.optimalLength = optimalLength;
            }
        }

        if (level == user.highestUnlockedLevel && user.highestUnlockedLevel < LevelManager.TOTAL_LEVELS) {
            user.highestUnlockedLevel++;
        }
        user.currentLevel = Math.min(LevelManager.TOTAL_LEVELS,
                Math.max(user.currentLevel, Math.min(LevelManager.TOTAL_LEVELS, level + 1)));

        user.recentCompletions.add(0, new RecentEntry(
                level,
                LevelManager.getStage(level),
                LevelManager.getSize(level),
                safeTimeMs,
                safeMoves,
                safePathLen,
                optimalLength,
                now));
        while (user.recentCompletions.size() > MAX_RECENT) {
            user.recentCompletions.remove(user.recentCompletions.size() - 1);
        }

        List<String> afterBadges = computeUnlockedBadgeIds(user);
        List<String> newBadges = new ArrayList<>();
        for (String id : afterBadges) {
            if (!beforeBadges.contains(id)) {
                newBadges.add(id);
            }
        }

        saveQuietly();
        return new CompletionOutcome(user, newBadges, user.highestUnlockedLevel);
    }

    public synchronized void recordLabRun(UserAccount user) {
        if (user != null) {
            user.labRuns++;
            saveQuietly();
        }
    }

    public List<String> computeUnlockedBadgeIds(UserAccount user) {
        List<String> badges = new ArrayList<>();
        int completedCount = user.completedLevels.size();
        if (completedCount >= 1) {
            badges.add("first_maze");
        }
        if (allCompletedInRange(user, 1, 10)) {
            badges.add("beginner_champion");
        }
        if (allCompletedInRange(user, 11, 20)) {
            badges.add("intermediate_navigator");
        }
        if (allCompletedInRange(user, 21, 30)) {
            badges.add("mazex_master");
        }
        if (user.matchedOptimalOnce) {
            badges.add("optimal_mind");
        }
        if (user.bestTimeMs > 0 && user.bestTimeMs <= 15_000) {
            badges.add("speed_solver");
        }
        if (user.labRuns >= 1) {
            badges.add("algorithm_explorer");
        }
        return badges;
    }

    private boolean allCompletedInRange(UserAccount user, int from, int to) {
        for (int lvl = from; lvl <= to; lvl++) {
            if (!user.completedLevels.containsKey(lvl)) {
                return false;
            }
        }
        return true;
    }

    // ------------------------------------------------------------------
    // Password hashing (PBKDF2WithHmacSHA256)
    // ------------------------------------------------------------------

    private String hashPassword(String password, byte[] salt) {
        return Base64.getEncoder().encodeToString(hashPasswordBytes(password, salt));
    }

    private byte[] hashPasswordBytes(String password, byte[] salt) {
        try {
            PBEKeySpec spec = new PBEKeySpec(
                    password.toCharArray(), salt, PBKDF2_ITERATIONS, KEY_LENGTH_BITS);
            SecretKeyFactory skf = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
            return skf.generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Password hashing is unavailable in this JDK.", e);
        }
    }

    // ------------------------------------------------------------------
    // File persistence (JSON in data/users.json)
    // ------------------------------------------------------------------

    private synchronized void load() throws IOException {
        usersByKey.clear();
        if (!Files.exists(storageFile)) {
            return;
        }
        String content = Files.readString(storageFile, StandardCharsets.UTF_8).trim();
        if (content.isEmpty()) {
            return;
        }
        Object parsed = Json.parse(content);
        if (!(parsed instanceof Map)) {
            return;
        }
        Map<?, ?> root = (Map<?, ?>) parsed;
        Object usersObj = root.get("users");
        if (!(usersObj instanceof List)) {
            return;
        }
        for (Object item : (List<?>) usersObj) {
            if (!(item instanceof Map)) continue;
            Map<?, ?> u = (Map<?, ?>) item;
            String username = asString(u.get("username"), "");
            String email = asString(u.get("email"), "");
            String salt = asString(u.get("salt"), "");
            String hash = asString(u.get("passwordHash"), "");
            if (username.isEmpty() || salt.isEmpty() || hash.isEmpty()) continue;

            UserAccount account = new UserAccount(
                    username, email, salt, hash, asString(u.get("createdAt"), Instant.now().toString()));
            account.currentLevel = clampLevel(asInt(u.get("currentLevel"), 1));
            account.highestUnlockedLevel = clampLevel(asInt(u.get("highestUnlockedLevel"), 1));
            account.totalGamesPlayed = Math.max(0, asInt(u.get("totalGamesPlayed"), 0));
            account.totalMoves = Math.max(0L, asLong(u.get("totalMoves"), 0L));
            account.bestTimeMs = Math.max(0L, asLong(u.get("bestTimeMs"), 0L));
            account.labRuns = Math.max(0, asInt(u.get("labRuns"), 0));
            account.matchedOptimalOnce = Boolean.TRUE.equals(u.get("matchedOptimalOnce"));

            Object completedObj = u.get("completedLevels");
            if (completedObj instanceof List) {
                for (Object recObj : (List<?>) completedObj) {
                    if (!(recObj instanceof Map)) continue;
                    Map<?, ?> rec = (Map<?, ?>) recObj;
                    int lvl = asInt(rec.get("level"), 0);
                    if (!LevelManager.isValidLevel(lvl)) continue;
                    account.completedLevels.put(lvl, new LevelRecord(
                            lvl,
                            Math.max(1L, asLong(rec.get("bestTimeMs"), 1000L)),
                            Math.max(1, asInt(rec.get("bestMoves"), 1)),
                            Math.max(1, asInt(rec.get("bestPathLength"), 1)),
                            Math.max(0, asInt(rec.get("optimalLength"), 0)),
                            Math.max(1, asInt(rec.get("completions"), 1)),
                            asString(rec.get("lastCompletedAt"), account.createdAt)));
                }
            }

            Object recentObj = u.get("recentCompletions");
            if (recentObj instanceof List) {
                for (Object rObj : (List<?>) recentObj) {
                    if (!(rObj instanceof Map)) continue;
                    Map<?, ?> r = (Map<?, ?>) rObj;
                    int lvl = asInt(r.get("level"), 0);
                    if (!LevelManager.isValidLevel(lvl)) continue;
                    account.recentCompletions.add(new RecentEntry(
                            lvl,
                            asString(r.get("stage"), LevelManager.getStage(lvl)),
                            asInt(r.get("size"), LevelManager.getSize(lvl)),
                            Math.max(1L, asLong(r.get("timeMs"), 1000L)),
                            Math.max(1, asInt(r.get("moves"), 1)),
                            Math.max(1, asInt(r.get("pathLength"), 1)),
                            Math.max(0, asInt(r.get("optimalLength"), 0)),
                            asString(r.get("completedAt"), account.createdAt)));
                }
            }

            usersByKey.put(username.toLowerCase(Locale.ROOT), account);
        }
    }

    private void saveQuietly() {
        try {
            save();
        } catch (IOException e) {
            throw new IllegalStateException("Could not save user data: " + e.getMessage(), e);
        }
    }

    private synchronized void save() throws IOException {
        Path parent = storageFile.getParent();
        if (parent != null && !Files.exists(parent)) {
            Files.createDirectories(parent);
        }

        StringBuilder sb = new StringBuilder();
        sb.append("{\n  \"users\": [\n");
        int uIdx = 0;
        for (UserAccount u : usersByKey.values()) {
            if (uIdx++ > 0) sb.append(",\n");
            sb.append("    {\n");
            sb.append("      \"username\": ").append(Json.quote(u.username)).append(",\n");
            sb.append("      \"email\": ").append(Json.quote(u.email)).append(",\n");
            sb.append("      \"salt\": ").append(Json.quote(u.saltBase64)).append(",\n");
            sb.append("      \"passwordHash\": ").append(Json.quote(u.hashBase64)).append(",\n");
            sb.append("      \"createdAt\": ").append(Json.quote(u.createdAt)).append(",\n");
            sb.append("      \"currentLevel\": ").append(u.currentLevel).append(",\n");
            sb.append("      \"highestUnlockedLevel\": ").append(u.highestUnlockedLevel).append(",\n");
            sb.append("      \"totalGamesPlayed\": ").append(u.totalGamesPlayed).append(",\n");
            sb.append("      \"totalMoves\": ").append(u.totalMoves).append(",\n");
            sb.append("      \"bestTimeMs\": ").append(u.bestTimeMs).append(",\n");
            sb.append("      \"labRuns\": ").append(u.labRuns).append(",\n");
            sb.append("      \"matchedOptimalOnce\": ").append(u.matchedOptimalOnce).append(",\n");

            sb.append("      \"completedLevels\": [");
            List<Integer> levels = new ArrayList<>(u.completedLevels.keySet());
            Collections.sort(levels);
            for (int i = 0; i < levels.size(); i++) {
                if (i > 0) sb.append(',');
                LevelRecord rec = u.completedLevels.get(levels.get(i));
                sb.append("{\"level\":").append(rec.level)
                  .append(",\"bestTimeMs\":").append(rec.bestTimeMs)
                  .append(",\"bestMoves\":").append(rec.bestMoves)
                  .append(",\"bestPathLength\":").append(rec.bestPathLength)
                  .append(",\"optimalLength\":").append(rec.optimalLength)
                  .append(",\"completions\":").append(rec.completions)
                  .append(",\"lastCompletedAt\":").append(Json.quote(rec.lastCompletedAt))
                  .append('}');
            }
            sb.append("],\n");

            sb.append("      \"recentCompletions\": [");
            for (int i = 0; i < u.recentCompletions.size(); i++) {
                if (i > 0) sb.append(',');
                RecentEntry r = u.recentCompletions.get(i);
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
            sb.append("]\n");
            sb.append("    }");
        }
        sb.append("\n  ]\n}\n");

        Path temp = storageFile.resolveSibling(storageFile.getFileName().toString() + ".tmp");
        Files.writeString(temp, sb.toString(), StandardCharsets.UTF_8);
        try {
            Files.move(temp, storageFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(temp, storageFile, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static int clampLevel(int lvl) {
        return Math.max(1, Math.min(LevelManager.TOTAL_LEVELS, lvl));
    }

    private static String asString(Object obj, String fallback) {
        return obj instanceof String ? (String) obj : fallback;
    }

    private static int asInt(Object obj, int fallback) {
        return obj instanceof Double ? ((Double) obj).intValue() : fallback;
    }

    private static long asLong(Object obj, long fallback) {
        return obj instanceof Double ? ((Double) obj).longValue() : fallback;
    }
}
