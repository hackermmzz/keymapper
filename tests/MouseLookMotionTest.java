package dev.codex.wasdoplus;

public final class MouseLookMotionTest {
    private static final int CONTACT = 1;
    private static final float RADIUS = 20;

    public static void main(String[] args) {
        predictsBoundaryAfterThreeAlignedInputs();
        keepsTheWholeInputWhenAlreadyInTheReserve();
        protectsAnInitialContact();
        requiresRecentFreshInputAndRejectsReversals();
        clipsAtTheHardEdgeWithoutDirectionalHistory();
        advancesThroughAnOversizedMove();
        emitsSubpixelLookMovesAtTheInputCadence();
        respectsSmallOrScreenClippedRegions();
        keepsHeldDragOnTheKeyAnchor();
        System.out.println("MouseLookMotion: 9 regression cases passed");
    }

    private static void predictsBoundaryAfterThreeAlignedInputs() {
        Rig rig = new Rig(50, 50);
        rig.sample(100, 5, 0);
        rig.sample(108, 6, 0);
        rig.sample(116, 8, 0);

        check(rig.ups == 1 && rig.moves == 3 && rig.liftX == 68 && rig.x == 50,
                "Predicted rebase should use the old stroke up to the two-pixel reserve");
        check(rig.motion.remainingX() == 1, "Predicted rebase should defer only the unconsumed portion");
        rig.replay(124);
        check(rig.x == 51 && rig.ups == 1 && rig.travel == 19 && rig.motion.remainingX() == 0,
                "The deferred frame should move forward from the new anchor once");

        Rig fits = new Rig(50, 50);
        fits.sample(100, 5, 0);
        fits.sample(108, 6, 0);
        fits.sample(116, 6.5, 0);
        check(fits.ups == 0 && fits.x == 67.5 && fits.motion.remainingX() == 0,
                "A forecast alone should not rebase before movement exceeds the reserve threshold");
    }

    private static void keepsTheWholeInputWhenAlreadyInTheReserve() {
        Rig rig = new Rig(50, 50);
        rig.sample(100, 17, 0);
        rig.sample(104, 2, 0);
        rig.sample(116, 1, 0);
        check(rig.ups == 1 && rig.liftX == 69 && rig.moves == 2 && rig.motion.remainingX() == 1,
                "A stroke already within the reserve should retain the whole new displacement");
    }

    private static void protectsAnInitialContact() {
        Rig rig = new Rig(50, 50);
        rig.sample(100, 5, 0);
        rig.sample(104, 6, 0);
        rig.sample(108, 8, 0);
        check(rig.x == 69 && rig.ups == 0, "A recent down should get an uninterrupted first move");

        rig.movesAfterRestart = false;
        rig.sample(112, 5, 0);
        check(rig.ups == 1 && rig.liftX == 70 && rig.motion.remainingX() == 4,
                "Protection should deliver movement to the boundary before keeping only the overshoot");
    }

    private static void requiresRecentFreshInputAndRejectsReversals() {
        Rig delayed = new Rig(50, 50);
        delayed.sample(100, 5, 0);
        delayed.sample(108, 6, 0);
        delayed.sample(144, 8, 0);
        check(delayed.x == 69 && delayed.ups == 0, "A long gap should invalidate predictive input history");

        Rig replayed = new Rig(50, 50);
        replayed.sample(100, 5, 0);
        replayed.sample(108, 6, 0);
        replayed.move(116, 8, 0, MouseLookMotion.NO_INPUT_TIME, 0, 0);
        check(replayed.x == 69 && replayed.ups == 0, "Deferred motion should never count as a fresh sample");

        Rig reversed = new Rig(50, 50);
        reversed.sample(100, 8, 0);
        reversed.sample(108, 8, 0);
        reversed.sample(116, -34, 0);
        reversed.sample(124, -1, 0);
        check(reversed.x == 31 && reversed.ups == 0,
                "A reversal should be applied on the current stroke and reset prediction");
    }

    private static void clipsAtTheHardEdgeWithoutDirectionalHistory() {
        Rig rig = new Rig(50, 50);
        rig.movesAfterRestart = false;
        rig.sample(100, 13, 0);
        rig.sample(120, 12, 0);
        check(rig.liftX == 70 && rig.x == 50 && rig.ups == 1 && rig.motion.remainingX() == 5,
                "Overshoot without stable direction should use the hard edge");
        rig.replay(128);
        check(rig.x == 55 && rig.travel == 25 && rig.motion.remainingX() == 0,
                "Rebase should preserve incremental movement without dragging back to the anchor");

        Rig reversed = new Rig(50, 50);
        reversed.movesAfterRestart = false;
        reversed.sample(100, 8, 0);
        reversed.sample(108, 8, 0);
        reversed.sample(116, -40, 0);
        check(reversed.liftX == 30 && reversed.motion.remainingX() == -4,
                "Reversed movement should use the hard edge and keep its signed overshoot");
    }

