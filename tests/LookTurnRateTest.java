package dev.codex.wasdoplus;

public final class LookTurnRateTest {
    private static final double RATE = 1000;

    public static void main(String[] args) {
        sustainedInputUsesTheCalibratedRate();
        diagonalMovementSharesOneDistanceBudget();
        smallReportsAndCarryWaitForTheFrameGate();
        stallsDoNotAccumulateFrameCredit();
        aReversalRemovesOnlyOpposingBacklog();
        expiryAndClearDiscardStaleMovement();
        System.out.println("LookTurnRate: 6 regression cases passed");
    }

    private static void sustainedInputUsesTheCalibratedRate() {
        LookTurnRate rate = new LookTurnRate(8, 48);
        double distance = 0;
        for (long now = 0; now < 1000; now += 8) {
            rate.advance(20, 0, 0, 0, now, RATE);
            distance += rate.dx();
            near(rate.dx(), 8, "A saturated frame should use the calibrated distance");
            near(rate.dy(), 0, "Horizontal samples should remain horizontal");
        }
        near(distance, RATE, "One second of saturated motion should meet the calibrated rate");
    }

    private static void diagonalMovementSharesOneDistanceBudget() {
        LookTurnRate rate = new LookTurnRate(8, 48);
        rate.advance(400, 300, 0, 0, 100, RATE);
        near(rate.dx(), 6.4, "The diagonal lost its horizontal proportion");
        near(rate.dy(), 4.8, "The diagonal lost its vertical proportion");
        near(Math.hypot(rate.dx(), rate.dy()), 8, "Both axes spent the same frame budget twice");

        double traveled = Math.hypot(rate.dx(), rate.dy());
        for (long now = 108; now <= 148; now += 8) {
            rate.advance(0, 0, 0, 0, now, RATE);
            traveled += Math.hypot(rate.dx(), rate.dy());
        }
        near(traveled, 48, "A single oversized packet left more than 48 ms of queued movement");
        check(rate.nextFrameAt() == LookInterpolation.IDLE, "Emptied backlog scheduled a new frame");
    }

    private static void smallReportsAndCarryWaitForTheFrameGate() {
        LookTurnRate rate = new LookTurnRate(8, 48);
        rate.advance(6, 0, 0, 0, 100, RATE);
        near(rate.dx(), 6, "The limiter should preserve a small physical report");
        check(rate.nextFrameAt() == LookInterpolation.IDLE, "A partial budget created an idle frame");

        rate.advance(2, 0, 3, 0, 102, RATE);
        near(rate.dx(), 0, "New input bypassed the gate after the queue emptied");
        check(rate.nextFrameAt() == 108, "The queued rebase carry did not get a deadline");
        rate.advance(0, 0, 0, 0, 108, RATE);
        near(rate.dx(), 5, "The previous rebase carry was dropped or counted twice");
        rate.advance(0, 0, 0, 0, 116, RATE);
        near(rate.dx(), 0, "No physical delta should mean no additional movement");
    }

    private static void stallsDoNotAccumulateFrameCredit() {
        LookTurnRate rate = new LookTurnRate(8, 48);
        rate.advance(80, 0, 0, 0, 100, RATE);
        rate.advance(0, 0, 0, 0, 126, RATE);
        near(rate.dx(), 8, "A scheduler stall caused a catch-up burst");
        check(rate.nextFrameAt() == 134, "The gate was based on old frames instead of the actual delivery");
        rate.advance(6, 0, 0, 0, 130, RATE);
        near(rate.dx(), 0, "An early capture callback created a second output frame");
        rate.advance(0, 0, 0, 0, 134, RATE);
        near(rate.dx(), 8, "The backlog should continue at the fixed calibrated rate");
    }

    private static void aReversalRemovesOnlyOpposingBacklog() {
        LookTurnRate rate = new LookTurnRate(8, 48);
        rate.advance(20, 0, 0, 0, 100, RATE);
        rate.advance(-10, 0, 0, 0, 104, RATE);
        rate.advance(0, 0, 0, 0, 108, RATE);
        near(rate.dx(), -8, "Opposing queued movement should not delay a real reversal");
        rate.advance(0, 0, 0, 0, 116, RATE);
        near(rate.dx(), -2, "The reversal delivered more or less than its physical report");

        rate.clear();
        rate.advance(0, 16, 0, 0, 140, RATE);
        rate.advance(24, -24, 0, 0, 144, RATE);
        rate.advance(0, 0, 0, 0, 148, RATE);
        near(rate.dx() / rate.dy(), -28.0 / 20, "A reversal discarded perpendicular displacement");
    }

    private static void expiryAndClearDiscardStaleMovement() {
        LookTurnRate rate = new LookTurnRate(8, 48);
        rate.advance(48, 0, 0, 0, 100, RATE);
        rate.advance(0, 0, 6, 0, 149, RATE);
        near(rate.dx(), 0, "An old rebase remainder revived expired motion");
        check(rate.nextFrameAt() == LookInterpolation.IDLE, "Expired movement kept the frame loop active");
        rate.advance(3, 0, 6, 0, 160, RATE);
        near(rate.dx(), 3, "A new packet replayed expired carry");

        rate.advance(12, 0, 0, 0, 161, RATE);
        rate.clear();
        rate.advance(0, 0, 0, 0, 162, RATE);
        near(rate.dx(), 0, "Clear left pending measured movement");
        rate.advance(3, 0, 0, 0, 162, RATE);
        near(rate.dx(), 3, "A new session inherited the old frame gate");
    }

    private static void near(double actual, double expected, String reason) {
        check(Math.abs(actual - expected) < .0000001, reason + ": " + actual);
    }

    private static void check(boolean condition, String reason) {
        if (!condition) throw new AssertionError(reason);
    }
}
