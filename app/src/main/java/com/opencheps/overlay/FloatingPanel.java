package com.opencheps.overlay;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Color;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.Button;
import android.os.Build;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.ImageButton;
import android.widget.TextView;

import com.opencheps.R;
import com.opencheps.util.Side;

public class FloatingPanel {

    private final Context ctx;
    private final WindowManager wm;
    private View root;
    private WindowManager.LayoutParams lp;
    private TextView statusTv, evalTv, sideWhiteTv, sideBlackTv;
    private ImageButton toggleBtn;
    private boolean paused = false;
    private Side userSide = Side.WHITE;
    private int screenW, screenH;
    private FrameLayout selectionRoot;
    private Rect selectedScanArea;
    private volatile Rect detectedScanArea;
    public void setDetectedScanArea(Rect r) { detectedScanArea = r == null ? null : new Rect(r); }

    public interface Listener {
        void onPauseToggle(boolean paused);
        void onStop();
        void onRecalibrate();
        void onSideChange(Side newSide);
        void onScanEditing(boolean editing);
        void onScanArea(Rect bounds);
    }
    private Listener listener;

    public FloatingPanel(Context ctx) {
        this.ctx = ctx;
        this.wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
    }

    public void setListener(Listener l) { this.listener = l; }

    @SuppressLint("ClickableViewAccessibility")
    public void attach() {
        if (root != null) return;
        root = LayoutInflater.from(ctx).inflate(R.layout.floating_panel, null);
        statusTv    = root.findViewById(R.id.panelStatus);
        evalTv      = root.findViewById(R.id.panelEval);
        sideWhiteTv = root.findViewById(R.id.sideWhite);
        sideBlackTv = root.findViewById(R.id.sideBlack);
        toggleBtn   = root.findViewById(R.id.panelToggle);
        ImageButton stopBtn  = root.findViewById(R.id.panelStop);
        ImageButton recalBtn = root.findViewById(R.id.panelRecal);

        toggleBtn.setOnClickListener(v -> {
            paused = !paused;
            toggleBtn.setImageResource(paused
                    ? android.R.drawable.ic_media_play
                    : android.R.drawable.ic_media_pause);
            if (listener != null) listener.onPauseToggle(paused);
        });
        stopBtn.setOnClickListener(v -> {
            if (listener != null) listener.onStop();
        });
        recalBtn.setOnClickListener(v -> {
            if (listener != null) listener.onRecalibrate();
        });
        root.findViewById(R.id.panelScanArea).setOnClickListener(v -> editScanArea());
        sideWhiteTv.setOnClickListener(v -> chooseSide(Side.WHITE));
        sideBlackTv.setOnClickListener(v -> chooseSide(Side.BLACK));

        int type = Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.x = 16;
        lp.y = 80;

        root.setOnTouchListener(new View.OnTouchListener() {
            float dx, dy; int sx, sy; boolean dragging;
            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        dx = e.getRawX(); dy = e.getRawY();
                        sx = lp.x; sy = lp.y;
                        dragging = false;
                        return false;
                    case MotionEvent.ACTION_MOVE:
                        float dist = (float) Math.hypot(e.getRawX() - dx, e.getRawY() - dy);
                        if (dist > 16) {
                            dragging = true;
                            lp.x = sx + (int) (e.getRawX() - dx);
                            lp.y = sy + (int) (e.getRawY() - dy);
                            try { wm.updateViewLayout(root, lp); } catch (Exception ignored) {}
                            return true;
                        }
                        return false;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        return dragging;
                    default:
                        return false;
                }
            }
        });

        try { wm.addView(root, lp); } catch (Exception ignored) {}
        renderSideToggle();
    }

    private void editScanArea() {
        if (root == null || lp == null || selectionRoot != null) return;
        FrameLayout frame = new FrameLayout(ctx);
        ScanSelection view = new ScanSelection(ctx);
        frame.addView(view, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout bar = new LinearLayout(ctx);
        bar.setGravity(Gravity.CENTER);
        bar.setBackgroundColor(0xDD202020);
        Button save = new Button(ctx), auto = new Button(ctx), cancel = new Button(ctx);
        save.setText("Use area"); auto.setText("Auto"); cancel.setText("Cancel");
        save.setAllCaps(false); auto.setAllCaps(false); cancel.setAllCaps(false);
        bar.addView(save); bar.addView(auto); bar.addView(cancel);
        FrameLayout.LayoutParams controls = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        controls.bottomMargin = Math.round(32 * ctx.getResources().getDisplayMetrics().density);
        frame.addView(bar, controls);
        save.setOnClickListener(v -> {
            Rect bounds = view.screenBounds();
            if (bounds == null) return;
            selectedScanArea = new Rect(bounds);
            if (listener != null) listener.onScanArea(bounds);
            closeSelection(true);
        });
        auto.setOnClickListener(v -> {
            selectedScanArea = null;
            if (listener != null) listener.onScanArea(null);
            closeSelection(true);
        });
        cancel.setOnClickListener(v -> closeSelection(true));
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(-1, -1, lp.type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.LEFT;
        selectionRoot = frame;
        if (listener != null) listener.onScanEditing(true);
        root.setVisibility(View.INVISIBLE);
        try { wm.addView(frame, params); }
        catch (Exception e) { closeSelection(true); }
    }

    private void closeSelection(boolean notify) {
        if (selectionRoot == null) return;
        try { wm.removeViewImmediate(selectionRoot); } catch (Exception ignored) {}
        selectionRoot = null;
        if (root != null) root.setVisibility(View.VISIBLE);
        if (notify && listener != null) listener.onScanEditing(false);
    }

    private final class ScanSelection extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Rect box = new Rect();
        private float startX, startY;
        private boolean dragging;
        ScanSelection(Context context) { super(context); }
        @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            int side = Math.min(w, h) * 4 / 5;
            int x = (w - side) / 2, y = (h - side) / 2;
            box.set(x, y, x + side, y + side);
            Rect initial = selectedScanArea != null ? selectedScanArea : detectedScanArea;
            if (initial != null) {
                post(() -> {
                    int[] loc = new int[2]; getLocationOnScreen(loc);
                    Rect saved = new Rect(initial);
                    saved.offset(-loc[0], -loc[1]);
                    if (saved.left >= 0 && saved.top >= 0 && saved.right <= getWidth()
                            && saved.bottom <= getHeight()) {
                        int s = Math.min(saved.width(), saved.height());
                        box.set(saved.left, saved.top, saved.left + s, saved.top + s);
                        invalidate();
                    }
                });
            }
        }
        @Override protected void onDraw(Canvas c) {
            super.onDraw(c);
            paint.setStyle(Paint.Style.FILL); paint.setColor(0x80000000);
            c.drawRect(0, 0, getWidth(), box.top, paint);
            c.drawRect(0, box.bottom, getWidth(), getHeight(), paint);
            c.drawRect(0, box.top, box.left, box.bottom, paint);
            c.drawRect(box.right, box.top, getWidth(), box.bottom, paint);
            paint.setColor(Color.CYAN); paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(3);
            c.drawRect(box, paint); paint.setStrokeWidth(1);
            for (int i = 1; i < 8; i++) {
                float x = box.left + i * box.width() / 8f, y = box.top + i * box.height() / 8f;
                c.drawLine(x, box.top, x, box.bottom, paint);
                c.drawLine(box.left, y, box.right, y, paint);
            }
            paint.setStyle(Paint.Style.FILL); paint.setColor(Color.WHITE);
            paint.setTextSize(14 * getResources().getDisplayMetrics().scaledDensity);
            paint.setTextAlign(Paint.Align.CENTER);
            c.drawText("Drag from one board corner to its opposite", getWidth() / 2f,
                    64 * getResources().getDisplayMetrics().density, paint);
        }
        @Override public boolean onTouchEvent(MotionEvent e) {
            float x = Math.max(0, Math.min(getWidth(), e.getX()));
            float y = Math.max(0, Math.min(getHeight(), e.getY()));
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    startX = x; startY = y; dragging = true; return true;
                case MotionEvent.ACTION_MOVE:
                case MotionEvent.ACTION_UP:
                    if (!dragging) return false;
                    int side = Math.round(Math.min(Math.abs(x - startX), Math.abs(y - startY)));
                    if (side >= Math.max(64, Math.min(getWidth(), getHeight()) / 8)) {
                        int left = Math.round(x < startX ? startX - side : startX);
                        int top = Math.round(y < startY ? startY - side : startY);
                        left = Math.max(0, Math.min(getWidth() - side, left));
                        top = Math.max(0, Math.min(getHeight() - side, top));
                        box.set(left, top, left + side, top + side);
                        invalidate();
                    }
                    if (e.getActionMasked() == MotionEvent.ACTION_UP) dragging = false;
                    return true;
                case MotionEvent.ACTION_CANCEL: dragging = false; return true;
                default: return true;
            }
        }
        Rect screenBounds() {
            if (box.width() < 64 || box.height() != box.width()) return null;
            int[] loc = new int[2]; getLocationOnScreen(loc);
            Rect out = new Rect(box); out.offset(loc[0], loc[1]); return out;
        }
    }

    private void chooseSide(Side s) {
        if (s == userSide) return;
        userSide = s;
        renderSideToggle();
        if (listener != null) listener.onSideChange(s);
    }

    private void renderSideToggle() {
        if (sideWhiteTv == null || sideBlackTv == null) return;
        sideWhiteTv.post(() -> {
            if (userSide == Side.WHITE) {
                sideWhiteTv.setBackgroundResource(R.drawable.pill_white);
                sideWhiteTv.setTextColor(0xFF000000);
                sideBlackTv.setBackgroundResource(R.drawable.pill_unselected);
                sideBlackTv.setTextColor(0xFFCCCCCC);
            } else {
                sideBlackTv.setBackgroundResource(R.drawable.pill_black);
                sideBlackTv.setTextColor(0xFFFFFFFF);
                sideWhiteTv.setBackgroundResource(R.drawable.pill_unselected);
                sideWhiteTv.setTextColor(0xFFCCCCCC);
            }
        });
    }

    public void setUserSide(Side s) {
        userSide = s;
        renderSideToggle();
    }

    public void placeBottomLeft(int screenWidth, int screenHeight) {
        this.screenW = screenWidth;
        this.screenH = screenHeight;
        if (root == null || lp == null) return;
        root.post(() -> {
            int h = root.getHeight();
            if (h <= 0) h = 180;
            lp.x = 16;
            lp.y = Math.max(40, screenHeight - h - 200);
            try { wm.updateViewLayout(root, lp); } catch (Exception ignored) {}
        });
    }

    public boolean isPaused() { return paused; }

    public void setStatus(String s) {
        if (statusTv != null) statusTv.post(() -> statusTv.setText(s));
    }

    public void setEval(String s) {
        if (evalTv != null) evalTv.post(() -> evalTv.setText(s == null ? "" : s));
    }

    public void detach() {
        closeSelection(false);
        if (root != null) {
            try { wm.removeView(root); } catch (Exception ignored) {}
            root = null;
        }
    }
}
