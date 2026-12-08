package dev.codex.wasdoplus;

/** Converts relative mouse movement into bounded drags that can restart at their anchor. */
final class MouseLookMotion {
    enum Policy { ORDINARY_LOOK, HELD_DRAG }

    static final long NO_INPUT_TIME = -1;
    private static final double MIN_STEP = 0.001;
    private static final double MIN_RESTART_TRAVEL = 1;
    private static final long INITIAL_CONTACT_PROTECTION_MS = 16;
    private static final long MAX_DIRECTION_GAP_MS = 24;
    private static final double DIRECTION_COSINE = Math.sqrt(3) / 2;
    private static final double PREDICTIVE_MARGIN_RATIO = 0.15;
    private static final double MAX_PREDICTIVE_RESERVE = 2;

    private final int contactId;
    private final float anchorX;
    private final float anchorY;
    private final Policy policy;
    private double x;
    private double y;
    private double remainingX;
    private double remainingY;
    private long contactStartedAt = NO_INPUT_TIME;
    private long previousInputAt = NO_INPUT_TIME;
    private double previousDirectionX;
    private double previousDirectionY;
    private int directionCount;

    MouseLookMotion(int contactId, float anchorX, float anchorY) {
        this(contactId, anchorX, anchorY, Policy.HELD_DRAG);
    }

    MouseLookMotion(int contactId, float anchorX, float anchorY, Policy policy) {
        this.contactId = contactId;
        this.anchorX = anchorX;
        this.anchorY = anchorY;
        this.policy = policy;
        x = anchorX;
        y = anchorY;
    }

    void move(InputEngine.Sink sink, double dx, double dy, float radius, float maxX, float maxY) {
        move(sink, dx, dy, radius, maxX, maxY, NO_INPUT_TIME, NO_INPUT_TIME, 0, 0);
    }

    void move(InputEngine.Sink sink, double dx, double dy, float radius, float maxX, float maxY,
            long frameTimeMs, long inputTimeMs, double inputDx, double inputDy) {
        remainingX = 0;
        remainingY = 0;
        if (contactStartedAt == NO_INPUT_TIME) contactStartedAt = frameTimeMs;
        double inputDistance = Math.hypot(inputDx, inputDy);
        boolean followsRecentInput = policy == Policy.ORDINARY_LOOK
                && recordDirection(inputTimeMs, inputDx, inputDy, inputDistance)
                && frameTimeMs - inputTimeMs <= MAX_DIRECTION_GAP_MS;
        double centerX = clamp(anchorX, maxX);
        double centerY = clamp(anchorY, maxY);
        x = clamp(x, maxX);
        y = clamp(y, maxY);
        // A restart on the edge cannot gain travel in the outward direction. Preserve any room
        // left on that axis, and still apply movement parallel to the edge.
        dx = availableAxisDelta(x, centerX, dx, maxX);
        dy = availableAxisDelta(y, centerY, dy, maxY);
        double remaining = Math.hypot(dx, dy);
        if (!Double.isFinite(remaining) || remaining < MIN_STEP) return;
        double directionX = dx / remaining;
        double directionY = dy / remaining;
        double anchorTravel = Math.min(radius,
                screenTravel(centerX, centerY, directionX, directionY, maxX, maxY));
        boolean canPredict = followsRecentInput && frameTimeMs != NO_INPUT_TIME
                && frameTimeMs - contactStartedAt >= INITIAL_CONTACT_PROTECTION_MS
                && inputDistance <= anchorTravel && remaining <= anchorTravel
                && directionX * previousDirectionX + directionY * previousDirectionY > DIRECTION_COSINE;

        for (boolean restarted = false; ; restarted = true) {
            double room = Math.min(screenTravel(x, y, directionX, directionY, maxX, maxY),
                    circleTravel(x - centerX, y - centerY, directionX, directionY, radius));
            double reserve = canPredict && !restarted ? predictedReserve(remaining, room, anchorTravel) : 0;
            double step = Math.min(remaining, Math.max(0, room - reserve));
            if (step >= MIN_STEP) {
                double nextX = clamp(x + directionX * step, maxX);
                double nextY = clamp(y + directionY * step, maxY);
                boolean moved = policy == Policy.ORDINARY_LOOK
                        ? (float) nextX != (float) x || (float) nextY != (float) y
                        : Math.round(nextX) != Math.round(x) || Math.round(nextY) != Math.round(y);
                if (moved) {
                    sink.touchMove(contactId, (float) nextX, (float) nextY);
                }
                x = nextX;
                y = nextY;
                remaining -= step;
            }
            if (remaining < MIN_STEP || anchorTravel < MIN_RESTART_TRAVEL) return;
            if (restarted) break;

            // Keep the unconsumed portion for the next stroke after a predicted boundary.
            if (!restart(sink, centerX, centerY, frameTimeMs) || reserve > 0) break;
        }
        remainingX = directionX * remaining;
        remainingY = directionY * remaining;
    }

