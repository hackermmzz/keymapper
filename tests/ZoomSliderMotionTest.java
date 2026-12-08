package dev.codex.wasdoplus;

public final class ZoomSliderMotionTest {
    public static void main(String[] args) {
        boundsAndDegenerateEndpointsDoNotTouch();
        dialMovesFromTheCurrentThumb();
        aBurstSharesOneContact();
        cancellationKeepsOnlySubmittedMovement();
        resizingPreservesPositionAndCalibrationResets();
        wheelFractionsRespectDirectionAndTiming();
        System.out.println("ZoomSliderMotion: 6 regression cases passed");
    }

    private static void boundsAndDegenerateEndpointsDoNotTouch() {
        Rig rig = new Rig(100);
        check(!rig.scroll(1, 100) && !rig.motion.ownsContact(), "Outward input at the end consumed aim");
        rig.motion.frame(100);
        check(rig.downs == 0, "Outward input generated a touch");
        rig.motion.resize(40, 40, 40, 40);
        check(!rig.scroll(-1, 110) && rig.motion.nextFrameAt() == ZoomSliderMotion.IDLE,
                "A collapsed track generated a touch");

        Rig wide = new Rig(50);
        check(wide.scroll(Float.MAX_VALUE, 100), "Large input overflowed before clamping");
        wide.motion.frame(100);
        wide.motion.frame(164);
        near(wide.motion.position(), 1, "Large input should stop at the high endpoint");
    }

    private static void dialMovesFromTheCurrentThumb() {
        Rig rig = new Rig(100);
        check(rig.scroll(-2, 100) && rig.motion.ownsContact(), "Two notches did not schedule a slider gesture");
        near(rig.motion.position(), 1, "Queueing incorrectly moved the modeled thumb");
        rig.motion.frame(100);
        near(rig.x, 200, "Touch down did not land on the current thumb");
        rig.motion.frame(132);
        near(rig.x, 190, "The first move did not interpolate");
        rig.motion.frame(164);
        near(rig.x, 180, "Two notches did not move exactly two steps");
        rig.motion.frame(227);
        check(rig.ups == 0, "Slider lifted before the quiet period");
        rig.motion.frame(228);
        check(rig.ups == 1 && !rig.motion.ownsContact(), "Slider did not lift after the quiet period");

        rig.scroll(1, 240);
        rig.motion.frame(240);
        near(rig.x, 180, "A later burst forgot the previous position");
        rig.motion.frame(304);
        near(rig.x, 190, "Positive wheel input did not move toward the high end");
    }

    private static void aBurstSharesOneContact() {
        Rig rig = new Rig(100);
        rig.scroll(-1, 100);
        rig.motion.frame(100);
        rig.motion.frame(132);
        near(rig.x, 195, "First part of the stroke did not advance");
        rig.scroll(-1, 136);
        rig.motion.frame(140);
        check(rig.x < 195 && rig.x > 180, "Retargeting jumped or stalled the stroke");
        rig.motion.frame(196);
        near(rig.x, 180, "Combined wheel input did not reach the updated target");
        rig.scroll(1, 218);
        rig.scroll(1, 220);
        rig.motion.frame(226);
        check(rig.x > 180 && rig.x < 185, "Quiet-phase retargeting skipped the first part of the move");
        rig.motion.frame(282);
        near(rig.x, 200, "Reversing direction did not reach the previous endpoint");
        rig.motion.frame(348);
        check(rig.downs == 1 && rig.ups == 1, "A rapid burst split the slider contact");
    }

    private static void cancellationKeepsOnlySubmittedMovement() {
        Rig rig = new Rig(100);
        rig.scroll(-1, 100);
        rig.motion.cancel();
        check(rig.downs == 0 && rig.ups == 0, "Canceling a queued contact injected a touch");
        near(rig.motion.position(), 1, "Canceling before touch down changed the thumb");

        rig.scroll(-2, 110);
        rig.motion.frame(110);
        rig.motion.cancel();
        check(rig.downs == 1 && rig.ups == 1, "Cancellation did not lift the active finger");
        near(rig.motion.position(), 1, "Canceling before motion changed the thumb");

        rig.scroll(-2, 140);
        rig.motion.frame(140);
        rig.motion.frame(172);
        rig.motion.cancel();
        near(rig.motion.position(), .9, "Cancellation discarded or invented a submitted move");
        rig.scroll(1, 190);
        rig.motion.frame(190);
        near(rig.x, 190, "The next burst did not begin at the last submitted move");
    }

    private static void resizingPreservesPositionAndCalibrationResets() {
        Rig rig = new Rig(30);
        rig.scroll(1, 100);
        rig.motion.frame(100);
        rig.motion.frame(164);
        rig.motion.resize(0, 50, 200, 100);
        near(rig.motion.position(), .4, "Resizing reset the modeled slider");
        check(rig.ups == 1, "Resizing did not release the old contact");
        rig.scroll(1, 200);
        rig.motion.frame(200);
        near(rig.x, 80, "Resizing did not remap the current position");
        near(rig.y, 70, "Resizing lost the second coordinate");
        rig.motion.calibrate();
        near(rig.motion.position(), .3, "Calibration ignored the specified starting percent");
        rig.motion.configure(10, 20, 90, 20, 2, 70);
        near(rig.motion.position(), .7, "Changing layout did not reset the starting percent");
    }

    private static void wheelFractionsRespectDirectionAndTiming() {
        Rig rig = new Rig(50);
        check(!rig.scroll(.6f, 100), "A partial notch generated a contact");
        check(!rig.scroll(-.5f, 110), "Opposing partial input generated a contact");
        check(!rig.scroll(-.5f, 380), "An older fraction leaked into a new burst");
        check(rig.scroll(-.5f, 390), "Adjacent partial input failed to form a notch");
        rig.motion.frame(390);
        rig.motion.frame(454);
        near(rig.motion.position(), .4, "Fractional input moved the wrong number of steps");
    }

    private static void near(double actual, double expected, String message) {
        check(Math.abs(actual - expected) < .0001, message + ": " + actual);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static final class Rig implements InputEngine.Sink {
        final ZoomSliderMotion motion = new ZoomSliderMotion(this);
        int downs;
        int ups;
        float x;
        float y;

        Rig(int startPercent) { motion.configure(100, 30, 200, 30, 10, startPercent); }

        boolean scroll(float amount, long time) { return motion.scroll(amount, time, time); }

        @Override
        public void touchDown(int id, float x, float y) {
            check(id == -3 && downs == ups, "Slider down interfered with another contact");
            downs++;
            this.x = x;
            this.y = y;
        }

        @Override
        public void touchMove(int id, float x, float y) {
            check(id == -3 && downs == ups + 1, "Slider move changed contact");
            this.x = x;
            this.y = y;
        }

        @Override
        public void touchUp(int id) {
            check(id == -3 && downs == ups + 1, "Slider up interfered with another contact");
            ups++;
        }

        @Override
        public void tap(float x, float y) { throw new AssertionError("Unexpected tap"); }

        @Override
        public void toggleMouseVisibility() { throw new AssertionError("Unexpected capture toggle"); }
    }
}
