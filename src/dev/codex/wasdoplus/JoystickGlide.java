package dev.codex.wasdoplus;

/**
 * Moves a joystick finger toward its target in short steps.
 * Some games treat a one-frame jump away from the contact point as a new stick origin.
 * The first long move therefore waits one step so the down point is its own sample.
 */
final class JoystickGlide {
    static final float STEP_PX = 36f;
    static final long STEP_MS = 8;
    static final long SETTLE_MS = 9;
    static final float APPROACH_PX = 0.5f;

    private JoystickGlide() {}

    static final class Step {
        final float x;
        final float y;
        /** When to sample again. Zero means the finger is on the target. */
        final long followAt;
        final boolean moved;

        Step(float x, float y, long followAt, boolean moved) {
            this.x = x;
            this.y = y;
            this.followAt = followAt;
            this.moved = moved;
        }
    }

    static Step advance(float x, float y, float targetX, float targetY, long now, boolean holdContactPoint) {
        float dx = targetX - x;
        float dy = targetY - y;
        if (dx == 0f && dy == 0f) return new Step(x, y, 0, false);
        double distance = Math.hypot(dx, dy);
        if (!Double.isFinite(distance) || distance == 0d) return new Step(x, y, 0, false);
        if (holdContactPoint && distance > STEP_PX) return new Step(x, y, now + STEP_MS, false);
        if (distance <= APPROACH_PX) return new Step(targetX, targetY, 0, true);
        // Android can keep a predicted coordinate when the last sample is large and then repeats.
        // Finish a short move just short of the target, then place the exact point one settle later.
        if (distance <= STEP_PX + APPROACH_PX) {
            double approach = Math.min(APPROACH_PX, distance / 2d) / distance;
            return new Step((float) (targetX - dx * approach), (float) (targetY - dy * approach),
                    now + SETTLE_MS, true);
        }
        double scale = STEP_PX / distance;
        return new Step((float) (x + dx * scale), (float) (y + dy * scale), now + STEP_MS, true);
    }
}
