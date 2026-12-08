package dev.codex.wasdoplus;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Runs configured wheel notches as timed drags on a contact reserved for the wheel. */
final class WheelDragMotion {
    static final long IDLE = -1;
    private static final int CONTACT_ID = -2;
    private static final int MAX_PENDING = 16;
    private static final long FRAME_MS = 8;
    private static final long BETWEEN_DRAGS_MS = 16;
    private static final long SCROLL_ACCUMULATION_MS = 250;
    private static final double NOTCH_EPSILON = 0.00001;

    static final class Drag {
        final boolean up;
        final float startX;
        final float startY;
        final float endX;
        final float endY;
        final long durationMs;

        Drag(boolean up, float startX, float startY, float endX, float endY, long durationMs) {
            this.up = up;
            this.startX = startX;
            this.startY = startY;
            this.endX = endX;
            this.endY = endY;
            this.durationMs = durationMs;
        }
    }

    private final InputEngine.Sink sink;
    private final ArrayDeque<Drag> pending = new ArrayDeque<>();
    private List<Drag> rules = Collections.emptyList();
    private Drag active;
    private double fraction;
    private long lastScrollAt = IDLE;
    private long startedAt;
    private long nextFrameAt = IDLE;

    WheelDragMotion(InputEngine.Sink sink) {
        this.sink = sink;
    }

    void configure(List<Drag> value) {
        cancel();
        rules = new ArrayList<>(value);
    }

    void scroll(float amount, long eventTime, long now) {
        scroll(amount, eventTime, now, rules);
    }

    void scroll(float amount, long eventTime, long now, List<Drag> activeRules) {
        if (!Float.isFinite(amount) || amount == 0 || activeRules.isEmpty()) return;
        if (lastScrollAt == IDLE || eventTime < lastScrollAt
                || eventTime - lastScrollAt > SCROLL_ACCUMULATION_MS
                || (fraction > 0 && amount < 0) || (fraction < 0 && amount > 0)) fraction = 0;
        lastScrollAt = eventTime;
        double delta = fraction + amount;
        double whole = Math.floor(Math.abs(delta) + NOTCH_EPSILON);
        fraction = Math.copySign(Math.max(0, Math.abs(delta) - whole), delta);
        int steps = (int) Math.min(MAX_PENDING, whole);
        for (int i = 0; i < steps && pending.size() < MAX_PENDING; i++) {
            for (Drag rule : activeRules) {
                if (pending.size() == MAX_PENDING) break;
                if (rule.up == (delta > 0)) pending.addLast(rule);
            }
        }
        if (nextFrameAt == IDLE && !pending.isEmpty()) nextFrameAt = now;
    }

    long nextFrameAt() { return nextFrameAt; }

    void frame(long now) {
        if (nextFrameAt == IDLE || now < nextFrameAt) return;
        if (active == null) {
            active = pending.removeFirst();
            startedAt = now;
            sink.touchDown(CONTACT_ID, active.startX, active.startY);
            nextFrameAt = now + FRAME_MS;
            return;
        }
        long elapsed = now - startedAt;
        float progress = Math.min(1f, (float) elapsed / active.durationMs);
        sink.touchMove(CONTACT_ID, active.startX + (active.endX - active.startX) * progress,
                active.startY + (active.endY - active.startY) * progress);
        if (elapsed >= active.durationMs) {
            sink.touchUp(CONTACT_ID);
            active = null;
            nextFrameAt = pending.isEmpty() ? IDLE : now + BETWEEN_DRAGS_MS;
        } else {
            nextFrameAt = Math.min(startedAt + active.durationMs, now + FRAME_MS);
        }
    }

    void cancel() {
        pending.clear();
        if (active != null) sink.touchUp(CONTACT_ID);
        active = null;
        lastScrollAt = IDLE;
        fraction = 0;
        nextFrameAt = IDLE;
    }
}
