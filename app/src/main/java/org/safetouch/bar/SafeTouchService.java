package org.safetouch.bar;

import android.accessibilityservice.AccessibilityService;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Display;
import android.view.Gravity;
import android.view.Surface;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Core SafeTouch Bar AccessibilityService (v0.6):
 * 1. Smart Auto-Relocating Navigation Bar with anti-trap dead-zone avoidance.
 * 2. 1-Tap Instant Screen Rotation (checks real current orientation and rotates immediately;
 *    long-press returns to 4-way Auto Sensor).
 * 3. Cinema Auto-Hide Mode (collapses to single subtle button + hides dead-zone mask after 4s).
 * 4. Smart Keyboard-Aware Mask (auto-shows translucent dead-zone overlay while typing, zero text reading).
 * 5. Manual Pin Mask (long-press ⊕ or tap ▣ to pin/unpin dead-zone overlay for Captive Portals).
 */
public class SafeTouchService extends AccessibilityService {

    public static final String ACTION_REFRESH = "org.safetouch.bar.ACTION_REFRESH";
    public static final String ACTION_PAUSE_OVERLAY = "org.safetouch.bar.ACTION_PAUSE_OVERLAY";
    public static final String ACTION_STATUS_CHANGED = "org.safetouch.bar.ACTION_STATUS_CHANGED";

    private static volatile boolean sRunning = false;
    private static volatile String sLastPlacementSummary = "ยังไม่ได้เปิดใช้งาน";

    public static boolean isRunning() { return sRunning; }
    public static String getLastPlacementSummary() { return sLastPlacementSummary; }

    private WindowManager wm;
    private DisplayManager displayManager;
    private DeadZoneStore store;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private DeadZoneMaskView maskView;
    private LinearLayout navBarView;
    private View rotationHelperView;

    private boolean pausedForScan = false;
    private boolean collapsed = true;
    private boolean maskPinned = false;
    private boolean keyboardMaskActive = false;
    private int lastRotation = -1;
    private int appliedRotationMode = -999;
    private int currentActiveEdge = DeadZoneStore.EDGE_BOTTOM;

    private static final long AUTO_COLLAPSE_DELAY_MS = 4000L;
    private static final long KEYBOARD_MASK_TIMEOUT_MS = 5500L;

    private final Runnable autoCollapseRunnable = new Runnable() {
        @Override
        public void run() {
            if (!collapsed && store != null && store.isAutoHideMode()) {
                collapsed = true;
                rebuildOverlays();
            }
        }
    };

    private final Runnable hideKeyboardMaskRunnable = new Runnable() {
        @Override
        public void run() {
            if (keyboardMaskActive) {
                keyboardMaskActive = false;
                rebuildOverlays();
            }
        }
    };

    private final DisplayManager.DisplayListener displayListener = new DisplayManager.DisplayListener() {
        @Override public void onDisplayAdded(int displayId) {}
        @Override public void onDisplayRemoved(int displayId) {}
        @Override
        public void onDisplayChanged(int displayId) {
            if (displayId == Display.DEFAULT_DISPLAY) {
                int rot = wm.getDefaultDisplay().getRotation();
                if (rot != lastRotation) {
                    lastRotation = rot;
                    handler.post(new Runnable() {
                        @Override public void run() { rebuildOverlays(); }
                    });
                }
            }
        }
    };