    private static void advancesThroughAnOversizedMove() {
        Rig rig = new Rig(50, 50);
        rig.movesAfterRestart = false;
        rig.sample(100, 75, 0);
        check(rig.liftX == 70 && rig.motion.remainingX() == 55, "A large move should advance from the anchor");
        rig.replay(108);
        rig.replay(116);
        rig.replay(124);
        check(rig.x == 65 && rig.ups == 3 && rig.travel == 75 && rig.motion.remainingX() == 0,
                "A move larger than the region should finish across strokes");

        Rig moving = new Rig(50, 50);
        moving.movesAfterRestart = false;
        moving.sample(100, 5, 0);
        moving.sample(108, 6, 0);
        moving.sample(116, 75, 0);
        check(moving.liftX == 70 && moving.motion.remainingX() == 66,
                "An oversized move should use available travel on an older stroke");

        Rig combined = new Rig(50, 50);
        combined.sample(100, 5, 0);
        combined.sample(108, 6, 0);
        combined.move(116, 8, 0, 116, 24, 0);
        check(combined.ups == 0 && combined.x == 69,
                "An oversized raw batch should use ordinary clipping even if the combined move fits");
    }

    private static void respectsSmallOrScreenClippedRegions() {
        Rig clipped = new Rig(94, 50);
        clipped.sample(100, 2, 0);
        clipped.sample(108, 2, 0);
        clipped.sample(116, 1.5, 0);
        check(clipped.x == 99.5 && clipped.ups == 0, "A clipped sliver should not rebase prematurely");

        Rig edge = new Rig(100, 50);
        edge.sample(100, 8, 0);
        edge.sample(116, 100, 5);
        check(edge.x == 100 && edge.y == 55 && edge.ups == 0,
                "An unreachable outward axis should leave parallel motion available");

        Rig diagonal = new Rig(50, 50);
        diagonal.movesAfterRestart = false;
        diagonal.sample(100, 20, 20);
        check(Math.abs(Math.hypot(diagonal.liftX - 50, diagonal.liftY - 50) - RADIUS) < 0.001,
                "An ordinary diagonal drag should stop at its circular boundary");
    }

    private static void emitsSubpixelLookMovesAtTheInputCadence() {
        Rig rig = new Rig(50, 50);
        for (int i = 0; i < 20; i++) rig.sample(100 + 8L * i, 0.4, 0);
        check(rig.moves == 20 && rig.x == 58 && rig.y == 50 && rig.ups == 0,
                "Slow view movement should emit each changed position and preserve total travel");
    }

    private static void keepsHeldDragOnTheKeyAnchor() {
        Rig rig = new Rig(30, 50, MouseLookMotion.Policy.HELD_DRAG, Float.POSITIVE_INFINITY);
        rig.sample(100, 20, 0);
        rig.sample(108, 20, 0);
        rig.sample(116, 25, 0);
        check(rig.x == 95 && rig.ups == 0, "The held drag should use the screen range without prediction");

        rig.sample(124, 10, 0);
        check(rig.ups == 1 && rig.liftX == 100 && rig.x == 35 && rig.y == 50,
                "The held drag should preserve its key anchor and excess movement");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static final class Rig implements InputEngine.Sink {
        final MouseLookMotion motion;
        final float radius;
        float x;
        float y;
        float liftX;
        float liftY;
        double travel;
        int moves;
        int ups;
        boolean movesAfterRestart = true;
        boolean pressed;

        Rig(float x, float y) {
            this(x, y, MouseLookMotion.Policy.ORDINARY_LOOK, RADIUS);
        }

        Rig(float x, float y, MouseLookMotion.Policy policy, float radius) {
            motion = new MouseLookMotion(CONTACT, x, y, policy);
            this.radius = radius;
            touchDown(CONTACT, x, y);
        }

        void sample(long time, double dx, double dy) {
            move(time, dx, dy, time, dx, dy);
        }

        void replay(long time) {
            move(time, motion.remainingX(), motion.remainingY(), MouseLookMotion.NO_INPUT_TIME, 0, 0);
        }

        void move(long time, double dx, double dy, long inputTime, double inputDx, double inputDy) {
            motion.move(this, dx, dy, radius, 100, 100, time, inputTime, inputDx, inputDy);
        }

        @Override public void touchDown(int id, float x, float y) {
            check(id == CONTACT && !pressed, "Unexpected touch down");
            this.x = x;
            this.y = y;
            pressed = true;
        }

        @Override public void touchMove(int id, float x, float y) {
            check(id == CONTACT && pressed, "Unexpected touch move");
            travel += Math.hypot(x - this.x, y - this.y);
            this.x = x;
            this.y = y;
            moves++;
        }

        @Override public void touchUp(int id) {
            check(id == CONTACT && pressed, "Unexpected touch up");
            liftX = x;
            liftY = y;
            ups++;
            pressed = false;
        }

        @Override public boolean restartTouch(int id, float x, float y) {
            InputEngine.Sink.super.restartTouch(id, x, y);
            return movesAfterRestart;
        }

        @Override public void tap(float x, float y) {}
        @Override public void toggleMouseVisibility() {}
    }
}
