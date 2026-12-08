package dev.codex.wasdoplus;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

final class LayoutBoard extends View {
    static final float MARKER_RADIUS_DP = 21;
    private static final Typeface MARKER_FONT = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private static final int WHEEL_UP = 0xff785529;
    private static final int WHEEL_DOWN = 0xff76518b;
    private static final int ZOOM_HIGH = 0xff413576;
    private static final int ZOOM_LOW = 0xff265c73;
    private static final int GAME_RULE = 0xff325945;
    private final Profiles.Profile profile;
    private final boolean overlay;
    private final Runnable moved;
    private final Consumer<Object> selected;
    private final TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final float density;
    private final float slop;
    private UiPalette palette;
    private Marker moving;
    private int dragPointer = -1;
    private boolean dragging;
    private float downX;
    private float downY;
    private float originalX;
    private float originalY;

    LayoutBoard(Context context, Profiles.Profile profile, boolean overlay, Runnable moved, Consumer<Object> selected) {
        super(context);
        this.profile = profile;
        this.overlay = overlay;
        this.moved = moved;
        this.selected = selected;
        density = getResources().getDisplayMetrics().density;
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
        setContentDescription("触控位置画布");
        updatePalette();
        if (!overlay) setClipToOutline(true);
    }

    @Override protected void onConfigurationChanged(Configuration configuration) {
        super.onConfigurationChanged(configuration);
        updatePalette();
    }

    private void updatePalette() {
        palette = new UiPalette(getContext());
        if (!overlay) setBackground(MainActivity.background(palette.surfaceVariant, 14, getContext()));
        invalidate();
    }

    private List<Marker> markers() {
        List<Marker> markers = new ArrayList<>();
        if (profile.dial != null) markers.add(new Marker(profile.dial, profile.dial.x, profile.dial.y, "WASD"));
        if (profile.look != null) markers.add(new Marker(profile.look, profile.look.x, profile.look.y, "视角"));
        for (Profiles.Rule rule : profile.rules) markers.add(new Marker(rule, rule.x, rule.y, markerLabel(rule.keyCode)));
        for (Profiles.WheelDrag drag : profile.wheelDrags) {
            String wheel = drag.up ? "滚↑" : "滚↓";
            markers.add(new Marker(drag, drag.startX, drag.startY, wheel + "起"));
            markers.add(new Marker(drag, drag.endX, drag.endY, wheel + "终", true));
        }
        if (profile.zoomSlider != null) {
            Profiles.ZoomSlider zoom = profile.zoomSlider;
            markers.add(new Marker(zoom, zoom.highX, zoom.highY, "高倍"));
            markers.add(new Marker(zoom, zoom.lowX, zoom.lowY, "低倍", true));
        }
        return markers;
    }

    private static String markerLabel(int code) {
        switch (code) {
            case KeyEvent.KEYCODE_ALT_LEFT: return "左Alt";
            case KeyEvent.KEYCODE_ALT_RIGHT: return "右Alt";
            case KeyEvent.KEYCODE_SPACE: return "空格";
            case Profiles.MOUSE_LEFT: return "左键";
            case Profiles.MOUSE_RIGHT: return "右键";
            case Profiles.MOUSE_MIDDLE: return "中键";
            case Profiles.MOUSE_BACK: return "侧键1";
            case Profiles.MOUSE_FORWARD: return "侧键2";
            default: return Profiles.keyName(code);
        }
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (!overlay) {
            paint.setColor(UiPalette.withAlpha(palette.outline, 112));
            paint.setStrokeWidth(density);
            for (int line = 1; line < 8; line++) {
                float x = getWidth() * line / 8f;
                canvas.drawLine(x, 0, x, getHeight(), paint);
            }
            for (int line = 1; line < 5; line++) {
                float y = getHeight() * line / 5f;
                canvas.drawLine(0, y, getWidth(), y, paint);
            }
        } else {
            canvas.drawColor(0x34000000);
        }
        float shorter = Math.min(getWidth(), getHeight());
        if (profile.look != null) {
            Profiles.Look look = profile.look;
            float x = look.x * getWidth(), y = look.y * getHeight(), radius = look.radius * shorter;
            paint.setColor(0x2c4187a8);
            canvas.drawCircle(x, y, radius, paint);
            ring(canvas, x, y, radius, 0xff5096b7);
        }
        for (Profiles.WheelDrag drag : profile.wheelDrags) drawWheelPath(canvas, drag);
        if (profile.zoomSlider != null) drawZoomTrack(canvas, profile.zoomSlider);
        for (Marker marker : markers()) {
            float x = marker.x * getWidth(), y = marker.y * getHeight();
            if (marker.item instanceof Profiles.Dial) {
                Profiles.Dial dial = (Profiles.Dial) marker.item;
                ring(canvas, x, y, dial.inner * shorter, 0xff568061);
                if (dial.sprint || dial.sprintKey >= 0) ring(canvas, x, y, dial.outer * shorter, 0xffb98d29);
            }
            drawMarker(canvas, x, y, marker);
        }
    }