    private final BroadcastReceiver controlReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String act = intent.getAction();
            if (ACTION_PAUSE_OVERLAY.equals(act)) {
                pausedForScan = true;
                removeOverlays();
            } else if (ACTION_REFRESH.equals(act)) {
                pausedForScan = false;
                rebuildOverlays();
            }
        }
    };

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        sRunning = true;
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        displayManager = (DisplayManager) getSystemService(DISPLAY_SERVICE);
        store = new DeadZoneStore(this);
        lastRotation = wm.getDefaultDisplay().getRotation();
        collapsed = store.isAutoHideMode();

        IntentFilter filter = new IntentFilter();
        filter.addAction(ACTION_REFRESH);
        filter.addAction(ACTION_PAUSE_OVERLAY);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(controlReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(controlReceiver, filter);
        }
        displayManager.registerDisplayListener(displayListener, handler);

        rebuildOverlays();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // Privacy-first: NEVER read event text or window content!
        // Only detect typing/input focus events to auto-show the translucent dead-zone overlay on keyboard.
        if (event == null || store == null || pausedForScan || !store.isKeyboardMaskEnabled()) {
            return;
        }
        if (!store.isMaskEnabled() || store.countDeadCells() == 0) {
            return;
        }

        int type = event.getEventType();
        boolean isTypingSignal = false;
        if (type == AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED) {
            isTypingSignal = true;
        } else if (type == AccessibilityEvent.TYPE_VIEW_FOCUSED) {
            CharSequence cls = event.getClassName();
            if (cls != null) {
                String name = cls.toString();
                if (name.contains("EditText") || name.contains("AutoComplete")
                        || name.contains("SearchView") || event.isPassword()) {
                    isTypingSignal = true;
                }
            }
        }

        if (isTypingSignal) {
            boolean wasActive = keyboardMaskActive;
            keyboardMaskActive = true;
            handler.removeCallbacks(hideKeyboardMaskRunnable);
            handler.postDelayed(hideKeyboardMaskRunnable, KEYBOARD_MASK_TIMEOUT_MS);
            if (!wasActive && collapsed && !maskPinned) {
                handler.post(new Runnable() {
                    @Override public void run() { rebuildOverlays(); }
                });
            }
        }
    }

    @Override
    public void onInterrupt() {}

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (wm != null) {
            lastRotation = wm.getDefaultDisplay().getRotation();
            handler.post(new Runnable() {
                @Override public void run() { rebuildOverlays(); }
            });
        }
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        sRunning = false;
        sLastPlacementSummary = "ปิดอยู่";
        handler.removeCallbacks(autoCollapseRunnable);
        handler.removeCallbacks(hideKeyboardMaskRunnable);
        try { unregisterReceiver(controlReceiver); } catch (Exception ignored) {}
        try {
            if (displayManager != null) displayManager.unregisterDisplayListener(displayListener);
        } catch (Exception ignored) {}
        removeOverlays();
        removeRotationHelper();
    }

    private boolean canDrawOverlay() {
        if (Build.VERSION.SDK_INT >= 23) {
            return Settings.canDrawOverlays(this);
        }
        return true;
    }

    private int getInteractiveOverlayType() {
        if (Build.VERSION.SDK_INT >= 26) {
            return WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;
        }
        return WindowManager.LayoutParams.TYPE_PHONE;
    }

    private int getPassiveOverlayType() {
        if (Build.VERSION.SDK_INT >= 26) {
            return WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;
        }
        return WindowManager.LayoutParams.TYPE_SYSTEM_OVERLAY;
    }

    private void rebuildOverlays() {
        handler.removeCallbacks(autoCollapseRunnable);
        removeOverlays();
        applyRotationHelper();

        if (pausedForScan || !canDrawOverlay()) {
            return;
        }

        Display display = wm.getDefaultDisplay();
        int rotation = display.getRotation();
        Point size = new Point();
        display.getSize(size);

        boolean autoHide = store.isAutoHideMode();
        // Show dead-zone mask when:
        // - auto-hide is OFF, OR
        // - bar is expanded, OR
        // - user pinned the mask (long-press ⊕ / tap ▣), OR
        // - user is actively typing on the keyboard (Smart Keyboard Mask)
        boolean shouldShowMask = store.isMaskEnabled()
                && store.countDeadCells() > 0
                && (!autoHide || !collapsed || maskPinned || keyboardMaskActive);

        // 1. Translucent Dead-Zone Visual Mask (non-touchable, draws over keyboard too)
        if (shouldShowMask) {
            maskView = new DeadZoneMaskView(this, store.loadDeadGrid(), rotation, store.getMaskAlpha());
            WindowManager.LayoutParams mlp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    getPassiveOverlayType(),
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            mlp.gravity = Gravity.TOP | Gravity.LEFT;
            try {
                wm.addView(maskView, mlp);
            } catch (Exception ignored) {
                maskView = null;
            }
        }

        // 2. Smart Auto-Relocating Navigation Bar (with anti-trap protection)
        if (store.isBarEnabled()) {
            DeadZoneStore.EdgePlacement placement = store.chooseBestPlacement(rotation, size.x, size.y);
            currentActiveEdge = placement.edge;
            int safePct = Math.round(placement.safeRatio * 100f);
            String extra = maskPinned ? ", ปักหมุดจุดบอด" : (keyboardMaskActive ? ", โหมดคีย์บอร์ด" : (collapsed ? ", หดเก็บ" : ", ขยายอยู่"));
            if (placement.autoFallback) {
                extra += ", หนีจุดบอดอัตโนมัติ";
            }
            sLastPlacementSummary = placement.getEdgeLabelThai()
                    + " (ทัชติด " + safePct + "%, หมุน " + (rotation * 90) + "°" + extra + ")";

            navBarView = buildNavBar(placement.horizontal);
            WindowManager.LayoutParams blp = createBarLayoutParams(placement, size.x, size.y);
            try {
                wm.addView(navBarView, blp);
            } catch (Exception ignored) {
                navBarView = null;
            }

            if (autoHide && !collapsed) {
                scheduleAutoCollapse();
            }
        } else {
            sLastPlacementSummary = "ปิดแถบเมนูไว้";
        }
        sendBroadcast(new Intent(ACTION_STATUS_CHANGED).setPackage(getPackageName()));
    }

    private void scheduleAutoCollapse() {
        handler.removeCallbacks(autoCollapseRunnable);
        if (store != null && store.isAutoHideMode() && !collapsed) {
            handler.postDelayed(autoCollapseRunnable, AUTO_COLLAPSE_DELAY_MS);
        }
    }

    private WindowManager.LayoutParams createBarLayoutParams(
            DeadZoneStore.EdgePlacement p, int screenW, int screenH) {
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                getInteractiveOverlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);

        int margin = dp(10);
        int statusBarH = getStatusBarHeight();
        float centerFrac = (p.safeStart + p.safeEnd) * 0.5f;
        int maxHorizShift = Math.max(0, (int) (screenW * 0.36f));
        int maxVertShift = Math.max(0, (int) (screenH * 0.36f));

        // Anchor strictly to physical edge (LEFT/RIGHT/TOP/BOTTOM) centered in the verified touchable span
        switch (p.edge) {
            case DeadZoneStore.EDGE_TOP:
                lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
                lp.x = clamp(Math.round((centerFrac - 0.5f) * screenW), -maxHorizShift, maxHorizShift);
                lp.y = margin + statusBarH;
                break;
            case DeadZoneStore.EDGE_LEFT:
                lp.gravity = Gravity.LEFT | Gravity.CENTER_VERTICAL;
                lp.x = margin;
                lp.y = clamp(Math.round((centerFrac - 0.5f) * screenH), -maxVertShift, maxVertShift);
                break;
            case DeadZoneStore.EDGE_RIGHT:
                lp.gravity = Gravity.RIGHT | Gravity.CENTER_VERTICAL;
                lp.x = margin;
                lp.y = clamp(Math.round((centerFrac - 0.5f) * screenH), -maxVertShift, maxVertShift);
                break;
            case DeadZoneStore.EDGE_BOTTOM:
            default:
                lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
                lp.x = clamp(Math.round((centerFrac - 0.5f) * screenW), -maxHorizShift, maxHorizShift);
                lp.y = margin;
                break;
        }
        return lp;
    }

    private int getStatusBarHeight() {
        int resId = getResources().getIdentifier("status_bar_height", "dimen", "android");
        return resId > 0 ? getResources().getDimensionPixelSize(resId) : dp(24);
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    private LinearLayout buildNavBar(boolean horizontal) {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(horizontal ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        bar.setGravity(Gravity.CENTER);
        int pad = dp(6);
        bar.setPadding(pad, pad, pad, pad);

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xD91A212B);
        bg.setCornerRadius(dp(24));
        bg.setStroke(dp(maskPinned ? 2 : 1), maskPinned ? 0xFFFF9800 : 0x55FFFFFF);
        bar.setBackground(bg);

        if (collapsed) {
            bar.setAlpha(maskPinned ? 0.85f : 0.58f);
            int cPad = dp(4);
            bar.setPadding(cPad, cPad, cPad, cPad);
            TextView pill = makeIconButton(maskPinned ? "▣" : "⊕", "แตะเพื่อขยายเมนู / กดค้างเพื่อปักหมุดจุดบอด",
                    new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            collapsed = false;
                            rebuildOverlays();
                        }
                    });
            pill.setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View v) {
                    togglePinMask();
                    return true;
                }
            });
            bar.addView(pill);
            return bar;
        }

        bar.setAlpha(1.0f);
        bar.addView(makeIconButton("◀", "ย้อนกลับ", new View.OnClickListener() {
            @Override public void onClick(View v) {
                performGlobalAction(GLOBAL_ACTION_BACK);
                scheduleAutoCollapse();
            }
        }));

        bar.addView(makeIconButton("●", "หน้าหลัก", new View.OnClickListener() {
            @Override public void onClick(View v) {
                performGlobalAction(GLOBAL_ACTION_HOME);
                scheduleAutoCollapse();
            }
        }));

        bar.addView(makeIconButton("■", "แอปล่าสุด", new View.OnClickListener() {
            @Override public void onClick(View v) {
                performGlobalAction(GLOBAL_ACTION_RECENTS);
                scheduleAutoCollapse();
            }
        }));

        bar.addView(makeIconButton("▼", "ดึงแถบแจ้งเตือน", new View.OnClickListener() {
            @Override public void onClick(View v) {
                performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS);
                scheduleAutoCollapse();
            }
        }));

        // 1-Tap Instant Rotate (Long-press returns to 4-Way Auto Sensor)
        TextView btnRotate = makeIconButton("↻", "หมุนจอทันที (กดค้าง=อัตโนมัติ 4 ทิศ)", new View.OnClickListener() {
            @Override public void onClick(View v) { instantRotateOneTap(); }
        });
        btnRotate.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) {
                store.setRotationMode(DeadZoneStore.ROT_FULL_SENSOR);
                Toast.makeText(SafeTouchService.this, "โหมดหมุนจอ: อัตโนมัติ 4 ทิศ", Toast.LENGTH_SHORT).show();
                rebuildOverlays();
                return true;
            }
        });
        bar.addView(btnRotate);

        // Smart Safe-Edge Move (skips any dead edges automatically)
        bar.addView(makeIconButton("⇄", "ย้ายขอบ (ข้ามขอบจุดบอด)", new View.OnClickListener() {
            @Override public void onClick(View v) { cycleSafeEdge(); }
        }));

        // Pin / Unpin Dead-Zone Mask toggle
        TextView btnPin = makeIconButton("▣", "ปักหมุดแสดงกรอบจุดบอดค้างไว้", new View.OnClickListener() {
            @Override public void onClick(View v) { togglePinMask(); }
        });
        if (maskPinned) {
            GradientDrawable pinBg = new GradientDrawable();
            pinBg.setColor(0x99FF9800);
            pinBg.setCornerRadius(dp(18));
            btnPin.setBackground(pinBg);
        }
        bar.addView(btnPin);

        bar.addView(makeIconButton("−", "ย่อแถบ", new View.OnClickListener() {
            @Override public void onClick(View v) {
                collapsed = true;
                rebuildOverlays();
            }
        }));

        return bar;
    }

    private TextView makeIconButton(String symbol, String desc, View.OnClickListener listener) {
        TextView tv = new TextView(this);
        tv.setText(symbol);
        tv.setContentDescription(desc);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f);
        tv.setGravity(Gravity.CENTER);
        int sz = dp(42);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(sz, sz);
        int m = dp(3);
        lp.setMargins(m, m, m, m);
        tv.setLayoutParams(lp);

        GradientDrawable btnBg = new GradientDrawable();
        btnBg.setColor(0x28FFFFFF);
        btnBg.setCornerRadius(dp(18));
        tv.setBackground(btnBg);
        tv.setOnClickListener(listener);
        return tv;
    }

    private void togglePinMask() {
        maskPinned = !maskPinned;
        String msg = maskPinned
                ? "ปักหมุดแสดงกรอบจุดบอดค้างไว้ (กดค้าง ▣ เพื่อปลด)"
                : "ปลดปักหมุดกรอบจุดบอด (กลับสู่โหมดไม่รบกวน)";
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
        rebuildOverlays();
    }

    /**
     * Checks the ACTUAL current screen orientation and rotates immediately on the VERY FIRST TAP:
     * Landscape 0° -> Reverse Landscape 180° -> Portrait 90° -> Landscape 0°.
     */
    private void instantRotateOneTap() {
        int curRot = wm.getDefaultDisplay().getRotation();
        int nextMode;
        String label;
        if (curRot == Surface.ROTATION_0) {
            nextMode = DeadZoneStore.ROT_REVERSE_LANDSCAPE;
            label = "หมุนจอ: แนวนอนกลับหัว 180°";
        } else if (curRot == Surface.ROTATION_180) {
            nextMode = DeadZoneStore.ROT_PORTRAIT;
            label = "หมุนจอ: แนวตั้ง";
        } else {
            nextMode = DeadZoneStore.ROT_LANDSCAPE;
            label = "หมุนจอ: แนวนอนปกติ 0°";
        }
        store.setRotationMode(nextMode);
        // Force re-apply helper even if saved mode happened to equal nextMode
        appliedRotationMode = -999;
        Toast.makeText(this, label, Toast.LENGTH_SHORT).show();
        rebuildOverlays();
    }

    private void cycleSafeEdge() {
        Display display = wm.getDefaultDisplay();
        int rot = display.getRotation();
        Point size = new Point();
        display.getSize(size);

        int nextEdge = store.nextSafeEdge(currentActiveEdge, rot, size.x, size.y);
        store.setEdgeOverride(nextEdge);
        int skipped = store.countUnsafeEdges(rot);

        String edgeName = (nextEdge == DeadZoneStore.EDGE_AUTO)
                ? "อัตโนมัติ"
                : new DeadZoneStore.EdgePlacement(nextEdge, true, 0, 1, 1, false).getEdgeLabelThai();
        String msg = "ย้ายแถบไป: " + edgeName + (skipped > 0 ? " (ข้ามขอบที่มีจุดบอดแล้ว)" : "");
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
        rebuildOverlays();
    }

    private void applyRotationHelper() {
        if (!canDrawOverlay()) {
            removeRotationHelper();
            return;
        }
        int mode = store.getRotationMode();
        if (mode == appliedRotationMode) {
            return;
        }
        removeRotationHelper();
        appliedRotationMode = mode;
        if (mode == DeadZoneStore.ROT_SYSTEM) return;

        int orientation;
        switch (mode) {
            case DeadZoneStore.ROT_FULL_SENSOR:
                orientation = ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR;
                break;
            case DeadZoneStore.ROT_REVERSE_LANDSCAPE:
                orientation = ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE;
                break;
            case DeadZoneStore.ROT_PORTRAIT:
                orientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT;
                break;
            case DeadZoneStore.ROT_LANDSCAPE:
                orientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE;
                break;
            default:
                return;
        }

        // Use 1x1 px TYPE_PHONE / TYPE_APPLICATION_OVERLAY so WindowManager always obeys orientation after reboot
        rotationHelperView = new View(this);
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                1, 1,
                getInteractiveOverlayType(),
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        lp.screenOrientation = orientation;
        try {
            wm.addView(rotationHelperView, lp);
        } catch (Exception ignored) {
            rotationHelperView = null;
            appliedRotationMode = -999;
        }
    }

    private void removeOverlays() {
        if (maskView != null) {
            try { wm.removeView(maskView); } catch (Exception ignored) {}
            maskView = null;
        }
        if (navBarView != null) {
            try { wm.removeView(navBarView); } catch (Exception ignored) {}
            navBarView = null;
        }
    }

    private void removeRotationHelper() {
        appliedRotationMode = -999;
        if (rotationHelperView != null) {
            try { wm.removeView(rotationHelperView); } catch (Exception ignored) {}
            rotationHelperView = null;
        }
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    /**
     * Draws translucent dark blocks (~36% opacity) with bright dashed orange border over mapped dead zones
     * so letters on keyboards and videos stay legible while dead zones are unmistakable.
     */
    private static final class DeadZoneMaskView extends View {
        private final boolean[][] deadGrid;
        private final int rotation;
        private final Paint fillPaint = new Paint();
        private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();

        DeadZoneMaskView(Context ctx, boolean[][] deadGrid, int rotation, int alpha) {
            super(ctx);
            this.deadGrid = deadGrid;
            this.rotation = rotation;
            fillPaint.setColor(Color.argb(alpha, 0, 0, 0));
            borderPaint.setColor(0xBBFF7043);
            borderPaint.setStyle(Paint.Style.STROKE);
            borderPaint.setStrokeWidth(2.5f);
            borderPaint.setPathEffect(new DashPathEffect(new float[]{10f, 8f}, 0f));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            for (int r = 0; r < DeadZoneStore.GRID_ROWS; r++) {
                for (int c = 0; c < DeadZoneStore.GRID_COLS; c++) {
                    if (!deadGrid[r][c]) continue;
                    float nx0 = (float) c / DeadZoneStore.GRID_COLS;
                    float ny0 = (float) r / DeadZoneStore.GRID_ROWS;
                    float nx1 = (float) (c + 1) / DeadZoneStore.GRID_COLS;
                    float ny1 = (float) (r + 1) / DeadZoneStore.GRID_ROWS;

                    float[] p0 = DeadZoneStore.naturalToScreen(nx0, ny0, rotation);
                    float[] p1 = DeadZoneStore.naturalToScreen(nx1, ny1, rotation);

                    rect.set(
                            Math.min(p0[0], p1[0]) * w,
                            Math.min(p0[1], p1[1]) * h,
                            Math.max(p0[0], p1[0]) * w,
                            Math.max(p0[1], p1[1]) * h
                    );
                    canvas.drawRect(rect, fillPaint);
                    canvas.drawRect(rect, borderPaint);
                }
            }
        }
    }
}
