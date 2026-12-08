package dev.codex.wasdoplus;

/** Drives a modeled slider thumb with one touch contact per burst of wheel input. */
final class ZoomSliderMotion {
    static final long IDLE = -1;
    private static final int CONTACT_ID = -3;
    private static final long FRAME_MS = 8;
    private static final long MOVE_DURATION_MS = 64;
    private static final long QUIET_RELEASE_MS = 128;
    private static final long SCROLL_ACCUMULATION_MS = 250;
    private static final double NOTCH_EPSILON = 0.00001;

    private final InputEngine.Sink sink;
    private boolean configured;
    private float lowX;
    private float lowY;
    private float highX;
    private float highY;
    private int steps = 10;
    private double startingPosition = 1;
    private double position = 1;
    private double target = 1;
    private double segmentOrigin;
    private double fraction;
    private boolean held;
    private long lastScrollAt = IDLE;
    private long nextFrameAt = IDLE;
    private long segmentStartedAt;
    private long lastMoveAt;
    private long releaseAt;

    ZoomSliderMotion(InputEngine.Sink sink) {
        this.sink = sink;
    }

    void configure(float lowX, float lowY, float highX, float highY, int steps, int startPercent) {
        this.steps = Math.max(2, Math.min(30, steps));
        startingPosition = clamp(startPercent / 100.0);
        calibrate();
        setEndpoints(lowX, lowY, highX, highY);
    }

    void resize(float lowX, float lowY, float highX, float highY) {
        cancel();
        setEndpoints(lowX, lowY, highX, highY);
    }

    void calibrate() {
        cancel();
        position = startingPosition;
        target = position;
    }

    double position() { return position; }

    boolean ownsContact() { return nextFrameAt != IDLE; }

    long nextFrameAt() { return nextFrameAt; }

    /**
     * Returns true only when one or more complete notches change where the thumb should move.
     * The actual position is retained until frame() submits a touch move.
     */
    boolean scroll(float amount, long eventTime, long now) {
        if (!configured || !Float.isFinite(amount) || amount == 0) return false;
        if (lastScrollAt == IDLE || eventTime < lastScrollAt
                || eventTime - lastScrollAt > SCROLL_ACCUMULATION_MS
                || (fraction > 0 && amount < 0) || (fraction < 0 && amount > 0)) fraction = 0;
        lastScrollAt = eventTime;
        double delta = fraction + amount;
        double whole = Math.floor(Math.abs(delta) + NOTCH_EPSILON);
        fraction = Math.copySign(Math.max(0, Math.abs(delta) - whole), delta);
        if (whole == 0) return false;
        double newTarget = clamp(target + Math.copySign(Math.min(steps, whole) / steps, delta));
        if (closeTo(target, newTarget)) return false;

        boolean wasMoving = !closeTo(position, target);
        target = newTarget;
        releaseAt = now + QUIET_RELEASE_MS;
        if (!held) {
            nextFrameAt = closeTo(position, target) ? IDLE : now;
        } else if (closeTo(position, target)) {
            nextFrameAt = releaseAt;
        } else {
            // Rebase at the last submitted position without delaying an already scheduled move.
            segmentOrigin = position;
            segmentStartedAt = wasMoving ? Math.max(segmentStartedAt, lastMoveAt) : now;
            if (!wasMoving) nextFrameAt = now + FRAME_MS;
        }
        return true;
    }

    void frame(long now) {
        if (nextFrameAt == IDLE || now < nextFrameAt) return;
        if (!held) {
            sink.touchDown(CONTACT_ID, x(position), y(position));
            held = true;
            segmentOrigin = position;
            segmentStartedAt = now;
            lastMoveAt = now;
            nextFrameAt = now + FRAME_MS;
            return;
        }
        if (!closeTo(position, target)) {
            long end = segmentStartedAt + MOVE_DURATION_MS;
            double progress = Math.min(1, (double) (now - segmentStartedAt) / MOVE_DURATION_MS);
            double movedTo = now >= end ? target : segmentOrigin + (target - segmentOrigin) * progress;
            sink.touchMove(CONTACT_ID, x(movedTo), y(movedTo));
            position = movedTo;
            lastMoveAt = now;
            if (now < end) {
                nextFrameAt = Math.min(end, now + FRAME_MS);
                return;
            }
        }
        if (now < releaseAt) nextFrameAt = releaseAt;
        else release();
    }

    void cancel() {
        release();
        target = position;
        fraction = 0;
        lastScrollAt = IDLE;
    }

    private void release() {
        if (held) sink.touchUp(CONTACT_ID);
        held = false;
        nextFrameAt = IDLE;
    }

    private void setEndpoints(float lowX, float lowY, float highX, float highY) {
        this.lowX = lowX;
        this.lowY = lowY;
        this.highX = highX;
        this.highY = highY;
        configured = Float.isFinite(lowX) && Float.isFinite(lowY)
                && Float.isFinite(highX) && Float.isFinite(highY)
                && (Math.round(lowX) != Math.round(highX) || Math.round(lowY) != Math.round(highY));
    }

    private float x(double value) { return (float) (lowX + ((double) highX - lowX) * value); }
    private float y(double value) { return (float) (lowY + ((double) highY - lowY) * value); }
    private static double clamp(double value) { return Math.max(0, Math.min(1, value)); }
    private static boolean closeTo(double a, double b) { return Math.abs(a - b) < NOTCH_EPSILON; }
}
