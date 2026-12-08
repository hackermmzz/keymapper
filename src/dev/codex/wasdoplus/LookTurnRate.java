package dev.codex.wasdoplus;

/** Limits measured mouse displacement to the calibrated distance per look frame. */
final class LookTurnRate {
    private final int frameMs;
    private final int maxBacklogMs;
    private double pendingX;
    private double pendingY;
    private double dx;
    private double dy;
    private long earliestFrameAt = Long.MIN_VALUE;
    private long expiresAt = LookInterpolation.IDLE;
    private long nextFrameAt = LookInterpolation.IDLE;

    LookTurnRate(int frameMs, int maxBacklogMs) {
        if (frameMs <= 0 || maxBacklogMs < frameMs) {
            throw new IllegalArgumentException("The backlog must allow at least one look frame");
        }
        this.frameMs = frameMs;
        this.maxBacklogMs = maxBacklogMs;
    }

    void advance(double freshX, double freshY, double carryX, double carryY, long now,
            double pixelsPerSecond) {
        dx = 0;
        dy = 0;
        double frameDistance = pixelsPerSecond * (frameMs / 1000.0);
        double maxDistance = pixelsPerSecond * (maxBacklogMs / 1000.0);
        if (!Double.isFinite(frameDistance) || !Double.isFinite(maxDistance) || frameDistance <= 0) {
            clear();
            return;
        }

        if (expiresAt != LookInterpolation.IDLE && now > expiresAt) {
            pendingX = 0;
            pendingY = 0;
            nextFrameAt = LookInterpolation.IDLE;
            carryX = 0;
            carryY = 0;
        }
        double freshDistance = Math.hypot(freshX, freshY);
        if (Double.isFinite(freshDistance) && freshDistance > 0) {
            discardOpposingProjection(freshX / freshDistance, freshY / freshDistance);
            pendingX += freshX;
            pendingY += freshY;
            expiresAt = deadline(now, maxBacklogMs);
        }
        if (Double.isFinite(carryX) && Double.isFinite(carryY) && (carryX != 0 || carryY != 0)) {
            pendingX += carryX;
            pendingY += carryY;
            if (expiresAt == LookInterpolation.IDLE) expiresAt = deadline(now, maxBacklogMs);
        }

        double distance = Math.hypot(pendingX, pendingY);
        if (!Double.isFinite(distance) || distance == 0) {
            pendingX = 0;
            pendingY = 0;
            nextFrameAt = LookInterpolation.IDLE;
            return;
        }
        if (distance > maxDistance) {
            pendingX *= maxDistance / distance;
            pendingY *= maxDistance / distance;
            distance = maxDistance;
        }
        if (now < earliestFrameAt) {
            nextFrameAt = earliestFrameAt;
            return;
        }

        if (distance <= frameDistance) {
            dx = pendingX;
            dy = pendingY;
            pendingX = 0;
            pendingY = 0;
        } else {
            double fraction = frameDistance / distance;
            dx = pendingX * fraction;
            dy = pendingY * fraction;
            pendingX -= dx;
            pendingY -= dy;
        }
        // Restart the gate from this delivery time. A late callback earns no extra movement.
        earliestFrameAt = deadline(now, frameMs);
        nextFrameAt = pendingX == 0 && pendingY == 0 ? LookInterpolation.IDLE : earliestFrameAt;
    }

    double dx() { return dx; }
    double dy() { return dy; }
    long nextFrameAt() { return nextFrameAt; }

    void clear() {
        dx = 0;
        dy = 0;
        pendingX = 0;
        pendingY = 0;
        earliestFrameAt = Long.MIN_VALUE;
        expiresAt = LookInterpolation.IDLE;
        nextFrameAt = LookInterpolation.IDLE;
    }

    private void discardOpposingProjection(double directionX, double directionY) {
        double projection = pendingX * directionX + pendingY * directionY;
        if (projection >= 0) return;
        pendingX -= projection * directionX;
        pendingY -= projection * directionY;
    }

    private static long deadline(long now, int delay) {
        return now >= LookInterpolation.IDLE - delay ? LookInterpolation.IDLE - 1 : now + delay;
    }
}
