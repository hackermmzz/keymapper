package dev.codex.wasdoplus;

import static dev.codex.wasdoplus.LookFrameQueue.Mode;
import static dev.codex.wasdoplus.LookInterpolation.IDLE;

public final class LookFrameQueueTest {
    public static void main(String[] args) {
        regularReportsAndReversals();
        fastReportsCoalesce();
        sparseAndDelayedReports();
        boundedBacklog();
        expiryDuringContinuousInput();
        edgeCarryAndCancellation();
        customRateKeepsItsBudget();
        compareRegularInput(1);
        compareRegularInput(8);
        System.out.println("LookFrameQueue: 9 regression cases passed");
    }

    private static void regularReportsAndReversals() {
        LookFrameQueue q = new LookFrameQueue();
        for (int i = 0; i < 20; i++) {
            long t = 100 + i * 8;
            double dx = i % 2 == 0 ? .125 : -.125;
            q.offer(dx, 0, t, t);
            frame(q, t, dx, 0);
            check(q.nextFrameAt() == IDLE, "Regular input left a tail");
        }
    }

    private static void fastReportsCoalesce() {
        LookFrameQueue q = new LookFrameQueue();
        q.offer(2, 0, 100, 100);
        frame(q, 100, 2, 0);
        q.offer(1, 2, 101, 101);
        q.offer(.5, -1, 101, 101);
        check(q.nextFrameAt() == 104 && !q.advance(103, 0), "Fast input bypassed the gate");
        q.offer(1, 0, 103, 103);
        frame(q, 104, 2.5, 1);
        check(q.inputAt() == 103 && q.inputX() == 2.5, "Fresh input metadata lost");
        q.offer(4, 0, 105, 105);
        q.offer(-4, 0, 106, 106);
        check(!q.advance(108, 0), "A cancelling pair emitted movement");
        q.offer(2, 0, 109, 109);
        frame(q, 109, 2, 0);
    }

    private static void sparseAndDelayedReports() {
        LookFrameQueue q = new LookFrameQueue();
        q.offer(10, 0, 100, 100);
        frame(q, 100, 10, 0);
        q.offer(16, 0, 116, 119);
        frame(q, 119, 8, 0);
        check(q.nextFrameAt() == 124, "A delayed event paid the full interpolation delay again");
        frame(q, 124, 8, 0);
        check(q.inputAt() == MouseLookMotion.NO_INPUT_TIME, "A tail pretended to be physical input");
        q.offer(16, 0, 132, 140);
        frame(q, 140, 16, 0);
        check(q.nextFrameAt() == IDLE, "An overdue sample left a tail");
        q.offer(8, 0, 140, 148);
        q.offer(8, 0, 148, 148);
        frame(q, 148, 16, 0);
        q.offer(-12, 0, 164, 164);
        frame(q, 164, -12, 0);
        check(q.nextFrameAt() == IDLE, "A reversal needed a second frame");
    }

    private static void boundedBacklog() {
        LookFrameQueue q = new LookFrameQueue();
        check(!q.offer(20, 0, 51, 100) && !q.offer(Double.NaN, 0, 100, 100),
                "Accepted an expired or invalid packet");
        q.offer(3, 0, 52, 100);
        q.offer(1, 0, 100, 100);
        check(!q.offer(50, 0, 99, 100), "A late report rewound the clock");
        frame(q, 101, 1, 0);
        for (long t = 102; t <= 302; t++) q.offer(.5, 1, t, t);
        frame(q, 302, 24.5, 49);
        q.offer(1, 0, 303, 303);
        check(!q.advance(352, 0) && q.nextFrameAt() == IDLE, "Expired input replayed");
    }

    private static void expiryDuringContinuousInput() {
        for (Mode mode : Mode.values()) {
            LookFrameQueue q = new LookFrameQueue();
            q.reset(mode);
            q.offer(20, 0, 100, 100);
            check(q.advance(100, 1000), "No initial frame");
            q.carry(2, 0);
            for (int t = 110; t <= 160; t += 10) q.offer(0, 1, t, t);
            frame(q, 160, 0, mode == Mode.SMOOTH ? 2.5 : 5);
        }
    }

    private static void edgeCarryAndCancellation() {
        LookFrameQueue q = new LookFrameQueue();
        q.offer(12, 0, 100, 100);
        frame(q, 100, 12, 0);
        q.carry(4, 3);
        q.offer(-2, 0, 101, 101);
        frame(q, 101, -2, 3);
        q.offer(5, 0, 102, 102);
        q.clear();
        check(q.nextFrameAt() == IDLE && !q.advance(120, 0), "Clear left a frame scheduled");
        q.reset(Mode.SMOOTH);
        q.offer(10, 0, 124, 124);
        frame(q, 124, 5, 0);
        check(q.nextFrameAt() == 132, "Smooth mode lost its original cadence");
        q.reset(Mode.DIRECT);
        q.offer(10, 0, 125, 125);
        frame(q, 125, 10, 0);
        q.offer(12, 0, 141, 141);
        frame(q, 141, 12, 0);
        check(q.nextFrameAt() == IDLE, "Direct mode interpolated sparse reports");
    }

    private static void customRateKeepsItsBudget() {
        LookFrameQueue q = new LookFrameQueue();
        q.reset(Mode.CUSTOM);
        q.offer(20, 0, 100, 148);
        frame(q, 148, 8, 0);
        q.offer(12, 0, 149, 149);
        check(!q.advance(149, 1000) && q.nextFrameAt() == 156, "Expiry bypassed the rate limit");
        frame(q, 156, 8, 0);
        frame(q, 164, 4, 0);
        check(q.nextFrameAt() == IDLE, "Custom mode replayed an expired tail");
    }

    // Integral of (received - emitted) over time / distance is mean queue delay
    // for unit positive reports. This models scheduling only, with no Binder/UI cost.
    private static void compareRegularInput(int interval) {
        double auto = averageWait(Mode.AUTO, interval);
        double smooth = averageWait(Mode.SMOOTH, interval);
        check(auto < smooth, "Regular input did not reduce queue delay");
        System.out.printf("Simulated %d Hz, mean queue delay: smooth %.2f ms, auto %.2f ms%n",
                1000 / interval, smooth, auto);
    }

    private static double averageWait(Mode mode, int interval) {
        LookFrameQueue q = new LookFrameQueue();
        q.reset(mode);
        double emitted = 0, received = 0, pendingMs = 0;
        for (long t = 0; t < 1064; t++) {
            if (t < 1000 && t % interval == 0) {
                q.offer(1, 0, t, t);
                received++;
            }
            if (q.nextFrameAt() <= t && q.advance(t, 0)) emitted += q.dx();
            pendingMs += received - emitted;
        }
        check(emitted == received && q.nextFrameAt() == IDLE, "Replay changed total travel");
        return pendingMs / received;
    }

    private static void frame(LookFrameQueue q, long now, double x, double y) {
        check(q.advance(now, 1000) && q.dx() == x && q.dy() == y,
                "Frame " + now + " expected (" + x + ", " + y + "), got (" + q.dx() + ", " + q.dy() + ")");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