    private void drawWheelPath(Canvas canvas, Profiles.WheelDrag drag) {
        float x1 = drag.startX * getWidth(), y1 = drag.startY * getHeight();
        float x2 = drag.endX * getWidth(), y2 = drag.endY * getHeight();
        paint.setColor(drag.up ? WHEEL_UP : WHEEL_DOWN);
        paint.setStrokeWidth(2.5f * density);
        canvas.drawLine(x1, y1, x2, y2, paint);
        float dx = x2 - x1, dy = y2 - y1;
        float length = (float) Math.hypot(dx, dy);
        if (length <= (2 * MARKER_RADIUS_DP + 12) * density) return;
        float ux = dx / length, uy = dy / length;
        float tipX = x2 - ux * (MARKER_RADIUS_DP + 2) * density;
        float tipY = y2 - uy * (MARKER_RADIUS_DP + 2) * density;
        float baseX = tipX - ux * 11 * density, baseY = tipY - uy * 11 * density;
        Path arrow = new Path();
        arrow.moveTo(tipX, tipY);
        arrow.lineTo(baseX - uy * 5 * density, baseY + ux * 5 * density);
        arrow.lineTo(baseX + uy * 5 * density, baseY - ux * 5 * density);
        arrow.close();
        canvas.drawPath(arrow, paint);
    }

    private void drawZoomTrack(Canvas canvas, Profiles.ZoomSlider zoom) {
        float x1 = zoom.highX * getWidth(), y1 = zoom.highY * getHeight();
        float x2 = zoom.lowX * getWidth(), y2 = zoom.lowY * getHeight();
        paint.setColor(0xff413576);
        paint.setStrokeWidth(7 * density);
        canvas.drawLine(x1, y1, x2, y2, paint);
        paint.setColor(0xffe8e1ff);
        paint.setStrokeWidth(2 * density);
        canvas.drawLine(x1, y1, x2, y2, paint);
    }

    private void ring(Canvas canvas, float x, float y, float radius, int color) {
        paint.setColor(color);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.5f * density);
        canvas.drawCircle(x, y, radius, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private void drawMarker(Canvas canvas, float x, float y, Marker marker) {
        paint.setTypeface(MARKER_FONT);
        paint.setTextSize(12 * density);
        paint.setTextAlign(Paint.Align.CENTER);
        float radius = MARKER_RADIUS_DP * density;
        int textColor = 0xffffffff;
        if (marker.item instanceof Profiles.WheelDrag) {
            paint.setColor(((Profiles.WheelDrag) marker.item).up ? WHEEL_UP : WHEEL_DOWN);
        } else if (marker.item instanceof Profiles.ZoomSlider) {
            paint.setColor(marker.secondEndpoint ? ZOOM_LOW : ZOOM_HIGH);
        } else if (marker.item instanceof Profiles.Look) {
            paint.setColor(0xff285972);
        } else if (overlay) {
            paint.setColor(GAME_RULE);
        } else {
            paint.setColor(palette.primary);
            textColor = palette.onPrimary;
        }
        canvas.drawCircle(x, y, radius, paint);
        if (overlay) ring(canvas, x, y, radius, 0xedffffff);
        paint.setColor(textColor);
        CharSequence text = TextUtils.ellipsize(marker.label, paint, 2 * radius - 6 * density, TextUtils.TruncateAt.END);
        canvas.drawText(text, 0, text.length(), x, y - (paint.descent() + paint.ascent()) / 2, paint);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = event.getX();
                downY = event.getY();
                moving = nearest(downX, downY);
                if (moving == null) return false;
                originalX = moving.x;
                originalY = moving.y;
                dragPointer = event.getPointerId(0);
                dragging = false;
                getParent().requestDisallowInterceptTouchEvent(true);
                return true;
            case MotionEvent.ACTION_MOVE:
                int pointer = event.findPointerIndex(dragPointer);
                if (moving == null || pointer < 0) return false;
                float dx = event.getX(pointer) - downX;
                float dy = event.getY(pointer) - downY;
                if (Math.hypot(dx, dy) > slop) dragging = true;
                if (dragging) move(moving, limit(originalX + dx / getWidth()), limit(originalY + dy / getHeight()));
                return true;
            case MotionEvent.ACTION_POINTER_UP:
                if (event.getPointerId(event.getActionIndex()) != dragPointer) return moving != null;
                // The finger that started this drag was lifted.
            case MotionEvent.ACTION_UP:
                if (moving == null) return false;
                Marker finished = moving;
                moving = null;
                dragPointer = -1;
                if (dragging) {
                    if (endpointsOverlap(finished)) move(finished, originalX, originalY);
                    else moved.run();
                } else if (selected != null) {
                    performClick();
                    selected.accept(finished.item);
                }
                getParent().requestDisallowInterceptTouchEvent(false);
                return true;
            case MotionEvent.ACTION_CANCEL:
                if (moving == null) return false;
                if (dragging) move(moving, originalX, originalY);
                moving = null;
                dragPointer = -1;
                getParent().requestDisallowInterceptTouchEvent(false);
                return true;
            default: return moving != null;
        }
    }

