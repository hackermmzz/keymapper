package dev.codex.wasdoplus;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.hardware.input.InputManager;
import android.os.Build;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;

/** Draws the captured mouse pointer without taking focus or intercepting touches. */
final class VisibleMouseCursor {
    private static final String TAG = "KeyMappingPlus";
    private static final float SIZE_DP = 28;
    private static final float TIP_DP = 3;
    private static final float OPACITY = .70f;

    private final InputBridge bridge;
    private CursorView view;
    private WindowManager.LayoutParams window;

    VisibleMouseCursor(InputBridge bridge) {
        this.bridge = bridge;
    }

    boolean isShowing() { return view != null; }

    boolean show(float x, float y) {
        if (!Float.isFinite(x) || !Float.isFinite(y)) return false;
        if (view != null) {
            move(x, y);
            return view != null;
        }

        Context context = bridge.overlayContext();
        CursorView cursor = new CursorView(context);
        int size = Math.round(SIZE_DP * cursor.density);
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(size, size,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.LEFT;
        params.setFitInsetsTypes(0);
        params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        params.setTitle("键映 Plus 鼠标光标");
        params.alpha = touchThroughOpacity(context);
        if (params.alpha <= 0) return false;
        params.x = hotspotPosition(x, cursor.density);
        params.y = hotspotPosition(y, cursor.density);
        cursor.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View attached) {}

            @Override public void onViewDetachedFromWindow(View detached) {
                if (view != detached) return;
                view = null;
                window = null;
                bridge.getMainExecutor().execute(() -> bridge.removeOverlay(detached));
            }
        });
        try {
            bridge.addOverlay(cursor, params);
            view = cursor;
            window = params;
            return true;
        } catch (RuntimeException unavailable) {
            Log.w(TAG, "Could not show the software mouse cursor", unavailable);
            return false;
        }
    }

    void move(float x, float y) {
        if (view == null || !Float.isFinite(x) || !Float.isFinite(y)) return;
        int left = hotspotPosition(x, view.density), top = hotspotPosition(y, view.density);
        if (left == window.x && top == window.y) return;
        window.x = left;
        window.y = top;
        try {
            bridge.updateOverlay(view, window);
        } catch (RuntimeException unavailable) {
            Log.w(TAG, "Could not move the software mouse cursor", unavailable);
            hide();
        }
    }

    void hide() {
        CursorView cursor = view;
        view = null;
        window = null;
        if (cursor != null) bridge.removeOverlay(cursor);
    }

    private static int hotspotPosition(float coordinate, float density) {
        // Keep the tip at the requested point even when the rest of the cursor crosses an edge.
        return Math.round(coordinate - TIP_DP * density);
    }

    private static float touchThroughOpacity(Context context) {
        if (Build.VERSION.SDK_INT >= 31) {
            InputManager inputs = context.getSystemService(InputManager.class);
            if (inputs != null) return Math.min(OPACITY, inputs.getMaximumObscuringOpacityForTouch() * .9f);
        }
        return OPACITY;
    }

    private static final class CursorView extends View {
        final float density;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path arrow = new Path();

        CursorView(Context context) {
            super(context);
            density = getResources().getDisplayMetrics().density;
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            paint.setStrokeWidth(1.65f * density);
            paint.setStrokeJoin(Paint.Join.ROUND);
            arrow.moveTo(TIP_DP * density, TIP_DP * density);
            arrow.lineTo(3 * density, 22 * density);
            arrow.lineTo(8 * density, 17.3f * density);
            arrow.lineTo(11.8f * density, 25 * density);
            arrow.lineTo(16.1f * density, 23 * density);
            arrow.lineTo(12.3f * density, 15.6f * density);
            arrow.lineTo(20 * density, 15.6f * density);
            arrow.close();
        }

        @Override protected void onDraw(Canvas canvas) {
            paint.setColor(Color.WHITE);
            paint.setStyle(Paint.Style.FILL);
            canvas.drawPath(arrow, paint);
            paint.setColor(0xff15191d);
            paint.setStyle(Paint.Style.STROKE);
            canvas.drawPath(arrow, paint);
        }
    }
}
