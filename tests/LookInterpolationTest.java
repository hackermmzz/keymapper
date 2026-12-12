package dev.codex.wasdoplus;

public final class LookInterpolationTest {
    public static void main(String[] args) {
        sendsMeasuredMovementAcrossExactlyTwoFrames();
        doesNotDelayAnOldTailAtHighInputCadence();
        preservesDirectionWhenSamplesReverse();
        clearingDiscardsOnlyUnsentMotion();
        ignoresInvalidInputWithoutDroppingAnEarnedTail();
        evensIrregularSteadyInputWithoutChangingItsDistance();
        keepsRegularReportsAtTheOriginalCadence();
        aSteadyTurnReversesWithoutAQueuedTail();
        System.out.println("LookInterpolation: 8 regression cases passed");
    }

    private static void sendsMeasuredMovementAcrossExactlyTwoFrames() {
        LookInterpolation look = new LookInterpolation(8);
        look.advance(12, -4, 100);
        expect(look, 6, -2, 108, "A new sample should emit half immediately");
        look.advance(0, 0, 104);
        expect(look, 0, 0, 108, "An unrelated early frame should preserve the pending half");
        look.advance(0, 0, 108);
        expect(look, 6, -2, LookInterpolation.IDLE, "The remaining half should arrive after 8 ms");
        look.advance(0, 0, 116);
        expect(look, 0, 0, LookInterpolation.IDLE, "The tail may be emitted only once");
    }

    private static void doesNotDelayAnOldTailAtHighInputCadence() {
        LookInterpolation look = new LookInterpolation(8);
        look.advance(8, 4, 100);
        expect(look, 4, 2, 108, "The first sample should set the deadline");
        look.advance(6, -2, 104);
        expect(look, 3, -1, 108, "A new sample must not delay a previous tail");
        look.advance(2, 4, 108);
        expect(look, 8, 3, 116, "The due tail should be summed with the new immediate portion");
        look.advance(0, 0, 116);
        expect(look, 1, 2, LookInterpolation.IDLE, "The summed motion should total 16 px and 6 px");
    }

    private static void preservesDirectionWhenSamplesReverse() {
        LookInterpolation early = new LookInterpolation(8);
        early.advance(24, -8, 100);
        expect(early, 12, -4, 108, "First sample has the wrong direction");
        early.advance(-24, 8, 104);
        expect(early, -12, 4, LookInterpolation.IDLE, "Opposing queued tails should cancel out");

        LookInterpolation onDeadline = new LookInterpolation(8);
        onDeadline.advance(24, -8, 100);
        onDeadline.advance(-24, 8, 108);
        expect(onDeadline, -12, 4, LookInterpolation.IDLE, "A two-report flick must reverse in the current frame");
        onDeadline.advance(0, 0, 116);
        expect(onDeadline, 0, 0, LookInterpolation.IDLE, "A short reversal must not drift after stopping");
    }

    private static void clearingDiscardsOnlyUnsentMotion() {
        LookInterpolation look = new LookInterpolation(8);
        look.advance(40, 4, 100);
        look.clear();
        expect(look, 0, 0, LookInterpolation.IDLE, "Clearing should reset the output and the deadline");
        look.advance(0, 0, 120);
        expect(look, 0, 0, LookInterpolation.IDLE, "Clear should prevent a stale frame after interruption");
        look.advance(-2, 6, 130);
        expect(look, -1, 3, 138, "A fresh gesture should start from a clean state");
    }

    private static void ignoresInvalidInputWithoutDroppingAnEarnedTail() {
        LookInterpolation look = new LookInterpolation(8);
        look.advance(Double.MIN_VALUE, 2, 100);
        expect(look, 0, 1, 108, "Tiny movement should remain pending if splitting would underflow");
        look.advance(Double.NaN, 20, 108);
        expect(look, Double.MIN_VALUE, 1, LookInterpolation.IDLE,
                "Invalid input should leave an already earned tail intact");
    }

    private static void evensIrregularSteadyInputWithoutChangingItsDistance() {
        LookInterpolation look = new LookInterpolation(8);
        double total = 0;
        int[] samples = {4, 0, 8};
        for (int i = 0; i < 60; i++) {
            long time = 100 + i * 8L;
            if (i % 2 == 0) recordPair(look, time);
            look.advance(samples[i % samples.length], 0, time);
            total += look.dx();
            if (i >= 15) check(look.dx() >= 3 && look.dx() <= 5, "Uneven movement caused a step outside the steady range");
        }
        look.advance(0, 0, 100 + 60 * 8L);
        total += look.dx();
        look.advance(0, 0, 100 + 61 * 8L);
        total += look.dx();
        check(total == 240, "Smoothing changed the measured total movement");
        check(look.nextFrameAt() == LookInterpolation.IDLE, "Stopping should drain within two extra frames");
    }

    private static void keepsRegularReportsAtTheOriginalCadence() {
        LookInterpolation look = new LookInterpolation(8);
        for (int i = 0; i < 16; i++) {
            long time = 100 + i * 8L;
            look.recordSampleTime(time);
            look.advance(8, 0, time);
            expect(look, i == 0 ? 4 : 8, 0, time + 8, "Steady report timing should keep the two-frame response");
        }
        look.advance(0, 0, 228);
        expect(look, 4, 0, LookInterpolation.IDLE, "Regular reports should drain within one extra frame");
    }

    private static void aSteadyTurnReversesWithoutAQueuedTail() {
        for (boolean clustered : new boolean[] {false, true}) {
            LookInterpolation look = new LookInterpolation(8);
            double total = 0;
            for (int i = 0; i < 12; i++) {
                long time = 100 + i * 8L;
                if (!clustered) look.recordSampleTime(time);
                else if (i % 2 == 0) recordPair(look, time);
                look.advance(8, 0, time);
                total += look.dx();
            }
            look.advance(-24, 0, 196);
            total += look.dx();
            check(look.dx() < 0 && look.nextFrameAt() == LookInterpolation.IDLE,
                    "A clear reversal should respond immediately without a lingering old tail");
            check(total == 72, "Reversing should preserve the signed measured distance");
        }
    }

    private static void recordPair(LookInterpolation look, long lastSampleAt) {
        look.recordSampleTime(lastSampleAt - 1);
        look.recordSampleTime(lastSampleAt);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void expect(LookInterpolation look, double dx, double dy, long next, String message) {
        if (look.dx() != dx || look.dy() != dy || look.nextFrameAt() != next) {
            throw new AssertionError(message + " (dx=" + look.dx() + ", dy=" + look.dy()
                    + ", next=" + look.nextFrameAt() + ")");
        }
    }
}
