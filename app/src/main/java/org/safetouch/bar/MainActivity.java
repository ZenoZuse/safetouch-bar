package org.safetouch.bar;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Clean offline control screen for SafeTouch Bar.
 */
public class MainActivity extends Activity {

    private DeadZoneStore store;
    private TextView statusText;
    private MiniMapView miniMapView;
    private CheckBox cbBar;
    private CheckBox cbMask;
    private CheckBox cbAutoHide;
    private CheckBox cbKeyboardMask;
    private Button btnRotation;
    private Button btnEdge;

    private final BroadcastReceiver statusReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            refreshUi();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new DeadZoneStore(this);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(0xFFF3F5F8);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int p = dp(18);
        root.setPadding(p, p, p, p);

        TextView title = new TextView(this);
        title.setText("SafeTouch Bar (v0.7)");
        title.setTextSize(22f);
        title.setTextColor(0xFF1A212B);
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("แถบปุ่มนำทางหลบจุดบอดอัตโนมัติ + กรอบโปร่งใสบอกจุดบอด (ออฟไลน์ 100% ไม่มีโฆษณา)");
        subtitle.setTextSize(13f);
        subtitle.setTextColor(0xFF556070);
        subtitle.setPadding(0, dp(4), 0, dp(14));
        root.addView(subtitle);

        // Status Card
        LinearLayout statusCard = makeCard();
        statusText = new TextView(this);
        statusText.setTextSize(14f);
        statusText.setTextColor(0xFF1E293B);
        statusCard.addView(statusText);

