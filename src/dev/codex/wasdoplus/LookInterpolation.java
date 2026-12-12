package dev.codex.wasdoplus;

/** Splits measured movement over a short window, with extra smoothing during steady turns. */
final class LookInterpolation {
    static final long IDLE = Long.MAX_VALUE;
    private static final double ALIGNED_DIRECTION = .92;
    private static final int STEADY_RAMP_FRAMES = 4;

    private final int delayMs;
    private double dx;
    private double dy;
    private double pendingX;
    private double pendingY;
    private double laterX;
    private double laterY;
    private long pendingAt = IDLE;
    private long laterAt = IDLE;
    private long lastInputAt = Long.MIN_VALUE;
    private double directionX;
    private double directionY;
    private int alignedInputs;
    private long lastSampleAt = Long.MIN_VALUE;
    private long shortGapAt = Long.MIN_VALUE;
    private long clusterAt = Long.MIN_VALUE;
    private long spreadUntil = Long.MIN_VALUE;

    LookInterpolation(int delayMs) {
        if (delayMs <= 0) throw new IllegalArgumentException("Interpolation requires a positive frame delay");
        this.delayMs = delayMs;
    }

    void recordSampleTime(long sampleAt) {
        if (lastSampleAt != Long.MIN_VALUE && sampleAt < lastSampleAt) return;
        if (lastSampleAt != Long.MIN_VALUE) {
            long gap = sampleAt - lastSampleAt;
            if (gap <= delayMs / 2) {
                shortGapAt = sampleAt;
            } else if (gap >= delayMs * 3L / 2 && gap <= delayMs * 3L
                    && shortGapAt != Long.MIN_VALUE && sampleAt - shortGapAt <= delayMs * 3L) {
                // Confirm two short/long pairs before spreading regular reports over another frame.
                if (clusterAt != Long.MIN_VALUE && sampleAt - clusterAt <= delayMs * 6L) {
                    spreadUntil = deadline(sampleAt, delayMs * 6L);
                }
                clusterAt = sampleAt;
                shortGapAt = Long.MIN_VALUE;
            }
        }
        lastSampleAt = sampleAt;
    }

    void advance(double freshX, double freshY, long now) {
        advanceAdaptive(freshX, freshY, now, deadline(now, delayMs));
    }

    void advanceAdaptive(double freshX, double freshY, long now, long tailAt) {
        dx = 0;
        dy = 0;
        if (pendingAt != IDLE && now >= pendingAt) emitPending();
        if (pendingAt == IDLE && laterAt != IDLE) {
            // The second future frame becomes the next frame before accepting any new shares.
            pendingX = laterX;
            pendingY = laterY;
            pendingAt = laterAt;
            laterX = 0;
            laterY = 0;
            laterAt = IDLE;
            if (now >= pendingAt) emitPending();
        }
        if (!Double.isFinite(freshX) || !Double.isFinite(freshY) || (freshX == 0 && freshY == 0)) return;

        double distance = Math.hypot(freshX, freshY);
        if (!Double.isFinite(distance) || distance == 0) return;
        double newDirectionX = freshX / distance;
        double newDirectionY = freshY / distance;
        boolean recent = lastInputAt != Long.MIN_VALUE && now >= lastInputAt && now - lastInputAt <= 3L * delayMs;
        double alignment = directionX * newDirectionX + directionY * newDirectionY;
        boolean reversed = recent && alignment < 0;
        alignedInputs = recent && alignment >= ALIGNED_DIRECTION
                ? Math.min(2 + STEADY_RAMP_FRAMES, alignedInputs + 1) : 1;
        directionX = newDirectionX;
        directionY = newDirectionY;
        lastInputAt = now;

        if (reversed || tailAt <= now) {
            // Even a two-report flick can reverse. Settle the signed displacement
            // now instead of moving in the old direction for another frame.
            dx += pendingX + laterX + freshX;
            dy += pendingY + laterY + freshY;
            clearQueue();
            return;
        }

        double spread = now <= spreadUntil ? Math.max(0, alignedInputs - 2) / (double) STEADY_RAMP_FRAMES : 0;
        double immediateWeight = .5 - .25 * spread;
        double immediateX = freshX * immediateWeight;
        double immediateY = freshY * immediateWeight;
        dx += immediateX;
        dy += immediateY;
        double pendingPartX = spread == 0 ? freshX - immediateX : freshX * .5;
        double pendingPartY = spread == 0 ? freshY - immediateY : freshY * .5;
        pendingX += pendingPartX;
        pendingY += pendingPartY;
        pendingAt = pendingX == 0 && pendingY == 0 ? IDLE : Math.min(pendingAt, tailAt);
        if (spread != 0) {
            laterX += freshX - immediateX - pendingPartX;
            laterY += freshY - immediateY - pendingPartY;
            laterAt = laterX == 0 && laterY == 0 ? IDLE : Math.min(laterAt, deadline(now, 2L * delayMs));
        }
    }

    double dx() { return dx; }
    double dy() { return dy; }
    long nextFrameAt() { return Math.min(pendingAt, laterAt); }

    void clear() {
        dx = 0;
        dy = 0;
        clearQueue();
        lastInputAt = Long.MIN_VALUE;
        directionX = 0;
        directionY = 0;
        alignedInputs = 0;
        lastSampleAt = Long.MIN_VALUE;
        shortGapAt = Long.MIN_VALUE;
        clusterAt = Long.MIN_VALUE;
        spreadUntil = Long.MIN_VALUE;
    }

    private void clearQueue() {
        pendingX = 0;
        pendingY = 0;
        laterX = 0;
        laterY = 0;
        pendingAt = IDLE;
        laterAt = IDLE;
    }

    private void emitPending() {
        dx += pendingX;
        dy += pendingY;
        pendingX = 0;
        pendingY = 0;
        pendingAt = IDLE;
    }

    private static long deadline(long now, long delay) {
        return now >= IDLE - delay ? IDLE - 1 : now + delay;
    }
}
