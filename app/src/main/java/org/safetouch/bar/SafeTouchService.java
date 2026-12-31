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
import android.hardware.SensorManager;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Display;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.OrientationEventListener;
import android.view.Surface;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Core SafeTouch Bar AccessibilityService (v0.7):
 * 1. Smart Auto-Relocating Navigation Bar with anti-trap dead-zone avoidance.
 * 2. Smart Auto-Rotate + 1-Second Hold Rotation Lock:
 *    - Short tap ↻ rotates immediately WITHOUT permanently locking: physically turning/tilting the
 *      device automatically returns to 4-way full-sensor auto-rotate.
 *    - Hold ↻ for 1 second toggles hard Orientation Lock on the current screen angle, turning
 *      the ↻ button vibrant sky-blue (with glowing amber charging feedback while holding).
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
    private WindowManager.LayoutParams rotationHelperLp;

    private boolean pausedForScan = false;
    private boolean collapsed = true;
    private boolean maskPinned = false;
    private boolean keyboardMaskActive = false;
    private int lastRotation = -1;
    private int appliedOrientation = Integer.MIN_VALUE;
    private int currentActiveEdge = DeadZoneStore.EDGE_BOTTOM;

    // Temporary unlocked rotation state: auto-releases back to FULL_SENSOR when device is physically tilted
    private int tempOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
    private boolean liveLockedActive = false;
    private OrientationEventListener orientationListener;
    private boolean tapQuadrantInitialized = false;
    private int tapPhysicalQuadrant = -1;
    private long tapTimestampMs = 0L;
    private int candidateQuadrant = -1;
    private long candidateSinceMs = 0L;

    // 1-second hold tracking for the Rotate button
    private TextView activeRotateBtn = null;
    private boolean rotateHoldTriggered = false;
    private boolean rotateTouchCancelled = false;

    private static final long AUTO_COLLAPSE_DELAY_MS = 4000L;
    private static final long KEYBOARD_MASK_TIMEOUT_MS = 5500L;
    private static final long ROTATE_HOLD_FEEDBACK_MS = 220L;
    private static final long ROTATE_HOLD_LOCK_MS = 1000L;
    private static final long SENSOR_INIT_GRACE_MS = 400L;
    private static final long SENSOR_STABLE_RELEASE_MS = 450L;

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

    private final Runnable rotateHoldFeedbackRunnable = new Runnable() {
        @Override
        public void run() {
            if (!rotateTouchCancelled && !rotateHoldTriggered && activeRotateBtn != null) {
                styleRotateButton(activeRotateBtn, true, store != null && store.isRotationLocked());
                activeRotateBtn.setScaleX(1.12f);
                activeRotateBtn.setScaleY(1.12f);
            }
        }
    };

    private final Runnable rotateHoldCompleteRunnable = new Runnable() {
        @Override
        public void run() {
            if (rotateTouchCancelled || store == null) return;
            rotateHoldTriggered = true;
            if (activeRotateBtn != null) {
                activeRotateBtn.setScaleX(1.0f);
                activeRotateBtn.setScaleY(1.0f);
                activeRotateBtn.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            }
            toggleRotationLock();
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
                if (store != null && !store.isRotationLocked()) {
                    liveLockedActive = false;
                }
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
        liveLockedActive = false;

        initOrientationListener();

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

    private void initOrientationListener() {
        orientationListener = new OrientationEventListener(this, SensorManager.SENSOR_DELAY_NORMAL) {
            @Override
            public void onOrientationChanged(int orientation) {
                if (tempOrientation == ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                        || store == null || store.isRotationLocked()) {
                    disableOrientationWatcher();
                    return;
                }
                long now = SystemClock.uptimeMillis();
                int q = toPhysicalQuadrant(orientation);

                // Record baseline physical orientation right after the user taps Rotate
                if (!tapQuadrantInitialized) {
                    if (q != -1) {
                        tapPhysicalQuadrant = q;
                        tapQuadrantInitialized = true;
                    } else if (now - tapTimestampMs >= SENSOR_INIT_GRACE_MS) {
                        // Device was lying flat on a table when tapped
                        tapPhysicalQuadrant = -1;
                        tapQuadrantInitialized = true;
                    }
                    return;
                }

                // Ignore flat/hysteresis zone while waiting for a real physical tilt
                if (q == -1 || q == tapPhysicalQuadrant) {
                    candidateQuadrant = -1;
                    candidateSinceMs = 0L;
                    return;
                }

                // Device tilted into a different physical quadrant: confirm steady for 450ms then release!
                if (q != candidateQuadrant) {
                    candidateQuadrant = q;
                    candidateSinceMs = now;
                } else if (now - candidateSinceMs >= SENSOR_STABLE_RELEASE_MS) {
                    releaseTemporaryRotationToAuto();
                }
            }
        };
    }

    private static int toPhysicalQuadrant(int deg) {
        if (deg == OrientationEventListener.ORIENTATION_UNKNOWN || deg < 0) return -1;
        if (deg >= 330 || deg <= 30) return 0;
        if (deg >= 60 && deg <= 120) return 1;
        if (deg >= 150 && deg <= 210) return 2;
        if (deg >= 240 && deg <= 300) return 3;
        return -1; // hysteresis dead-band between quadrants
    }

    private void armOrientationWatcher() {
        tapQuadrantInitialized = false;
        tapPhysicalQuadrant = -1;
        candidateQuadrant = -1;
        candidateSinceMs = 0L;
        tapTimestampMs = SystemClock.uptimeMillis();
        if (orientationListener != null && orientationListener.canDetectOrientation()) {
            orientationListener.enable();
        }
    }

    private void disableOrientationWatcher() {
        candidateQuadrant = -1;
        candidateSinceMs = 0L;
        if (orientationListener != null) {
            try { orientationListener.disable(); } catch (Exception ignored) {}
        }
    }

    private void releaseTemporaryRotationToAuto() {
        tempOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
        disableOrientationWatcher();
        handler.post(new Runnable() {
            @Override
            public void run() {
                applyRotationHelper();
                sendBroadcast(new Intent(ACTION_STATUS_CHANGED).setPackage(getPackageName()));
            }
        });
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
        cancelRotateHoldRunnables();
        handler.removeCallbacks(autoCollapseRunnable);
        handler.removeCallbacks(hideKeyboardMaskRunnable);
        disableOrientationWatcher();
        try { unregisterReceiver(controlReceiver); } catch (Exception ignored) {}
        try {
            if (displayManager != null) displayManager.unregisterDisplayListener(displayListener);
        } catch (Exception ignored) {}
        removeOverlays();
        removeRotationHelper();
    }

    private void cancelRotateHoldRunnables() {
        handler.removeCallbacks(rotateHoldFeedbackRunnable);
        handler.removeCallbacks(rotateHoldCompleteRunnable);
        activeRotateBtn = null;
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
            StringBuilder extra = new StringBuilder();
            extra.append(store.isRotationLocked() ? ", ล็อกหมุนจอ" : ", หมุนอัตโนมัติ");
            if (maskPinned) extra.append(", ปักหมุดจุดบอด");
            else if (keyboardMaskActive) extra.append(", โหมดคีย์บอร์ด");
            else extra.append(collapsed ? ", หดเก็บ" : ", ขยายอยู่");
            if (placement.autoFallback) extra.append(", หนีจุดบอดอัตโนมัติ");

            sLastPlacementSummary = placement.getEdgeLabelThai()
                    + " (ทัชติด " + safePct + "%, จอ " + (rotation * 90) + "°" + extra + ")";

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
        boolean rotLocked = store != null && store.isRotationLocked();

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(horizontal ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        bar.setGravity(Gravity.CENTER);
        int pad = dp(6);
        bar.setPadding(pad, pad, pad, pad);

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xD91A212B);
        bg.setCornerRadius(dp(24));
        if (maskPinned) {
            bg.setStroke(dp(2), 0xFFFF9800);
        } else if (rotLocked) {
            bg.setStroke(dp(2), 0xFF29B6F6);
        } else {
            bg.setStroke(dp(1), 0x55FFFFFF);
        }
        bar.setBackground(bg);

        if (collapsed) {
            bar.setAlpha((maskPinned || rotLocked) ? 0.85f : 0.58f);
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

        // Smart Rotate button:
        // - Short tap (< 1s): rotate immediately without locking (auto-releases back to auto-rotate on tilt)
        // - Hold 1 second: lock/unlock current screen orientation (distinct Sky-Blue highlight while locked)
        final TextView btnRotate = makeIconButton("↻", "แตะ=หมุนจอ (หมุนอัตโนมัติต่อได้) / กดค้าง 1 วิ=ล็อก-ปลดล็อกหน้าจอ", null);
        styleRotateButton(btnRotate, false, rotLocked);
        final int slopPx = dp(32);
        btnRotate.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    // Pause 4s auto-collapse while user is holding the button for 3 seconds!
                    handler.removeCallbacks(autoCollapseRunnable);
                    cancelRotateHoldRunnables();
                    activeRotateBtn = btnRotate;
                    rotateHoldTriggered = false;
                    rotateTouchCancelled = false;
                    handler.postDelayed(rotateHoldFeedbackRunnable, ROTATE_HOLD_FEEDBACK_MS);
                    handler.postDelayed(rotateHoldCompleteRunnable, ROTATE_HOLD_LOCK_MS);
                    return true;
                } else if (action == MotionEvent.ACTION_MOVE) {
                    if (!rotateTouchCancelled && !rotateHoldTriggered) {
                        float x = event.getX();
                        float y = event.getY();
                        if (x < -slopPx || x > v.getWidth() + slopPx
                                || y < -slopPx || y > v.getHeight() + slopPx) {
                            rotateTouchCancelled = true;
                            cancelRotateHoldRunnables();
                            btnRotate.setScaleX(1.0f);
                            btnRotate.setScaleY(1.0f);
                            styleRotateButton(btnRotate, false, store != null && store.isRotationLocked());
                            scheduleAutoCollapse();
                        }
                    }
                    return true;
                } else if (action == MotionEvent.ACTION_UP) {
                    boolean wasTriggered = rotateHoldTriggered;
                    boolean wasCancelled = rotateTouchCancelled;
                    cancelRotateHoldRunnables();
                    btnRotate.setScaleX(1.0f);
                    btnRotate.setScaleY(1.0f);
                    styleRotateButton(btnRotate, false, store != null && store.isRotationLocked());
                    if (!wasTriggered && !wasCancelled) {
                        handleRotateShortTap();
                    } else {
                        scheduleAutoCollapse();
                    }
                    return true;
                } else if (action == MotionEvent.ACTION_CANCEL) {
                    rotateTouchCancelled = true;
                    cancelRotateHoldRunnables();
                    btnRotate.setScaleX(1.0f);
                    btnRotate.setScaleY(1.0f);
                    styleRotateButton(btnRotate, false, store != null && store.isRotationLocked());
                    scheduleAutoCollapse();
                    return true;
                }
                return false;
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

    private void styleRotateButton(TextView tv, boolean holdingCharging, boolean locked) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(18));
        if (holdingCharging) {
            // Warm amber charging glow while holding 0.4s..3.0s
            bg.setColor(0xCCFFB300);
            bg.setStroke(dp(2), 0xFFFFFFFF);
            tv.setTextColor(0xFF1A212B);
        } else if (locked) {
            // Distinct vibrant Sky-Blue color clearly showing orientation is locked on this angle
            bg.setColor(0xE60288D1);
            bg.setStroke(dp(2), 0xFF81D4FA);
            tv.setTextColor(Color.WHITE);
        } else {
            bg.setColor(0x28FFFFFF);
            tv.setTextColor(Color.WHITE);
        }
        tv.setBackground(bg);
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
        if (listener != null) {
            tv.setOnClickListener(listener);
        }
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
     * Short tap on ↻:
     * - If locked: keep locked and remind user to hold 3 seconds to unlock.
     * - If unlocked: immediately rotate to the next orientation temporarily, and arm the sensor
     *   listener so physically tilting the device automatically restores 4-way auto-rotate.
     */
    private void handleRotateShortTap() {
        if (store.isRotationLocked()) {
            Toast.makeText(this, "ล็อกหน้าจอค้างไว้อยู่ (กดค้าง ↻ 1 วิ เพื่อปลดล็อก)", Toast.LENGTH_SHORT).show();
            scheduleAutoCollapse();
            return;
        }

        Display display = wm.getDefaultDisplay();
        int curRot = display.getRotation();
        Point size = new Point();
        display.getSize(size);
        boolean isLandscape = size.x >= size.y;

        int nextOrientation;
        String label;
        if (isLandscape) {
            if (curRot == Surface.ROTATION_0 || curRot == Surface.ROTATION_90) {
                nextOrientation = ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE;
                label = "แนวนอนกลับหัว 180°";
            } else {
                nextOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT;
                label = "แนวตั้ง";
            }
        } else {
            nextOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE;
            label = "แนวนอนปกติ";
        }

        tempOrientation = nextOrientation;
        armOrientationWatcher();
        Toast.makeText(this, "หมุนจอ: " + label + " (หมุนเครื่องอัตโนมัติต่อได้ / กดค้าง 1 วิ เพื่อล็อก)", Toast.LENGTH_SHORT).show();
        rebuildOverlays();
    }

    /**
     * Called after holding ↻ continuously for 1 second:
     * Locks the exact current screen orientation (turning ↻ vibrant sky-blue) or unlocks back to auto-rotate.
     */
    private void toggleRotationLock() {
        boolean nowLocked = !store.isRotationLocked();
        if (nowLocked) {
            int savedFallback = (tempOrientation != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED)
                    ? tempOrientation
                    : computeExplicitCurrentOrientation();
            store.setLockedOrientation(savedFallback);
            store.setRotationLocked(true);
            tempOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
            liveLockedActive = true;
            disableOrientationWatcher();
            Toast.makeText(this, "ล็อกหน้าจอค้างไว้ทิศนี้แล้ว (กดค้าง ↻ 1 วิ เพื่อปลดล็อก)", Toast.LENGTH_SHORT).show();
        } else {
            store.setRotationLocked(false);
            tempOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
            liveLockedActive = false;
            disableOrientationWatcher();
            Toast.makeText(this, "ปลดล็อกแล้ว: หมุนจออัตโนมัติ", Toast.LENGTH_SHORT).show();
        }
        rebuildOverlays();
    }

    private int computeExplicitCurrentOrientation() {
        Display display = wm.getDefaultDisplay();
        int rot = display.getRotation();
        Point size = new Point();
        display.getSize(size);
        boolean isLandscape = size.x >= size.y;
        if (isLandscape) {
            return (rot == Surface.ROTATION_0 || rot == Surface.ROTATION_90)
                    ? ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                    : ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE;
        } else {
            return (rot == Surface.ROTATION_0 || rot == Surface.ROTATION_270)
                    ? ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    : ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT;
        }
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

    private int resolveTargetOrientation() {
        if (store.isRotationLocked()) {
            // While locking live in-session, SCREEN_ORIENTATION_LOCKED holds the EXACT current rotation on any phone/tablet
            return liveLockedActive
                    ? ActivityInfo.SCREEN_ORIENTATION_LOCKED
                    : store.getLockedOrientation();
        }
        if (tempOrientation != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) {
            return tempOrientation;
        }
        if (store.getRotationMode() == DeadZoneStore.ROT_FULL_SENSOR) {
            return ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR;
        }
        return ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
    }

    private void applyRotationHelper() {
        if (!canDrawOverlay()) {
            removeRotationHelper();
            return;
        }
        int target = resolveTargetOrientation();
        if (target == ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) {
            removeRotationHelper();
            return;
        }
        if (rotationHelperView != null && target == appliedOrientation) {
            return;
        }

        // Update existing 1x1 overlay in-place (zero gap/flicker when locking or releasing to FULL_SENSOR)
        if (rotationHelperView != null && rotationHelperLp != null) {
            rotationHelperLp.screenOrientation = target;
            try {
                wm.updateViewLayout(rotationHelperView, rotationHelperLp);
                appliedOrientation = target;
                return;
            } catch (Exception ignored) {
                removeRotationHelper();
            }
        }

        rotationHelperView = new View(this);
        rotationHelperLp = new WindowManager.LayoutParams(
                1, 1,
                getInteractiveOverlayType(),
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        rotationHelperLp.gravity = Gravity.TOP | Gravity.LEFT;
        rotationHelperLp.screenOrientation = target;
        try {
            wm.addView(rotationHelperView, rotationHelperLp);
            appliedOrientation = target;
        } catch (Exception ignored) {
            rotationHelperView = null;
            rotationHelperLp = null;
            appliedOrientation = Integer.MIN_VALUE;
        }
    }

    private void removeOverlays() {
        cancelRotateHoldRunnables();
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
        appliedOrientation = Integer.MIN_VALUE;
        rotationHelperLp = null;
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