        miniMapView = new MiniMapView(this);
        LinearLayout.LayoutParams mapLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(130));
        mapLp.topMargin = dp(10);
        statusCard.addView(miniMapView, mapLp);
        root.addView(statusCard);

        // Step 1: Accessibility Permission
        Button btnAccess = makeActionButton("1. เปิดสิทธิ์ Accessibility Service (สำหรับปุ่ม Back/Home/Recents)", 0xFF1565C0);
        btnAccess.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(MainActivity.this)) {
                    Intent oi = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:" + getPackageName()));
                    startActivity(oi);
                    return;
                }
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            }
        });
        root.addView(btnAccess);

        // Step 2: Scan Dead Zones
        Button btnScan = makeActionButton("2. สแกนหาจุดบอดบนหน้าจอ (ลากนิ้วระบาย)", 0xFF2E7D32);
        btnScan.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, ScannerActivity.class));
            }
        });
        root.addView(btnScan);

        // Toggles Card
        LinearLayout toggleCard = makeCard();
        cbBar = new CheckBox(this);
        cbBar.setText("แสดงแถบปุ่มเมนูหลบจุดบอด (Smart Nav Bar)");
        cbBar.setTextSize(15f);
        cbBar.setChecked(store.isBarEnabled());
        cbBar.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean checked) {
                store.setBarEnabled(checked);
                notifyService();
                refreshUi();
            }
        });
        toggleCard.addView(cbBar);

        cbMask = new CheckBox(this);
        cbMask.setText("แสดงกรอบสีดำโปร่งใสครอบจุดบอด (Dead-Zone Mask)");
        cbMask.setTextSize(15f);
        cbMask.setChecked(store.isMaskEnabled());
        cbMask.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean checked) {
                store.setMaskEnabled(checked);
                notifyService();
                refreshUi();
            }
        });
        toggleCard.addView(cbMask);

        cbAutoHide = new CheckBox(this);
        cbAutoHide.setText("โหมดดูหนัง/ไม่รบกวน: หดเหลือปุ่มเดียว + ซ่อนกรอบจุดบอดอัตโนมัติ (แตะ ⊕ เพื่อขยาย / กดค้าง ⊕ เพื่อปักหมุดจุดบอด)");
        cbAutoHide.setTextSize(14f);
        cbAutoHide.setChecked(store.isAutoHideMode());
        cbAutoHide.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean checked) {
                store.setAutoHideMode(checked);
                notifyService();
                refreshUi();
            }
        });
        toggleCard.addView(cbAutoHide);

        cbKeyboardMask = new CheckBox(this);
        cbKeyboardMask.setText("แสดงกรอบจุดบอดอัตโนมัติขณะพิมพ์คีย์บอร์ด (Smart Keyboard Mask — ไม่อ่านข้อความ/รหัสผ่าน)");
        cbKeyboardMask.setTextSize(14f);
        cbKeyboardMask.setChecked(store.isKeyboardMaskEnabled());
        cbKeyboardMask.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean checked) {
                store.setKeyboardMaskEnabled(checked);
                notifyService();
                refreshUi();
            }
        });
        toggleCard.addView(cbKeyboardMask);
        root.addView(toggleCard);

        // Rotation & Edge controls
        btnRotation = makeActionButton("", 0xFF455A64);
        btnRotation.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (store.isRotationLocked()) {
                    store.setRotationLocked(false);
                    Toast.makeText(MainActivity.this, "ปลดล็อกแล้ว: กลับสู่โหมดหมุนจออัตโนมัติ", Toast.LENGTH_SHORT).show();
                } else {
                    int next = (store.getRotationMode() == DeadZoneStore.ROT_FULL_SENSOR)
                            ? DeadZoneStore.ROT_SYSTEM
                            : DeadZoneStore.ROT_FULL_SENSOR;
                    store.setRotationMode(next);
                }
                notifyService();
                refreshUi();
            }
        });
        root.addView(btnRotation);

        btnEdge = makeActionButton("", 0xFF546E7A);
        btnEdge.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                // Cycle only safe edges (or return to Smart Auto)
                int cur = store.getEdgeOverride();
                int rot = getWindowManager().getDefaultDisplay().getRotation();
                android.graphics.Point sz = new android.graphics.Point();
                getWindowManager().getDefaultDisplay().getSize(sz);
                int next = (cur == DeadZoneStore.EDGE_AUTO)
                        ? store.nextSafeEdge(DeadZoneStore.EDGE_AUTO, rot, sz.x, sz.y)
                        : store.nextSafeEdge(cur, rot, sz.x, sz.y);
                if (next == cur) next = DeadZoneStore.EDGE_AUTO;
                store.setEdgeOverride(next);
                notifyService();
                refreshUi();
            }
        });
        root.addView(btnEdge);

        // Extra gap before destructive Reset button so users never hit it by accident
        View dangerGap = new View(this);
        root.addView(dangerGap, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(24)));

        // Reset button with confirmation dialog
        Button btnReset = makeActionButton("ล้างแผนที่จุดบอดทั้งหมด (Reset)", 0xFFC62828);
        btnReset.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("ยืนยันล้างแผนที่จุดบอด?")
                        .setMessage("ต้องการล้างพิกัดจุดบอดที่สแกนไว้ทั้งหมดใช่ไหมครับ?")
                        .setNegativeButton("ยกเลิก", null)
                        .setPositiveButton("ล้างข้อมูล", new DialogInterface.OnClickListener() {
                            @Override public void onClick(DialogInterface dialog, int which) {
                                store.clearDeadGrid();
                                notifyService();
                                refreshUi();
                                Toast.makeText(MainActivity.this, "ล้างแผนที่จุดบอดแล้ว", Toast.LENGTH_SHORT).show();
                            }
                        })
                        .show();
            }
        });
        root.addView(btnReset);

        // Generous bottom spacer so any button can be scrolled completely away from dead zones or floating bar
        View bottomSpacer = new View(this);
        root.addView(bottomSpacer, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(260)));

        scroll.addView(root);
        setContentView(scroll);
    }

    @Override
    protected void onResume() {
        super.onResume();
        IntentFilter f = new IntentFilter(SafeTouchService.ACTION_STATUS_CHANGED);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(statusReceiver, f, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(statusReceiver, f);
        }
        refreshUi();
    }

    @Override
    protected void onPause() {
        super.onPause();
        try { unregisterReceiver(statusReceiver); } catch (Exception ignored) {}
    }

    private void notifyService() {
        sendBroadcast(new Intent(SafeTouchService.ACTION_REFRESH).setPackage(getPackageName()));
    }

    private void refreshUi() {
        boolean running = SafeTouchService.isRunning();
        int dead = store.countDeadCells();
        StringBuilder sb = new StringBuilder();
        sb.append("สถานะบริการ: ").append(running ? "ทำงานอยู่ (Active)" : "ยังไม่เปิด (กดปุ่มข้อ 1 แล้วเปิด SafeTouch Bar)");
        sb.append("\nตำแหน่งแถบเมนูล่าสุด: ").append(SafeTouchService.getLastPlacementSummary());
        sb.append("\nแผนที่จุดบอด: ").append(store.hasScan()
                ? (dead + " / 160 ช่อง (" + Math.round(dead * 100f / 160f) + "% ของจอ)")
                : "ยังไม่ได้สแกน (กดปุ่มข้อ 2)");
        statusText.setText(sb.toString());

        GradientDrawable rotBg = new GradientDrawable();
        rotBg.setCornerRadius(dp(10));
        if (store.isRotationLocked()) {
            rotBg.setColor(0xFF0288D1);
            btnRotation.setText("สถานะหมุนจอ: ล็อกค้างไว้อยู่ (แตะเพื่อปลดล็อก / หรือกดค้าง ↻ 1 วิ)");
        } else if (store.getRotationMode() == DeadZoneStore.ROT_FULL_SENSOR) {
            rotBg.setColor(0xFF455A64);
            btnRotation.setText("โหมดหมุนจอ: อัตโนมัติ 4 ทิศ (แตะ ↻ หมุน / กดค้าง ↻ 1 วิ ล็อกจอ)");
        } else {
            rotBg.setColor(0xFF455A64);
            btnRotation.setText("โหมดหมุนจอ: ตามระบบเครื่อง (แตะ ↻ หมุน / กดค้าง ↻ 1 วิ ล็อกจอ)");
        }
        btnRotation.setBackground(rotBg);

        int eo = store.getEdgeOverride();
        String edgeLabel = (eo == DeadZoneStore.EDGE_AUTO)
                ? "อัตโนมัติหลบจุดบอด (Smart Auto)"
                : new DeadZoneStore.EdgePlacement(eo, true, 0, 1, 1, false).getEdgeLabelThai();
        btnEdge.setText("ตำแหน่งแถบเมนู: " + edgeLabel);

        miniMapView.setGrid(store.loadDeadGrid());
    }

    private LinearLayout makeCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(14);
        card.setPadding(pad, pad, pad, pad);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.WHITE);
        bg.setCornerRadius(dp(12));
        bg.setStroke(dp(1), 0xFFDDE3EA);
        card.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(12);
        card.setLayoutParams(lp);
        return card;
    }

    private Button makeActionButton(String text, int bgColor) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(15f);
        b.setMinHeight(dp(52));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(bgColor);
        bg.setCornerRadius(dp(10));
        b.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(14);
        b.setLayoutParams(lp);
        return b;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private static final class MiniMapView extends View {
        private boolean[][] grid = new boolean[DeadZoneStore.GRID_ROWS][DeadZoneStore.GRID_COLS];
        private final Paint goodPaint = new Paint();
        private final Paint deadPaint = new Paint();
        private final Paint linePaint = new Paint();
        private final RectF r = new RectF();

        MiniMapView(Context ctx) {
            super(ctx);
            goodPaint.setColor(0xFFDCFCE7);
            deadPaint.setColor(0xFFEF4444);
            linePaint.setColor(0xFFCBD5E1);
            linePaint.setStyle(Paint.Style.STROKE);
            linePaint.setStrokeWidth(1f);
        }

        void setGrid(boolean[][] g) {
            this.grid = g;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float cw = getWidth() / (float) DeadZoneStore.GRID_COLS;
            float ch = getHeight() / (float) DeadZoneStore.GRID_ROWS;
            for (int row = 0; row < DeadZoneStore.GRID_ROWS; row++) {
                for (int col = 0; col < DeadZoneStore.GRID_COLS; col++) {
                    r.set(col * cw, row * ch, (col + 1) * cw, (row + 1) * ch);
                    canvas.drawRect(r, grid[row][col] ? deadPaint : goodPaint);
                    canvas.drawRect(r, linePaint);
                }
            }
        }
    }
}
