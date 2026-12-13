package dev.codex.wasdoplus;

public final class JoystickGlideTest {
    public static void main(String[] args) {
        aLongPressWaitsOnTheContactPoint();
        aLongMoveReachesTheTargetInShortSteps();
        aShortMoveStillFinishesPastThePredictionWindow();
        retargetingFollowsTheNewDirection();
        anArrivedFingerStaysPut();
        System.out.println("JoystickGlide: 5 regression cases passed");
    }

    private static void aLongPressWaitsOnTheContactPoint() {
        JoystickGlide.Step step = JoystickGlide.advance(100, 800, 100, 584, 1_000, true);
        check(!step.moved && step.x == 100 && step.y == 800 && step.followAt == 1_008,
                "The first long joystick move left the contact point in the same sample");
    }

    private static void aLongMoveReachesTheTargetInShortSteps() {
        float x = 100;
        float y = 800;
        float targetX = 100;
        float targetY = 584;
        long now = 1_000;
        JoystickGlide.Step step = JoystickGlide.advance(x, y, targetX, targetY, now, true);
        x = step.x;
        y = step.y;
        now = step.followAt;
        int moves = 0;
        for (int i = 0; i < 20 && !(x == targetX && y == targetY); i++) {
            float previousX = x;
            float previousY = y;
            step = JoystickGlide.advance(x, y, targetX, targetY, now, false);
            if (step.moved) {
                double traveled = Math.hypot(step.x - previousX, step.y - previousY);
                check(traveled <= JoystickGlide.STEP_PX + JoystickGlide.APPROACH_PX,
                        "A joystick sample jumped " + traveled + " px");
                check(step.y <= previousY, "Forward glide moved away from the target");
                moves++;
            }
            x = step.x;
            y = step.y;
            if (step.followAt == 0) break;
            check(step.followAt > now, "The next joystick sample was not in the future");
            now = step.followAt;
        }
        check(x == targetX && y == targetY, "Glide stopped at " + x + "," + y);
        check(moves >= 4 && moves <= 8, "A 216 px glide took " + moves + " samples");
        check(now - 1_000 <= 120, "Glide took " + (now - 1_000) + " ms");
    }

    private static void aShortMoveStillFinishesPastThePredictionWindow() {
        JoystickGlide.Step step = JoystickGlide.advance(0, 0, 10, 0, 50, true);
        check(step.moved && step.followAt == 59, "A short move skipped the prediction settle");
        check(Math.abs(step.x - 9.5f) < 0.01f && step.y == 0, "Approach landed at " + step.x);
        step = JoystickGlide.advance(step.x, step.y, 10, 0, step.followAt, false);
        check(step.moved && step.x == 10 && step.y == 0 && step.followAt == 0,
                "The settle sample missed the target");
    }

    private static void retargetingFollowsTheNewDirection() {
        float x = 0;
        float y = -216;
        float targetX = 216;
        float targetY = 0;
        long now = 200;
        for (int i = 0; i < 20 && !(x == targetX && y == targetY); i++) {
            JoystickGlide.Step step = JoystickGlide.advance(x, y, targetX, targetY, now, false);
            if (step.moved) {
                check(step.x >= x - 0.01f && step.y >= y - 0.01f,
                        "Retarget crossed back through the opposite quadrant");
            }
            x = step.x;
            y = step.y;
            if (step.followAt == 0) break;
            now = step.followAt;
        }
        check(x == targetX && y == targetY, "Retarget stopped at " + x + "," + y);
    }

    private static void anArrivedFingerStaysPut() {
        JoystickGlide.Step step = JoystickGlide.advance(4, -8, 4, -8, 10, false);
        check(!step.moved && step.followAt == 0, "A finger already on the target scheduled more motion");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
