package org.safetouch.bar;

import android.content.Context;
import android.content.SharedPreferences;
import android.view.Surface;

import java.util.ArrayList;
import java.util.List;

/**
 * Stores touchscreen dead zones in a 16x10 grid normalized to natural display orientation (ROTATION_0),
 * converts coordinates across all 4 display rotations, and computes strictly safe touchable edges/spans
 * so the navigation bar can NEVER get trapped in a dead zone.
 */
public final class DeadZoneStore {
    public static final int GRID_COLS = 16;
    public static final int GRID_ROWS = 10;

    public static final int EDGE_AUTO = -1;
    public static final int EDGE_BOTTOM = 0;
    public static final int EDGE_TOP = 1;
    public static final int EDGE_LEFT = 2;
    public static final int EDGE_RIGHT = 3;

    public static final int ROT_SYSTEM = 0;
    public static final int ROT_FULL_SENSOR = 1;

    private static final String PREFS = "safetouch_prefs";
    private static final String KEY_DEAD_MAP = "dead_map_v1";
    private static final String KEY_HAS_SCAN = "has_scan_v1";
    private static final String KEY_BAR_ENABLED = "bar_enabled";
    private static final String KEY_MASK_ENABLED = "mask_enabled";
    private static final String KEY_MASK_ALPHA = "mask_alpha";
    private static final String KEY_ROTATION_MODE = "rotation_mode_v2";
    private static final String KEY_ROTATION_LOCKED = "rotation_locked_v2";
    private static final String KEY_LOCKED_ORIENTATION = "locked_orientation_v2";
    private static final String KEY_EDGE_OVERRIDE = "edge_override";
    private static final String KEY_AUTO_HIDE_MODE = "auto_hide_mode";
    private static final String KEY_KEYBOARD_MASK = "keyboard_mask_enabled";

    public static final class EdgePlacement {
        public final int edge;
        public final boolean horizontal;
        /** Safe segment start/end along the chosen edge in [0f..1f] of screen length. */
        public final float safeStart;
        public final float safeEnd;
        /** Fraction of samples on the chosen edge that are touchable [0..1]. */
        public final float safeRatio;
        /** True if this edge had to fall back automatically because a manual override was unsafe. */
        public final boolean autoFallback;

        public EdgePlacement(int edge, boolean horizontal, float safeStart, float safeEnd,
                             float safeRatio, boolean autoFallback) {
            this.edge = edge;
            this.horizontal = horizontal;
            this.safeStart = safeStart;
            this.safeEnd = safeEnd;
            this.safeRatio = safeRatio;
            this.autoFallback = autoFallback;
        }

        public float getSpanLength() {
            return safeEnd - safeStart;
        }

        public boolean isSafeForBar() {
            return getSpanLength() >= 0.42f && safeRatio >= 0.55f;
        }

        public String getEdgeLabelThai() {
            switch (edge) {
                case EDGE_BOTTOM: return "ขอบล่าง";
                case EDGE_TOP: return "ขอบบน";
                case EDGE_LEFT: return "ขอบซ้าย";
                case EDGE_RIGHT: return "ขอบขวา";
                default: return "อัตโนมัติ";
            }
        }
    }

    private final SharedPreferences prefs;

