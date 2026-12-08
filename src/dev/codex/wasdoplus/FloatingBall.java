package dev.codex.wasdoplus;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Insets;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.WindowMetrics;

import java.util.ArrayList;
import java.util.List;

/** Small overlay scoped to the app receiving mappings. */
final class FloatingBall {
    private static final String TAG = "KeyMappingPlus";
    private static final int NO_POINTER = -1;

    private final Context context;
    private final InputBridge bridge;
    private final SharedPreferences preferences;
    private final List<RectF> occupied = new ArrayList<>();
    private final Runnable openMenu;
    private final Rect safe = new Rect();
    private final int touchSlop;
    private BallView view;
    private WindowManager.LayoutParams window;
    private boolean unavailable;
    private int size;
    private int touchPointer = NO_POINTER;
    private boolean mousePressed;
    private boolean dragging;
    private float downX;
    private float downY;
    private int originalX;
    private int originalY;

    FloatingBall(Context context, InputBridge bridge, Runnable openMenu) {
        this.context = context;
        this.bridge = bridge;
        this.openMenu = openMenu;
        preferences = context.getSharedPreferences("floating_ball", Context.MODE_PRIVATE);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
    }

    void show(Profiles.Profile profile, WindowManager windows, int width, int height) {
        if (view != null || unavailable) return;
        BallView button = new BallView(context);
        button.setClickable(true);
        button.setContentDescription("打开游戏内悬浮菜单");
        button.setOnClickListener(v -> {
            if (view == v && v.isAttachedToWindow()) openMenu.run();
        });

        WindowManager.LayoutParams params = new WindowManager.LayoutParams(0, 0,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.LEFT;
        params.setFitInsetsTypes(0);
        params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        params.setTitle("键映 Plus 悬浮球");
        window = params;
        position(profile, windows.getMaximumWindowMetrics(), width, height);
        try {
            bridge.addOverlay(button, params);
            view = button;
        } catch (RuntimeException failed) {
            unavailable = true;
            window = null;
            Log.w(TAG, "Could not open the floating editor button", failed);
        }
    }

    void hide() {
        unavailable = false;
        if (view == null) return;
        cancelPress();
        bridge.removeOverlay(view);
        view = null;
        window = null;
    }

    void relayout(Profiles.Profile profile, WindowManager windows, int width, int height) {
        if (view == null) return;
        cancelPress();
        position(profile, windows.getMaximumWindowMetrics(), width, height);
        applyPosition();
    }

    Rect bounds() {
        if (window == null) return new Rect();
        return new Rect(window.x, window.y, window.x + size, window.y + size);
    }

    boolean beginMousePress(float x, float y) {
        if (!isTouchable() || touchPointer != NO_POINTER || mousePressed || !contains(x, y)) return false;
        mousePressed = true;
        beginPress(x, y);
        return true;
    }

    void moveMousePress(float x, float y) {
        if (mousePressed && isTouchable() && Float.isFinite(x) && Float.isFinite(y)) drag(x, y);
    }

    void finishMousePress(float x, float y) {
        if (!mousePressed) return;
        if (isTouchable() && Float.isFinite(x) && Float.isFinite(y)) finishPress(x, y);
        else cancelPress();
    }

    void cancelMousePress() {
        if (mousePressed) cancelPress();
    }

    private boolean isTouchable() {
        return view != null && view.isAttachedToWindow() && view.isShown() && window != null
                && (window.flags & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) == 0;
    }

    private void position(Profiles.Profile profile, WindowMetrics metrics, int width, int height) {
        size = dp(48);
        int margin = dp(6);
        Insets system = metrics.getWindowInsets().getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
        int left = system.left + margin;
        int top = system.top + margin;
        safe.set(left, top, Math.max(left, width - system.right - margin - size),
                Math.max(top, height - system.bottom - margin - size));

        occupied.clear();
        for (Profiles.Rule rule : profile.rules) {
            reserve(rule.x * width, rule.y * height, dp(8));
        }
        for (Profiles.WheelDrag drag : profile.wheelDrags) {
            reserve(drag.startX * width, drag.startY * height, dp(8));
            reserve(drag.endX * width, drag.endY * height, dp(8));
        }
        if (profile.zoomSlider != null) {
            Profiles.ZoomSlider zoom = profile.zoomSlider;
            int gap = dp(8);
            occupied.add(new RectF(Math.min(zoom.highX, zoom.lowX) * width - gap,
                    Math.min(zoom.highY, zoom.lowY) * height - gap,
                    Math.max(zoom.highX, zoom.lowX) * width + gap,
                    Math.max(zoom.highY, zoom.lowY) * height + gap));
        }
        int shorterSide = Math.min(width, height);
        if (profile.dial != null) {
            Profiles.Dial dial = profile.dial;
            boolean canSprint = dial.sprint || dial.sprintKey != InputEngine.Joystick.NO_SPRINT_KEY;
            reserve(dial.x * width, dial.y * height, (canSprint ? dial.outer : dial.inner) * shorterSide);
        }
        if (profile.look != null) reserve(profile.look.x * width, profile.look.y * height, profile.look.radius * shorterSide);

        window.width = size;
        window.height = size;
        int preferredX = safe.left + Math.round(safe.width() * preferences.getFloat("x", 1f));
        int preferredY = safe.top + Math.round(safe.height() * preferences.getFloat("y", .23f));
        setPosition(preferredX, preferredY, true);
    }

    private void reserve(float x, float y, float radius) {
        occupied.add(new RectF(x - radius, y - radius, x + radius, y + radius));
    }

    private boolean free(int x, int y) {
        for (RectF blocked : occupied) {
            if (x < blocked.right && x + size > blocked.left && y < blocked.bottom && y + size > blocked.top) return false;
        }
        return true;
    }

    private void setPosition(int requestedX, int requestedY, boolean findFree) {
        int x = clamp(requestedX, safe.left, safe.right);
        int y = clamp(requestedY, safe.top, safe.bottom);
        if (free(x, y)) {
            window.x = x;
            window.y = y;
            window.alpha = 1f;
            window.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            return;
        }
        if (!findFree) return;

        // Find the closest safe point along or between the two sides of the screen.
        long best = Long.MAX_VALUE;
        for (int column = 0; column <= 12; column++) {
            int candidateX = safe.left + Math.round(safe.width() * (column / 12f));
            for (int row = 0; row <= 16; row++) {
                int candidateY = safe.top + Math.round(safe.height() * (row / 16f));
                long dx = candidateX - x;
                long dy = candidateY - y;
                long distance = dx * dx + dy * dy;
                if (distance >= best || !free(candidateX, candidateY)) continue;
                window.x = candidateX;
                window.y = candidateY;
                best = distance;
            }
        }
        if (best != Long.MAX_VALUE) {
            window.alpha = 1f;
            window.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        } else {
            // Keep the game controls reachable even for layouts covering the full screen.
            window.x = x;
            window.y = y;
            window.alpha = 0f;
            window.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        }
    }

    private void applyPosition() {
        if (view == null) return;
        bridge.updateOverlay(view, window);
        view.invalidate();
    }

    private void savePosition() {
        float x = (float) (window.x - safe.left) / Math.max(1, safe.width());
        float y = (float) (window.y - safe.top) / Math.max(1, safe.height());
        preferences.edit().putFloat("x", x).putFloat("y", y).apply();
    }

    private boolean contains(float x, float y) {
        return x >= window.x && x < window.x + size && y >= window.y && y < window.y + size;
    }

    private void beginPress(float x, float y) {
        dragging = false;
        downX = x;
        downY = y;
        originalX = window.x;
        originalY = window.y;
        view.setPressed(true);
    }

    private void drag(float x, float y) {
        float dx = x - downX;
        float dy = y - downY;
        if (!dragging && Math.hypot(dx, dy) <= touchSlop) return;
        dragging = true;
        int left = window.x;
        int top = window.y;
        setPosition(originalX + Math.round(dx), originalY + Math.round(dy), false);
        if (left != window.x || top != window.y) applyPosition();
    }

    private void finishPress(float x, float y) {
        BallView button = view;
        boolean click = !dragging && contains(x, y);
        if (dragging) savePosition();
        cancelPress();
        if (click && button != null && button.isAttachedToWindow()) button.performClick();
    }

    private void cancelPress() {
        touchPointer = NO_POINTER;
        mousePressed = false;
        dragging = false;
        if (view != null) view.setPressed(false);
    }

    private static int clamp(int value, int low, int high) {
        return Math.max(low, Math.min(high, value));
    }

    private int dp(int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    private final class BallView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private UiPalette palette;

        BallView(Context context) {
            super(context);
            palette = new UiPalette(context);
        }

        @Override protected void onConfigurationChanged(Configuration configuration) {
            super.onConfigurationChanged(configuration);
            palette = new UiPalette(getContext());
            invalidate();
        }

        @Override protected void onDetachedFromWindow() {
            if (view == this) cancelPress();
            super.onDetachedFromWindow();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float center = getWidth() / 2f;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x33000000);
            canvas.drawCircle(center, center + dp(1), center - dp(2), paint);
            int icon = isPressed() ? palette.onSurfaceVariant : palette.onPrimary;
            paint.setColor(isPressed() ? palette.surfaceVariant : palette.primary);
            canvas.drawCircle(center, center - dp(1), center - dp(3), paint);
            paint.setColor(UiPalette.withAlpha(icon, 112));
            paint.setStrokeWidth(dp(1));
            paint.setStyle(Paint.Style.STROKE);
            canvas.drawCircle(center, center - dp(1), center - dp(3), paint);
            paint.setColor(icon);
            paint.setStrokeWidth(dp(2));
            paint.setStyle(Paint.Style.STROKE);
            canvas.drawRoundRect(center - dp(11), center - dp(7), center + dp(11), center + dp(6), dp(3), dp(3), paint);
            paint.setStyle(Paint.Style.FILL);
            canvas.drawRect(center - dp(6), center - dp(3), center - dp(3), center - dp(1), paint);
            canvas.drawRect(center - dp(1), center - dp(3), center + dp(2), center - dp(1), paint);
            canvas.drawRect(center + dp(4), center - dp(3), center + dp(7), center - dp(1), paint);
            canvas.drawRect(center - dp(5), center + dp(2), center + dp(5), center + dp(3), paint);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (view != this || window == null) return false;
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                int buttons = event.getButtonState();
                if (event.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE && buttons != 0
                        && (buttons & MotionEvent.BUTTON_PRIMARY) == 0) return false;
                cancelMousePress();
                touchPointer = event.getPointerId(0);
                beginPress(event.getRawX(), event.getRawY());
                return true;
            }
            if (touchPointer == NO_POINTER) return false;
            int index = event.findPointerIndex(touchPointer);
            if (action == MotionEvent.ACTION_CANCEL || index < 0) {
                cancelPress();
                return true;
            }
            if (action == MotionEvent.ACTION_MOVE) drag(event.getRawX(index), event.getRawY(index));
            if ((action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP) && event.getActionIndex() == index) {
                finishPress(event.getRawX(index), event.getRawY(index));
            }
            return true;
        }
    }
}
