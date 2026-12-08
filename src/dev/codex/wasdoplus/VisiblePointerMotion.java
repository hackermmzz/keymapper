package dev.codex.wasdoplus;

import java.util.Collections;
import java.util.List;

/** Positions the drawn mouse pointer and translates its primary button into one touch contact. */
final class VisiblePointerMotion {
    private static final int CONTACT_ID = -4;
    private static final float SWIPE_SCREEN_FRACTION = .16f;
    private static final float MIN_SWIPE_PX = 40;
    private static final long SWIPE_DURATION_MS = 130;

    private final InputEngine.Sink sink;
    private int width = 1;
    private int height = 1;
    private double x;
    private double y;
    private boolean pressed;

    VisiblePointerMotion(InputEngine.Sink sink) {
        this.sink = sink;
    }

    void center(int width, int height) {
        cancel();
        this.width = Math.max(1, width);
        this.height = Math.max(1, height);
        x = clamp(this.width / 2.0, 0, this.width - 1);
        y = clamp(this.height / 2.0, 0, this.height - 1);
    }

    float x() { return (float) x; }
    float y() { return (float) y; }
    boolean isPressed() { return pressed; }

    boolean move(double dx, double dy) {
        if (!Double.isFinite(dx) || !Double.isFinite(dy)) return false;
        float previousX = x();
        float previousY = y();
        x = clamp(x + dx, 0, width - 1);
        y = clamp(y + dy, 0, height - 1);
        if (previousX == x() && previousY == y()) return false;
        if (pressed) sink.touchMove(CONTACT_ID, x(), y());
        return true;
    }

    void press() {
        if (pressed) return;
        pressed = true;
        sink.touchDown(CONTACT_ID, x(), y());
    }

    void release() {
        if (!pressed) return;
        pressed = false;
        sink.touchUp(CONTACT_ID);
    }

    void cancel() { release(); }

    List<WheelDragMotion.Drag> swipeRules() {
        return swipeRules(0, 0, 0, 0);
    }

    List<WheelDragMotion.Drag> swipeRules(int left, int top, int right, int bottom) {
        int shortSide = Math.min(width, height);
        int edge = Math.min(24, Math.min((shortSide - 1) / 2, Math.round(shortSide * .025f)));
        int minX = Math.max(edge, left);
        int maxX = width - 1 - Math.max(edge, right);
        int minY = Math.max(edge, top);
        int maxY = height - 1 - Math.max(edge, bottom);
        if (maxX < minX || maxY <= minY) return Collections.emptyList();

        float available = maxY - minY;
        float minimum = Math.min(MIN_SWIPE_PX, available);
        float distance = Math.min(available, Math.max(minimum, shortSide * SWIPE_SCREEN_FRACTION));
        float touchX = (float) clamp(x, minX, maxX);
        float downStart = (float) clamp(y, minY, maxY - minimum);
        float upStart = (float) clamp(y, minY + minimum, maxY);
        return List.of(
                new WheelDragMotion.Drag(true, touchX, downStart,
                        touchX, Math.min(maxY, downStart + distance), SWIPE_DURATION_MS),
                new WheelDragMotion.Drag(false, touchX, upStart,
                        touchX, Math.max(minY, upStart - distance), SWIPE_DURATION_MS));
    }

    private static double clamp(double value, double minimum, double maximum) {
        return Math.max(minimum, Math.min(maximum, value));
    }
}
