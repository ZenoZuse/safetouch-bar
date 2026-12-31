package org.safetouch.bar;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Fullscreen interactive dead-zone scanner (v0.3):
 * - Automatically hides the control bar the instant a finger drags on the screen (so you can
 *   paint 100% of every cell and NEVER hit Reset/Cancel by accident).
 * - Shows a confirmation dialog before Reset.
 * - Also supports Volume Up = Save directly from hardware keys.
 */
public class ScannerActivity extends Activity {

    private DeadZoneStore store;
    private final boolean[][] touchedNatural = new boolean[DeadZoneStore.GRID_ROWS][DeadZoneStore.GRID_COLS];
    private ScannerCanvasView canvasView;
    private TextView hudText;
    private LinearLayout controlBar;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable showBarRunnable = new Runnable() {
        @Override
        public void run() {
            if (controlBar != null) {
                controlBar.setVisibility(View.VISIBLE);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new DeadZoneStore(this);

        // Temporarily pause overlay while scanning so touches reach every pixel cleanly
        sendBroadcast(new Intent(SafeTouchService.ACTION_PAUSE_OVERLAY).setPackage(getPackageName()));

        getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN
                | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        enableImmersiveMode();

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF12151A);

        canvasView = new ScannerCanvasView(this);
        root.addView(canvasView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        // Non-touchable HUD badge at top-center (never intercepts touches)
        hudText = new TextView(this);
        hudText.setTextColor(0xEEFFFFFF);
        hudText.setTextSize(14f);
        hudText.setPadding(24, 10, 24, 10);
        GradientDrawable hudBg = new GradientDrawable();
        hudBg.setColor(0x9910151C);
        hudBg.setCornerRadius(20f);
        hudText.setBackground(hudBg);
        hudText.setClickable(false);
        hudText.setFocusable(false);
        FrameLayout.LayoutParams hudLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        hudLp.topMargin = 18;
        root.addView(hudText, hudLp);

        // Floating control bar — auto-hides whenever user drags across screen!
        controlBar = new LinearLayout(this);
        controlBar.setOrientation(LinearLayout.HORIZONTAL);
        GradientDrawable barBg = new GradientDrawable();
        barBg.setColor(0xE61E242B);
        barBg.setCornerRadius(24f);
        barBg.setStroke(2, 0x44FFFFFF);
        controlBar.setBackground(barBg);
        controlBar.setPadding(18, 12, 18, 12);
        controlBar.setGravity(Gravity.CENTER_VERTICAL);

        Button btnSave = makeBarButton("บันทึก (Vol+)", 0xFF2E7D32);
        btnSave.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { saveAndExit(); }
        });
        controlBar.addView(btnSave);

        Button btnReset = makeBarButton("ล้างใหม่", 0xFFC62828);
        btnReset.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { confirmReset(); }
        });
        controlBar.addView(btnReset);

        Button btnCancel = makeBarButton("ออก", 0xFF546E7A);
        btnCancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        controlBar.addView(btnCancel);

        FrameLayout.LayoutParams barLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        barLp.bottomMargin = 26;
        root.addView(controlBar, barLp);

        setContentView(root);
        updateHud();
    }

    private Button makeBarButton(String label, int color) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(14f);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(14f);
        b.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = 8;
        lp.rightMargin = 8;
        b.setPadding(24, 12, 24, 12);
        b.setLayoutParams(lp);
        return b;
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            enableImmersiveMode();
        }
    }

    private void enableImmersiveMode() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_FULLSCREEN);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        handler.removeCallbacks(showBarRunnable);
        sendBroadcast(new Intent(SafeTouchService.ACTION_REFRESH).setPackage(getPackageName()));
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) {
            saveAndExit();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    private void confirmReset() {
        new AlertDialog.Builder(this)
                .setTitle("ล้างผลการสแกน?")
                .setMessage("ต้องการเริ่มลากนิ้วสแกนใหม่ตั้งแต่ต้นใช่ไหมครับ?")
                .setNegativeButton("ยกเลิก", null)
                .setPositiveButton("ล้างใหม่", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { resetScan(); }
                })
                .show();
    }

    private void resetScan() {
        for (int r = 0; r < DeadZoneStore.GRID_ROWS; r++) {
            for (int c = 0; c < DeadZoneStore.GRID_COLS; c++) {
                touchedNatural[r][c] = false;
            }
        }
        canvasView.invalidate();
        updateHud();
    }

    private void saveAndExit() {
        int touchedCount = countTouched();
        if (touchedCount == 0) {
            Toast.makeText(this, "กรุณาลากนิ้วระบายบนหน้าจอก่อนบันทึก", Toast.LENGTH_SHORT).show();
            return;
        }
        boolean[][] deadGrid = new boolean[DeadZoneStore.GRID_ROWS][DeadZoneStore.GRID_COLS];
        int deadCount = 0;
        for (int r = 0; r < DeadZoneStore.GRID_ROWS; r++) {
            for (int c = 0; c < DeadZoneStore.GRID_COLS; c++) {
                deadGrid[r][c] = !touchedNatural[r][c];
                if (deadGrid[r][c]) deadCount++;
            }
        }
        store.saveDeadGrid(deadGrid);
        sendBroadcast(new Intent(SafeTouchService.ACTION_REFRESH).setPackage(getPackageName()));
        Toast.makeText(this, "บันทึกจุดบอดแล้ว: " + deadCount + " / 160 ช่อง", Toast.LENGTH_LONG).show();
        finish();
    }

    private int countTouched() {
        int n = 0;
        for (int r = 0; r < DeadZoneStore.GRID_ROWS; r++) {
            for (int c = 0; c < DeadZoneStore.GRID_COLS; c++) {
                if (touchedNatural[r][c]) n++;
            }
        }
        return n;
    }

    private void updateHud() {
        int t = countTouched();
        int total = DeadZoneStore.GRID_ROWS * DeadZoneStore.GRID_COLS;
        hudText.setText("ลากนิ้วระบายให้ทั่วจอ (ปุ่มจะซ่อนตอนลาก) • ทัชติด " + t + "/" + total + " ช่อง");
    }

    private final class ScannerCanvasView extends View {
        private final Paint goodPaint = new Paint();
        private final Paint deadPaint = new Paint();
        private final Paint gridPaint = new Paint();
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();

        ScannerCanvasView(Context ctx) {
            super(ctx);
            goodPaint.setColor(0x8800C853);
            deadPaint.setColor(0x44FF5252);
            gridPaint.setColor(0x33FFFFFF);
            gridPaint.setStyle(Paint.Style.STROKE);
            gridPaint.setStrokeWidth(1f);
            textPaint.setColor(0xCCFFFFFF);
            textPaint.setTextSize(30f);
            textPaint.setTextAlign(Paint.Align.CENTER);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE
                    || action == MotionEvent.ACTION_POINTER_DOWN) {
                // Hide control bar immediately while drawing so finger can paint under it safely
                handler.removeCallbacks(showBarRunnable);
                if (controlBar.getVisibility() == View.VISIBLE) {
                    controlBar.setVisibility(View.GONE);
                }

                int w = getWidth();
                int h = getHeight();
                if (w > 0 && h > 0) {
                    int rot = getWindowManager().getDefaultDisplay().getRotation();
                    int hist = event.getHistorySize();
                    int ptrs = event.getPointerCount();
                    for (int hIdx = 0; hIdx < hist; hIdx++) {
                        for (int p = 0; p < ptrs; p++) {
                            markTouch(event.getHistoricalX(p, hIdx) / w, event.getHistoricalY(p, hIdx) / h, rot);
                        }
                    }
                    for (int p = 0; p < ptrs; p++) {
                        markTouch(event.getX(p) / w, event.getY(p) / h, rot);
                    }
                    invalidate();
                    updateHud();
                }
                return true;
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                // Show control bar back after brief delay once finger lifts
                handler.removeCallbacks(showBarRunnable);
                handler.postDelayed(showBarRunnable, 450);
                return true;
            }
            return super.onTouchEvent(event);
        }

        private void markTouch(float sx, float sy, int rot) {
            if (sx < 0f || sx >= 1f || sy < 0f || sy >= 1f) return;
            float[] n = DeadZoneStore.screenToNatural(sx, sy, rot);
            int col = Math.max(0, Math.min(DeadZoneStore.GRID_COLS - 1, (int) (n[0] * DeadZoneStore.GRID_COLS)));
            int row = Math.max(0, Math.min(DeadZoneStore.GRID_ROWS - 1, (int) (n[1] * DeadZoneStore.GRID_ROWS)));
            touchedNatural[row][col] = true;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            int rot = getWindowManager().getDefaultDisplay().getRotation();
            for (int r = 0; r < DeadZoneStore.GRID_ROWS; r++) {
                for (int c = 0; c < DeadZoneStore.GRID_COLS; c++) {
                    float nx0 = (float) c / DeadZoneStore.GRID_COLS;
                    float ny0 = (float) r / DeadZoneStore.GRID_ROWS;
                    float nx1 = (float) (c + 1) / DeadZoneStore.GRID_COLS;
                    float ny1 = (float) (r + 1) / DeadZoneStore.GRID_ROWS;

                    float[] p0 = DeadZoneStore.naturalToScreen(nx0, ny0, rot);
                    float[] p1 = DeadZoneStore.naturalToScreen(nx1, ny1, rot);

                    rect.set(
                            Math.min(p0[0], p1[0]) * w,
                            Math.min(p0[1], p1[1]) * h,
                            Math.max(p0[0], p1[0]) * w,
                            Math.max(p0[1], p1[1]) * h
                    );
                    canvas.drawRect(rect, touchedNatural[r][c] ? goodPaint : deadPaint);
                    canvas.drawRect(rect, gridPaint);
                }
            }

            if (countTouched() == 0) {
                canvas.drawText("ใช้นิ้วลากระบายให้ทั่วจอ (ปุ่มด้านล่างจะซ่อนอัตโนมัติขณะลาก)", w / 2f, h / 2f, textPaint);
            }
        }
    }
}