    public DeadZoneStore(Context ctx) {
        this.prefs = ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public boolean[][] loadDeadGrid() {
        boolean[][] grid = new boolean[GRID_ROWS][GRID_COLS];
        String encoded = prefs.getString(KEY_DEAD_MAP, null);
        if (encoded == null || encoded.length() != GRID_ROWS * GRID_COLS) {
            return grid;
        }
        int idx = 0;
        for (int r = 0; r < GRID_ROWS; r++) {
            for (int c = 0; c < GRID_COLS; c++) {
                grid[r][c] = encoded.charAt(idx++) == '1';
            }
        }
        return grid;
    }

    public void saveDeadGrid(boolean[][] grid) {
        StringBuilder sb = new StringBuilder(GRID_ROWS * GRID_COLS);
        for (int r = 0; r < GRID_ROWS; r++) {
            for (int c = 0; c < GRID_COLS; c++) {
                sb.append(grid[r][c] ? '1' : '0');
            }
        }
        prefs.edit()
                .putString(KEY_DEAD_MAP, sb.toString())
                .putBoolean(KEY_HAS_SCAN, true)
                .putInt(KEY_EDGE_OVERRIDE, EDGE_AUTO)
                .apply();
    }

    public void clearDeadGrid() {
        prefs.edit()
                .remove(KEY_DEAD_MAP)
                .putBoolean(KEY_HAS_SCAN, false)
                .putInt(KEY_EDGE_OVERRIDE, EDGE_AUTO)
                .apply();
    }

    public boolean hasScan() { return prefs.getBoolean(KEY_HAS_SCAN, false); }

    public int countDeadCells() {
        boolean[][] g = loadDeadGrid();
        int count = 0;
        for (int r = 0; r < GRID_ROWS; r++) {
            for (int c = 0; c < GRID_COLS; c++) {
                if (g[r][c]) count++;
            }
        }
        return count;
    }

    public boolean isBarEnabled() { return prefs.getBoolean(KEY_BAR_ENABLED, true); }
    public void setBarEnabled(boolean v) { prefs.edit().putBoolean(KEY_BAR_ENABLED, v).apply(); }

    public boolean isMaskEnabled() { return prefs.getBoolean(KEY_MASK_ENABLED, true); }
    public void setMaskEnabled(boolean v) { prefs.edit().putBoolean(KEY_MASK_ENABLED, v).apply(); }

    /** ~36% dark tint by default so keyboard letters stay clearly readable beneath the warning box. */
    public int getMaskAlpha() { return prefs.getInt(KEY_MASK_ALPHA, 92); }
    public void setMaskAlpha(int a) { prefs.edit().putInt(KEY_MASK_ALPHA, a).apply(); }

    /** Default unlocked rotation mode is 4-way full sensor auto-rotate. */
    public int getRotationMode() {
        int raw = prefs.getInt(KEY_ROTATION_MODE, ROT_FULL_SENSOR);
        return (raw == ROT_SYSTEM) ? ROT_SYSTEM : ROT_FULL_SENSOR;
    }
    public void setRotationMode(int mode) {
        prefs.edit().putInt(KEY_ROTATION_MODE, (mode == ROT_SYSTEM) ? ROT_SYSTEM : ROT_FULL_SENSOR).apply();
    }

    public boolean isRotationLocked() { return prefs.getBoolean(KEY_ROTATION_LOCKED, false); }
    public void setRotationLocked(boolean locked) { prefs.edit().putBoolean(KEY_ROTATION_LOCKED, locked).apply(); }

    public int getLockedOrientation() {
        return prefs.getInt(KEY_LOCKED_ORIENTATION, android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LOCKED);
    }
    public void setLockedOrientation(int activityInfoOrientation) {
        prefs.edit().putInt(KEY_LOCKED_ORIENTATION, activityInfoOrientation).apply();
    }

    public int getEdgeOverride() { return prefs.getInt(KEY_EDGE_OVERRIDE, EDGE_AUTO); }
    public void setEdgeOverride(int edge) { prefs.edit().putInt(KEY_EDGE_OVERRIDE, edge).apply(); }

    public boolean isAutoHideMode() { return prefs.getBoolean(KEY_AUTO_HIDE_MODE, true); }
    public void setAutoHideMode(boolean v) { prefs.edit().putBoolean(KEY_AUTO_HIDE_MODE, v).apply(); }

    public boolean isKeyboardMaskEnabled() { return prefs.getBoolean(KEY_KEYBOARD_MASK, true); }
    public void setKeyboardMaskEnabled(boolean v) { prefs.edit().putBoolean(KEY_KEYBOARD_MASK, v).apply(); }

    public static float[] screenToNatural(float sx, float sy, int rotation) {
        switch (rotation) {
            case Surface.ROTATION_90:
                return new float[]{1f - sy, sx};
            case Surface.ROTATION_180:
                return new float[]{1f - sx, 1f - sy};
            case Surface.ROTATION_270:
                return new float[]{sy, 1f - sx};
            case Surface.ROTATION_0:
            default:
                return new float[]{sx, sy};
        }
    }

    public static float[] naturalToScreen(float nx, float ny, int rotation) {
        switch (rotation) {
            case Surface.ROTATION_90:
                return new float[]{ny, 1f - nx};
            case Surface.ROTATION_180:
                return new float[]{1f - nx, 1f - ny};
            case Surface.ROTATION_270:
                return new float[]{1f - ny, nx};
            case Surface.ROTATION_0:
            default:
                return new float[]{nx, ny};
        }
    }

    public static boolean isScreenPointDead(boolean[][] naturalGrid, float sx, float sy, int rotation) {
        float[] n = screenToNatural(sx, sy, rotation);
        int col = clamp((int) (n[0] * GRID_COLS), 0, GRID_COLS - 1);
        int row = clamp((int) (n[1] * GRID_ROWS), 0, GRID_ROWS - 1);
        return naturalGrid[row][col];
    }

    /**
     * Evaluates edges and returns the safest touchable placement.
     * Anti-trap protection: even if a manual edge override is set, if that edge is unsafe
     * in the current rotation, it automatically escapes to the safest touchable edge!
     */
    public EdgePlacement chooseBestPlacement(int rotation, int screenW, int screenH) {
        boolean[][] grid = loadDeadGrid();
        int override = getEdgeOverride();
        if (override != EDGE_AUTO) {
            EdgePlacement chosen = evaluateEdge(grid, override, rotation, false);
            if (chosen.isSafeForBar()) {
                return chosen;
            }
            // Anti-trap escape: chosen edge has dead zones in this rotation -> pick best safe edge!
            EdgePlacement safe = pickBestAutoEdge(grid, rotation, screenW, screenH, true);
            return safe;
        }
        return pickBestAutoEdge(grid, rotation, screenW, screenH, false);
    }

    /**
     * Cycles to the next SAFE edge (skipping any dead/unusable edges so tapping Move Edge
     * can NEVER trap the menu bar inside a dead zone).
     */
    public int nextSafeEdge(int currentActiveEdge, int rotation, int screenW, int screenH) {
        boolean[][] grid = loadDeadGrid();
        int[] all = new int[]{EDGE_BOTTOM, EDGE_TOP, EDGE_LEFT, EDGE_RIGHT};
        List<Integer> safeEdges = new ArrayList<Integer>();
        for (int e : all) {
            EdgePlacement ep = evaluateEdge(grid, e, rotation, false);
            if (ep.isSafeForBar()) {
                safeEdges.add(e);
            }
        }
        if (safeEdges.isEmpty()) {
            // Extreme damage fallback: pick single best edge via Smart Auto
            return EDGE_AUTO;
        }
        int idx = safeEdges.indexOf(currentActiveEdge);
        if (idx < 0) {
            return safeEdges.get(0);
        }
        return safeEdges.get((idx + 1) % safeEdges.size());
    }

    public int countUnsafeEdges(int rotation) {
        boolean[][] grid = loadDeadGrid();
        int unsafe = 0;
        for (int e = 0; e < 4; e++) {
            if (!evaluateEdge(grid, e, rotation, false).isSafeForBar()) {
                unsafe++;
            }
        }
        return unsafe;
    }

    private EdgePlacement pickBestAutoEdge(boolean[][] grid, int rotation, int screenW, int screenH, boolean fallbackFlag) {
        boolean isLandscape = screenW >= screenH;
        int[] order = isLandscape
                ? new int[]{EDGE_BOTTOM, EDGE_TOP, EDGE_LEFT, EDGE_RIGHT}
                : new int[]{EDGE_BOTTOM, EDGE_RIGHT, EDGE_LEFT, EDGE_TOP};

        EdgePlacement best = null;
        float bestScore = -100f;
        for (int i = 0; i < order.length; i++) {
            EdgePlacement ep = evaluateEdge(grid, order[i], rotation, fallbackFlag);
            float spanLen = ep.getSpanLength();
            float score = spanLen * 2.5f + ep.safeRatio * 1.5f + (order.length - i) * 0.04f;
            if (!ep.isSafeForBar()) {
                score -= 3.0f;
            }
            if (score > bestScore) {
                bestScore = score;
                best = ep;
            }
        }
        return best != null ? best : new EdgePlacement(EDGE_BOTTOM, true, 0f, 1f, 1f, fallbackFlag);
    }

    private EdgePlacement evaluateEdge(boolean[][] grid, int edge, int rotation, boolean autoFallback) {
        final int samples = 24;
        boolean horizontal = (edge == EDGE_BOTTOM || edge == EDGE_TOP);
        boolean[] good = new boolean[samples];
        int goodCount = 0;

        // Check 3 inward depths (4%, 10%, 16%) so dead zones near the bar/status bar are caught accurately
        final float[] depths = new float[]{0.04f, 0.10f, 0.16f};

        for (int i = 0; i < samples; i++) {
            float t = (i + 0.5f) / samples;
            boolean anyDead = false;
            for (float d : depths) {
                boolean dead;
                switch (edge) {
                    case EDGE_BOTTOM:
                        dead = isScreenPointDead(grid, t, 1f - d, rotation);
                        break;
                    case EDGE_TOP:
                        dead = isScreenPointDead(grid, t, d, rotation);
                        break;
                    case EDGE_LEFT:
                        dead = isScreenPointDead(grid, d, t, rotation);
                        break;
                    case EDGE_RIGHT:
                    default:
                        dead = isScreenPointDead(grid, 1f - d, t, rotation);
                        break;
                }
                if (dead) {
                    anyDead = true;
                    break;
                }
            }
            good[i] = !anyDead;
            if (good[i]) goodCount++;
        }

        int bestStart = 0, bestLen = 0;
        int curStart = 0, curLen = 0;
        for (int i = 0; i < samples; i++) {
            if (good[i]) {
                if (curLen == 0) curStart = i;
                curLen++;
                if (curLen > bestLen) {
                    bestLen = curLen;
                    bestStart = curStart;
                }
            } else {
                curLen = 0;
            }
        }

        float s0 = bestLen > 0 ? (float) bestStart / samples : 0.25f;
        float s1 = bestLen > 0 ? (float) (bestStart + bestLen) / samples : 0.75f;
        return new EdgePlacement(edge, horizontal, s0, s1, (float) goodCount / samples, autoFallback);
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }
}