    double remainingX() { return remainingX; }

    double remainingY() { return remainingY; }

    private static double predictedReserve(double distance, double room, double anchorTravel) {
        // Use directional travel when the screen clips the configured circle.
        double margin = anchorTravel * PREDICTIVE_MARGIN_RATIO;
        if (anchorTravel - room < MIN_RESTART_TRAVEL || margin < MIN_RESTART_TRAVEL
                || room - distance >= margin) return 0;
        return Math.min(MAX_PREDICTIVE_RESERVE, margin);
    }

    private boolean recordDirection(long inputTimeMs, double dx, double dy, double distance) {
        if (inputTimeMs == NO_INPUT_TIME || inputTimeMs == previousInputAt) return false;
        if (!Double.isFinite(distance) || distance < MIN_STEP) {
            clearDirection();
            return false;
        }
        double directionX = dx / distance;
        double directionY = dy / distance;
        long gap = inputTimeMs - previousInputAt;
        boolean similar = directionX * previousDirectionX + directionY * previousDirectionY > DIRECTION_COSINE;
        directionCount = previousInputAt != NO_INPUT_TIME && gap > 0 && gap <= MAX_DIRECTION_GAP_MS && similar
                ? Math.min(3, directionCount + 1) : 1;
        previousInputAt = inputTimeMs;
        previousDirectionX = directionX;
        previousDirectionY = directionY;
        return directionCount == 3;
    }

    private boolean restart(InputEngine.Sink sink, double centerX, double centerY, long frameTimeMs) {
        x = centerX;
        y = centerY;
        contactStartedAt = frameTimeMs;
        clearDirection();
        return sink.restartTouch(contactId, (float) x, (float) y);
    }

    private void clearDirection() {
        previousInputAt = NO_INPUT_TIME;
        directionCount = 0;
    }

    private static double availableAxisDelta(double position, double center, double delta, float maximum) {
        if (center < MIN_STEP && delta < 0) return Math.max(delta, -position);
        if (maximum - center < MIN_STEP && delta > 0) return Math.min(delta, maximum - position);
        return delta;
    }

    private static double screenTravel(double x, double y, double dx, double dy, float maxX, float maxY) {
        return Math.min(axisTravel(x, dx, maxX), axisTravel(y, dy, maxY));
    }

    private static double axisTravel(double position, double direction, float maximum) {
        if (direction > 0) return (maximum - position) / direction;
        if (direction < 0) return position / -direction;
        return Double.POSITIVE_INFINITY;
    }

    private static double circleTravel(double x, double y, double dx, double dy, float radius) {
        double projection = x * dx + y * dy;
        double squared = projection * projection + (double) radius * radius - x * x - y * y;
        return Math.max(0, Math.sqrt(Math.max(0, squared)) - projection);
    }

    private static double clamp(double coordinate, float maximum) {
        return Math.max(0, Math.min(maximum, coordinate));
    }
}