    @Override public boolean performClick() { return super.performClick(); }

    private Marker nearest(float x, float y) {
        Marker nearest = null;
        double distance = Math.pow(34 * density, 2);
        for (Marker marker : markers()) {
            double candidate = Math.pow(x - marker.x * getWidth(), 2) + Math.pow(y - marker.y * getHeight(), 2);
            if (candidate <= distance) { nearest = marker; distance = candidate; }
        }
        if (nearest == null && profile.look != null) {
            Profiles.Look look = profile.look;
            double fromCenter = Math.hypot(x - look.x * getWidth(), y - look.y * getHeight());
            if (fromCenter <= look.radius * Math.min(getWidth(), getHeight())) {
                nearest = new Marker(look, look.x, look.y, "视角");
            }
        }
        return nearest;
    }

    private void move(Marker marker, float x, float y) {
        Object target = marker.item;
        if (target instanceof Profiles.Rule) { ((Profiles.Rule) target).x = x; ((Profiles.Rule) target).y = y; }
        else if (target instanceof Profiles.Dial) { ((Profiles.Dial) target).x = x; ((Profiles.Dial) target).y = y; }
        else if (target instanceof Profiles.Look) { ((Profiles.Look) target).x = x; ((Profiles.Look) target).y = y; }
        else if (target instanceof Profiles.WheelDrag) {
            Profiles.WheelDrag drag = (Profiles.WheelDrag) target;
            if (marker.secondEndpoint) { drag.endX = x; drag.endY = y; }
            else { drag.startX = x; drag.startY = y; }
        } else if (target instanceof Profiles.ZoomSlider) {
            Profiles.ZoomSlider zoom = (Profiles.ZoomSlider) target;
            if (marker.secondEndpoint) { zoom.lowX = x; zoom.lowY = y; }
            else { zoom.highX = x; zoom.highY = y; }
        }
        invalidate();
    }

    private boolean endpointsOverlap(Marker marker) {
        if (marker.item instanceof Profiles.WheelDrag) {
            Profiles.WheelDrag drag = (Profiles.WheelDrag) marker.item;
            return Math.hypot((drag.startX - drag.endX) * getWidth(), (drag.startY - drag.endY) * getHeight()) < 1;
        }
        if (marker.item instanceof Profiles.ZoomSlider) {
            Profiles.ZoomSlider zoom = (Profiles.ZoomSlider) marker.item;
            return Math.hypot((zoom.highX - zoom.lowX) * getWidth(), (zoom.highY - zoom.lowY) * getHeight()) < 1;
        }
        return false;
    }

    private static float limit(float value) { return Math.max(0, Math.min(1, value)); }

    private static final class Marker {
        final Object item;
        final float x;
        final float y;
        final String label;
        final boolean secondEndpoint;

        Marker(Object item, float x, float y, String label) {
            this(item, x, y, label, false);
        }

        Marker(Object item, float x, float y, String label, boolean secondEndpoint) {
            this.item = item;
            this.x = x;
            this.y = y;
            this.label = label;
            this.secondEndpoint = secondEndpoint;
        }
    }
}
