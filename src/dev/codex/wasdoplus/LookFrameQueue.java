package dev.codex.wasdoplus;

/** Coalesces captured mouse samples until the touch dispatcher can take another frame. */
final class LookFrameQueue {
    enum Mode { DIRECT, AUTO, SMOOTH, CUSTOM }

    private static final int FAST_FRAME_MS = 4;
    private static final int FRAME_MS = 8;
    private static final int MAX_AGE_MS = 48;
    private static final long NONE = MouseLookMotion.NO_INPUT_TIME;
    private final LookInterpolation interpolation = new LookInterpolation(FRAME_MS);
    private final LookTurnRate rate = new LookTurnRate(FRAME_MS, MAX_AGE_MS);

    // One bucket per millisecond, including both endpoints. A slow Binder call must
    // not let new reports keep an arbitrarily old batch alive. No per-report objects.
    private final long[] times = new long[MAX_AGE_MS + 1];
    private final double[] xs = new double[times.length];
    private final double[] ys = new double[times.length];
    private int head;
    private int count;
    private long lastSampleAt = NONE;
    private long earliestFrameAt;
    private long lastProcessedAt = NONE;
    private double carryX;
    private double carryY;
    private Mode mode = Mode.AUTO;

    // Current frame, read synchronously by the touch collector.
    private double inputX;
    private double inputY;
    private long inputAt = NONE;
    private double dx;
    private double dy;

    void reset(Mode mode) {
        this.mode = mode;
        clear();
    }

    void clear() {
        head = count = 0;
        earliestFrameAt = 0;
        lastSampleAt = lastProcessedAt = inputAt = NONE;
        carryX = carryY = inputX = inputY = dx = dy = 0;
        interpolation.clear();
        rate.clear();
    }

    boolean offer(double x, double y, long sampleAt, long now) {
        if (!Double.isFinite(x) || !Double.isFinite(y) || (x == 0 && y == 0)) return false;
        sampleAt = Math.min(sampleAt, now);
        if (sampleAt < 0 || now - sampleAt > MAX_AGE_MS || sampleAt < lastSampleAt) return false;
        discardExpired(now);
        if (count > 0 && sampleAt == lastSampleAt) {
            int tail = (head + count - 1) % times.length;
            xs[tail] += x;
            ys[tail] += y;
        } else {
            int tail = (head + count++) % times.length;
            times[tail] = sampleAt;
            xs[tail] = x;
            ys[tail] = y;
        }
        lastSampleAt = sampleAt;
        return true;
    }

    private void discardExpired(long now) {
        while (count > 0 && now - times[head] > MAX_AGE_MS) {
            head = (head + 1) % times.length;
            count--;
        }
    }

    long nextFrameAt() {
        if (count > 0 || carryX != 0 || carryY != 0) return earliestFrameAt;
        long due = mode == Mode.CUSTOM ? rate.nextFrameAt() : interpolation.nextFrameAt();
        return Math.max(earliestFrameAt, due);
    }

    boolean advance(long now, double pixelsPerSecond) {
        if (now < nextFrameAt()) return false;
        if (now - lastSampleAt > MAX_AGE_MS) {
            clear();
            return false;
        }
        discardExpired(now);
        // Continuous input can keep the sample queue fresh during a Binder stall.
        // The previous stroke and any interpolation or rate backlog age independently.
        if (lastProcessedAt != NONE && now - lastProcessedAt > MAX_AGE_MS) {
            carryX = carryY = 0;
            interpolation.clear();
            rate.clear();
            lastProcessedAt = NONE;
        }
        inputX = inputY = 0;
        inputAt = NONE;
        long firstAt = count > 0 ? times[head] : NONE;
        while (count > 0) {
            inputAt = times[head];
            if (mode == Mode.SMOOTH) interpolation.recordSampleTime(inputAt);
            inputX += xs[head];
            inputY += ys[head];
            head = (head + 1) % times.length;
            count--;
        }
        // An edge restart can leave motion perpendicular to a new direction.
        // Keep that component, cancelling only the opposing part.
        double length = Math.hypot(inputX, inputY);
        if (length > 0) {
            double ux = inputX / length, uy = inputY / length;
            double projection = carryX * ux + carryY * uy;
            if (projection < 0) {
                carryX -= projection * ux;
                carryY -= projection * uy;
            }
        }
        if (mode == Mode.CUSTOM) {
            rate.advance(inputX, inputY, carryX, carryY, now, pixelsPerSecond);
            dx = rate.dx();
            dy = rate.dy();
        } else if (mode == Mode.DIRECT) {
            dx = inputX + carryX;
            dy = inputY + carryY;
        } else {
            if (mode == Mode.AUTO) {
                // Regular reports already provide enough points. Only bridge a
                // slow delivery interval, and count time already spent waiting.
                // Measure the gap before the first sample, not across a batch
                // of regular reports that accumulated while dispatch was busy.
                long gap = firstAt - lastProcessedAt;
                boolean slow = lastProcessedAt != NONE && gap >= FRAME_MS * 3 / 2 && gap <= 3 * FRAME_MS;
                interpolation.advanceAdaptive(inputX, inputY, now, slow ? firstAt + FRAME_MS : now);
            } else {
                interpolation.advance(inputX, inputY, now);
            }
            dx = interpolation.dx() + carryX;
            dy = interpolation.dy() + carryY;
        }
        if (inputAt != NONE) lastProcessedAt = inputAt;
        carryX = carryY = 0;
        if (dx == 0 && dy == 0) return false;
        int interval = mode == Mode.AUTO || mode == Mode.DIRECT ? FAST_FRAME_MS : FRAME_MS;
        earliestFrameAt = Math.min(now + interval, interpolation.nextFrameAt());
        return true;
    }

    void carry(double x, double y) {
        carryX = x;
        carryY = y;
        // Let a rebased stroke continue on the next available touch batch.
        if (mode != Mode.CUSTOM && (x != 0 || y != 0)) earliestFrameAt = 0;
    }

    double dx() { return dx; }
    double dy() { return dy; }
    double inputX() { return inputX; }
    double inputY() { return inputY; }
    long inputAt() { return inputAt; }
}
