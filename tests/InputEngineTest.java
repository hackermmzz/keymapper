package dev.codex.wasdoplus;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

public final class InputEngineTest {
    private static final int W = InputEngine.Joystick.KEY_W;
    private static final int A = InputEngine.Joystick.KEY_A;
    private static final int S = InputEngine.Joystick.KEY_S;
    private static final int D = InputEngine.Joystick.KEY_D;
    private static final int SPACE = 62;
    private static final int SHIFT = 59;
    private static final int ALT = 57;

    public static void main(String[] args) {
        releaseTapAndToggleAreEdgeTriggered();
        autoSprintFollowsForwardAcrossDiagonals();
        manualSprintWorksWithAnyDirection();
        cancellationReleasesContactsAndExpiresPendingActions();
        ordinaryHoldUsesACircularScreenPixelRadius();
        zeroTouchRadiusUsesTheCenter();
        turboRepeatsUntilRelease();
        releaseOnlySkipsPressContactEvenAfterRescaling();
        longPressWaitsForTheThreshold();
        doublePressRequiresASecondFreshPress();
        heldMouseLookUsesPhysicalKeyLifetime();
        recentHeldMouseGateTakesPriority();
        mouseMovesTheSameKeyContactWithinBounds();
        mouseRestartsAtEdgeWithoutReleasingTheKey();
        mouseAtAnExactScreenEdgeStillMovesParallelToIt();
        fractionalDragAnchorsUseTheInjectedEdgePixel();
        heldMouseCanTravelAcrossTheViewport();
        subpixelMouseMotionAccumulatesBeforeDispatch();
        mouseKeepsRemainderWhenReanchoringNeedsItsOwnFrame();
        System.out.println("InputEngine: 19 regression cases passed");
    }

    private static void releaseTapAndToggleAreEdgeTriggered() {
        TestRig rig = new TestRig();
        rig.engine.configure(List.of(new InputEngine.Binding(SPACE, 50, 70, true, true)),
                rig.joystick(100));
        check(!rig.engine.keyDown(99, 0), "Unmapped key was consumed");
        rig.engine.keyDown(W, 0);
        rig.engine.keyDown(SPACE, 0);
        rig.engine.keyDown(SPACE, 0);
        rig.engine.keyDown(SPACE, 2);
        check(rig.contacts.size() == 2 && rig.toggles == 1 && rig.taps == 0,
                "Duplicate key down triggered a binding twice");
        rig.engine.keyUp(SPACE);
        rig.engine.keyUp(SPACE);
        check(rig.contacts.size() == 1 && rig.taps == 1, "Key up did not add exactly one tap");
        rig.engine.keyDown(SPACE, 0);
        rig.engine.keyUp(SPACE, true);
        check(rig.contacts.size() == 1 && rig.taps == 1 && rig.toggles == 2,
                "Canceled key up unexpectedly tapped or affected another contact");
    }

    private static void autoSprintFollowsForwardAcrossDiagonals() {
        TestRig rig = new TestRig();
        rig.engine.configure(List.of(), rig.joystick(100));
        rig.engine.keyDown(A, 0);
        rig.engine.keyDown(W, 0);
        int joystickId = rig.contacts.keySet().iterator().next();
        rig.assertJoystick(-1, -1, 20, joystickId);
        rig.advance(60);
        rig.engine.keyUp(A);
        rig.engine.keyDown(D, 0);
        rig.advance(39);
        rig.assertJoystick(1, -1, 20, joystickId);
        rig.advance(1);
        rig.assertJoystick(1, -1, 40, joystickId);
        rig.engine.keyDown(S, 0);
        rig.assertJoystick(1, 1, 20, joystickId);
        rig.engine.keyDown(W, 1);
        rig.assertJoystick(1, 1, 20, joystickId);
        rig.engine.keyUp(S);
        rig.assertJoystick(1, -1, 40, joystickId);
        rig.engine.keyUp(W);
        rig.assertJoystick(1, 0, 20, joystickId);
        rig.engine.keyDown(W, 0);
        rig.advance(99);
        rig.assertJoystick(1, -1, 20, joystickId);
        rig.engine.keyUp(W);
        rig.advance(200);
        rig.assertJoystick(1, 0, 20, joystickId);
        rig.engine.keyUp(D);
        check(rig.contacts.isEmpty(), "Neutral direction left a joystick contact active");
    }

    private static void manualSprintWorksWithAnyDirection() {
        TestRig rig = new TestRig();
        rig.engine.configure(List.of(), new InputEngine.Joystick(100, 100, 20, 40, false, 100, SHIFT));
        rig.engine.keyDown(SHIFT, 0);
        check(rig.contacts.isEmpty(), "Sprint key alone started the joystick");
        rig.engine.keyDown(S, 0);
        int joystickId = rig.contacts.keySet().iterator().next();
        rig.assertJoystick(0, 1, 40, joystickId);
        rig.engine.keyUp(SHIFT);
        rig.assertJoystick(0, 1, 20, joystickId);
        rig.engine.keyUp(S);
        rig.engine.keyDown(W, 0);
        rig.advance(1000);
        rig.assertJoystick(0, -1, 20, joystickId);
    }

    private static void cancellationReleasesContactsAndExpiresPendingActions() {
        TestRig rig = new TestRig();
        rig.engine.configure(List.of(new InputEngine.Binding(SPACE, 50, 70, true, true)),
                rig.joystick(100));
        rig.engine.keyDown(W, 0);
        Job originalTimer = rig.jobs.element();
        rig.engine.keyDown(SPACE, 0);
        rig.engine.configure(List.of(), rig.joystick(200));
        check(rig.contacts.isEmpty() && rig.taps == 0 && originalTimer.canceled,
                "Profile replacement retained inputs or sent a release tap");
        rig.engine.keyDown(W, 0);
        int joystickId = rig.contacts.keySet().iterator().next();
        originalTimer.action.run();
        rig.assertJoystick(0, -1, 20, joystickId);
        rig.advance(200);
        rig.assertJoystick(0, -1, 40, joystickId);
        rig.engine.cancel();
        check(rig.contacts.isEmpty(), "Cancel left contacts active");
    }

    private static void ordinaryHoldUsesACircularScreenPixelRadius() {
        TestRig rig = new TestRig();
        float radius = 10.5f;
        InputEngine.Binding binding = new InputEngine.Binding(SPACE, .5f, .5f, false, false).withTouchRadius(radius);
        for (int width : new int[] {300, 800}) {
            int height = 1100 - width;
            float centerX = width / 2f, centerY = height / 2f;
            rig.engine.configureNormalized(List.of(binding), null, width, height);
            float maxX = 0, maxY = 0;
            for (int i = 0; i < 128; i++) {
                rig.engine.keyDown(SPACE, 0);
                float[] point = rig.contacts.values().iterator().next();
                checkInsideCircle(point, centerX, centerY, radius);
                maxX = Math.max(maxX, Math.abs(point[0] - centerX));
                maxY = Math.max(maxY, Math.abs(point[1] - centerY));
                rig.engine.keyDown(SPACE, 1);
                check(rig.contacts.size() == 1 && rig.contacts.values().iterator().next() == point,
                        "A held contact changed on a repeated key-down");
                rig.engine.keyUp(SPACE);
            }
            check(maxX > radius * .6f && maxY > radius * .6f,
                    "Ordinary holds did not sample across both screen axes");
        }
    }

    private static void zeroTouchRadiusUsesTheCenter() {
        TestRig rig = new TestRig();
        InputEngine.Binding binding = new InputEngine.Binding(SPACE, .5f, .5f, true, false).withTouchRadius(0);
        rig.engine.configureNormalized(List.of(binding), null, 300, 800);
        rig.engine.keyDown(SPACE, 0);
        float[] down = rig.contacts.values().iterator().next();
        check(down[0] == 150 && down[1] == 400, "A 0% hold did not use the center");
        rig.engine.keyUp(SPACE);
        float[] release = rig.tapPoints.get(0);
        check(release[0] == 150 && release[1] == 400, "A 0% release tap did not use the center");
    }

    private static void turboRepeatsUntilRelease() {
        TestRig rig = new TestRig();
        rig.engine.configure(List.of(new InputEngine.Binding(SPACE, 10, 20, true, true, true, 50)
                .withTouchRadius(5)), null);
        rig.engine.keyDown(SPACE, 0);
        rig.engine.keyDown(SPACE, 1);
        rig.advance(399);
        check(rig.taps == 1, "Turbo ignored its initial delay");
        rig.advance(51);
        check(rig.taps == 3 && rig.toggles == 1 && rig.contacts.isEmpty(),
                "Turbo did not send immediate and timed taps while held");
        Job pendingRepeat = rig.jobs.element();
        rig.engine.keyUp(SPACE);
        pendingRepeat.action.run();
        rig.advance(1000);
        check(rig.taps == 4, "Turbo repeated after the key was released");
        boolean[] movedFromCenter = new boolean[4];
        boolean repeatResampled = false;
        for (int i = 0; i < 16; i++) {
            rig.tapPoints.clear();
            rig.engine.keyDown(SPACE, 0);
            rig.advance(450);
            rig.engine.keyUp(SPACE);
            check(rig.tapPoints.size() == 4, "A turbo cycle did not send all four taps");
            for (int tap = 0; tap < rig.tapPoints.size(); tap++) {
                float[] point = rig.tapPoints.get(tap);
                checkInsideCircle(point, 10, 20, 5);
                movedFromCenter[tap] |= Math.hypot(point[0] - 10, point[1] - 20) > .5;
            }
            float[] firstRepeat = rig.tapPoints.get(1), secondRepeat = rig.tapPoints.get(2);
            repeatResampled |= Math.hypot(firstRepeat[0] - secondRepeat[0], firstRepeat[1] - secondRepeat[1]) > .5;
        }
        for (boolean moved : movedFromCenter) check(moved, "A press, repeat or release tap ignored the touch radius");
        check(repeatResampled, "All turbo repeats reused the previous repeat's point");
    }

    private static void releaseOnlySkipsPressContactEvenAfterRescaling() {
        TestRig rig = new TestRig();
        InputEngine.Binding binding = new InputEngine.Binding(SPACE, .5f, .5f, true, true, false, 0, 0, true);
        rig.engine.configure(List.of(binding.at(250, 500)), null);
        rig.engine.keyDown(SPACE, 0);
        check(rig.contacts.isEmpty() && rig.taps == 0 && rig.toggles == 1,
                "Release-only binding sent touch on press or suppressed the independent toggle");
        rig.engine.keyUp(SPACE);
        check(rig.taps == 1, "Release-only binding did not tap on release");
    }

    private static void longPressWaitsForTheThreshold() {
        TestRig rig = new TestRig();
        InputEngine.Binding binding = new InputEngine.Binding(SPACE, .5f, .5f, true, true)
                .withTouchRadius(10.5f).withTiming(InputEngine.PressTiming.LONG_PRESS, 100);
        rig.engine.configure(List.of(binding.at(250, 500)), null);
        rig.engine.keyDown(SPACE, 0);
        rig.advance(50);
        Job expired = rig.jobs.element();
        rig.engine.keyUp(SPACE);
        check(rig.contacts.isEmpty() && rig.taps == 1 && rig.toggles == 1,
                "Early long-press release sent the down action or lost the independent tap or toggle");
        rig.engine.keyDown(SPACE, 0);
        expired.action.run();
        rig.advance(99);
        rig.engine.keyDown(SPACE, 1);
        check(rig.contacts.isEmpty() && rig.toggles == 2, "Long-press delay shortened or repeated toggle");
        rig.advance(1);
        check(rig.contacts.size() == 1, "Long press did not run after its threshold");
        checkInsideCircle(rig.contacts.values().iterator().next(), 250, 500, 10.5f);
        rig.engine.keyUp(SPACE);
        check(rig.contacts.isEmpty() && rig.taps == 2, "Triggered long press did not release cleanly");
    }

    private static void doublePressRequiresASecondFreshPress() {
        TestRig rig = new TestRig();
        InputEngine.Binding binding = new InputEngine.Binding(SPACE, 50, 50, false, false, true)
                .withTouchRadius(10.5f).withTiming(InputEngine.PressTiming.DOUBLE_PRESS, 100);
        rig.engine.configure(List.of(binding, binding), null);
        rig.engine.keyDown(SPACE, 0);
        rig.engine.keyDown(SPACE, 1);
        rig.advance(100);
        rig.engine.keyUp(SPACE);
        rig.engine.keyDown(SPACE, 0);
        check(rig.taps == 0, "Expired or duplicate down generated a double press");
        rig.engine.keyUp(SPACE);
        rig.advance(99);
        rig.engine.keyDown(SPACE, 0);
        check(rig.taps == 2, "Both configured occurrences should trigger on the second fresh down");
        for (float[] point : rig.tapPoints) checkInsideCircle(point, 50, 50, 10.5f);
        rig.engine.keyUp(SPACE);
        rig.engine.keyDown(SPACE, 0);
        rig.engine.keyUp(SPACE, true);
        rig.engine.keyDown(SPACE, 0);
        check(rig.taps == 2, "Canceled down qualified as the first press of a double press");
    }

    private static void heldMouseLookUsesPhysicalKeyLifetime() {
        TestRig rig = new TestRig();
        InputEngine.Binding key = new InputEngine.Binding(ALT, .3f, .4f, true, false)
                .withMouseLookOnHold(InputEngine.MouseLookOnHold.LOOK_REGION)
                .withTiming(InputEngine.PressTiming.LONG_PRESS, 100).at(30, 40);
        rig.engine.configure(List.of(key), null);
        check(rig.engine.heldMouseLook() == InputEngine.MouseLookOnHold.OFF, "Mouse gate started before the key was pressed");
        rig.engine.keyDown(ALT, 0);
        rig.engine.keyDown(ALT, 1);
        rig.engine.keyDown(ALT, 0);
        check(rig.engine.heldMouseLook() == InputEngine.MouseLookOnHold.LOOK_REGION
                && rig.gateChanges == 1 && rig.contacts.isEmpty(), "Mouse gate waited for long press or restarted on repeat");
        check(!rig.engine.moveHeldMouse(1, 1, 10, 100, 100), "Region gate incorrectly took over drag movement");
        rig.advance(100);
        check(rig.gateChanges == 1 && rig.contacts.size() == 1, "Delayed touch unexpectedly restarted the mouse gate");
        rig.engine.keyUp(ALT, true);
        rig.engine.keyUp(ALT);
        check(rig.engine.heldMouseLook() == InputEngine.MouseLookOnHold.OFF && rig.gateChanges == 2
                && rig.contacts.isEmpty() && rig.taps == 0, "Canceled key was not fully released");
    }

    private static void recentHeldMouseGateTakesPriority() {
        TestRig rig = new TestRig();
        InputEngine.Binding alt = new InputEngine.Binding(ALT, 30, 30, false, false);
        InputEngine.Binding shift = new InputEngine.Binding(SHIFT, 50, 50, false, false);
        rig.engine.configure(List.of(alt.withMouseLookOnHold(InputEngine.MouseLookOnHold.DRAG_KEY),
                alt.withMouseLookOnHold(InputEngine.MouseLookOnHold.LOOK_REGION),
                shift.withMouseLookOnHold(InputEngine.MouseLookOnHold.DRAG_KEY)), null);
        rig.engine.keyDown(ALT, 0);
        check(rig.engine.heldMouseLook() == InputEngine.MouseLookOnHold.LOOK_REGION,
                "Most recently configured gate did not win for the same key");
        rig.engine.keyDown(SHIFT, 0);
        check(rig.engine.heldMouseLook() == InputEngine.MouseLookOnHold.DRAG_KEY && rig.gateChanges == 2,
                "Most recently pressed key did not win");
        rig.engine.keyDown(ALT, 2);
        check(rig.gateChanges == 2, "Repeat changed the active gate");
        rig.engine.keyUp(SHIFT);
        check(rig.engine.heldMouseLook() == InputEngine.MouseLookOnHold.LOOK_REGION && rig.gateChanges == 3,
                "Releasing the winner did not restore the previous gate");
        rig.engine.configure(List.of(), null);
        check(rig.engine.heldMouseLook() == InputEngine.MouseLookOnHold.OFF && rig.gateChanges == 4
                && rig.contacts.isEmpty(), "Replacing the layout retained a gate or contact");
    }

    private static void mouseMovesTheSameKeyContactWithinBounds() {
        TestRig rig = new TestRig();
        InputEngine.Binding key = new InputEngine.Binding(ALT, .5f, .5f, true, false)
                .withTouchRadius(10.5f).withMouseLookOnHold(InputEngine.MouseLookOnHold.DRAG_KEY).at(50, 50);
        rig.engine.configure(List.of(key), rig.joystick(100));
        rig.engine.keyDown(ALT, 0);
        int keyContact = rig.contacts.keySet().iterator().next();
        float[] down = rig.contacts.get(keyContact);
        check(down[0] == 50 && down[1] == 50, "Mouse drag did not start at the configured anchor");
        rig.engine.keyDown(W, 0);
        check(rig.engine.moveHeldMouse(6, 8, 20, 100, 100), "Held key did not handle mouse movement");
        float[] contact = rig.contacts.get(keyContact);
        check(rig.contacts.size() == 2 && contact[0] == 56 && contact[1] == 58 && rig.touchUps == 0,
                "Drag lifted its touch before reaching an edge");
        check(rig.engine.moveHeldMouse(30, 40, 20, 65, 65), "Subsequent drag was not handled");
        contact = rig.contacts.get(keyContact);
        check(contact[0] >= 0 && contact[0] <= 65 && contact[1] >= 0 && contact[1] <= 65,
                "Drag exceeded screen bounds");
        rig.engine.keyUp(ALT);
        check(!rig.engine.moveHeldMouse(1, 1, 20, 100, 100) && !rig.contacts.containsKey(keyContact)
                && rig.contacts.size() == 1 && rig.taps == 1, "Release left drag active, stopped another touch, or dropped the extra tap");
    }

    private static void mouseRestartsAtEdgeWithoutReleasingTheKey() {
        TestRig rig = new TestRig();
        InputEngine.Binding key = new InputEngine.Binding(ALT, 96, 50, true, false)
                .withMouseLookOnHold(InputEngine.MouseLookOnHold.DRAG_KEY);
        rig.engine.configure(List.of(key), rig.joystick(100));
        rig.engine.keyDown(ALT, 0);
        int contact = rig.contacts.keySet().iterator().next();
        rig.engine.keyDown(W, 0);

        rig.engine.moveHeldMouse(6, 0, 20, 100, 100);
        check(rig.contacts.size() == 2 && rig.contacts.get(contact)[0] == 98 && rig.touchUps == 1 && rig.taps == 0,
                "Screen edge did not restart from the same anchor or lost the leftover mouse motion");
        rig.engine.moveHeldMouse(5, 0, 20, 100, 100);
        check(rig.contacts.get(contact)[0] == 99 && rig.touchUps == 2 && rig.gateChanges == 1,
                "Second outward movement stopped, lifted another touch, or ended the physical key gate");
        rig.engine.moveHeldMouse(-10, 0, 20, 100, 100);
        check(rig.contacts.get(contact)[0] == 89 && rig.touchUps == 2, "Reversing from the edge restarted needlessly");
        MouseLookMotion frame = rig.engine.moveHeldMouseFrame(100, 0, 20, 100, 100);
        check(rig.contacts.get(contact)[0] == 100 && rig.touchUps == 3 && frame.remainingX() == 85
                        && frame.remainingY() == 0,
                "Large movement queued two restarts or lost the remaining travel");
        rig.engine.moveHeldMouse(-5, 0, 20, 100, 100);
        check(rig.contacts.get(contact)[0] == 95 && rig.touchUps == 3 && frame.remainingX() == 0,
                "Direction reversal failed to move away from the boundary");

        rig.engine.keyUp(ALT);
        check(rig.contacts.size() == 1 && rig.taps == 1 && rig.gateChanges == 2,
                "Only the physical key release should add a tap and finish the gate");
    }

    private static void mouseAtAnExactScreenEdgeStillMovesParallelToIt() {
        TestRig rig = new TestRig();
        InputEngine.Binding key = new InputEngine.Binding(ALT, 0, 50, false, false)
                .withMouseLookOnHold(InputEngine.MouseLookOnHold.DRAG_KEY);
        rig.engine.configure(List.of(key), null);
        rig.engine.keyDown(ALT, 0);
        int contact = rig.contacts.keySet().iterator().next();
        rig.engine.moveHeldMouse(-80, 26, 20, 100, 100);
        float[] point = rig.contacts.get(contact);
        check(point[0] == 0 && point[1] == 56 && rig.touchUps == 1,
                "An unavailable outward axis blocked available movement along the screen edge");
        rig.engine.moveHeldMouse(-200, 0, 20, 100, 100);
        check(rig.contacts.get(contact) == point && rig.touchUps == 1,
                "Unreachable outward motion repeatedly restarted the mouse contact");
        rig.engine.cancel();
        check(rig.contacts.isEmpty() && rig.taps == 0 && rig.gateChanges == 2,
                "Cancellation did not clean up an edge drag");
    }

    private static void fractionalDragAnchorsUseTheInjectedEdgePixel() {
        TestRig rig = new TestRig();
        for (int edge : new int[] {0, 99}) {
            float x = edge == 0 ? .0025f : .9875f;
            InputEngine.Binding key = new InputEngine.Binding(ALT, x, .5f, false, false)
                    .withMouseLookOnHold(InputEngine.MouseLookOnHold.DRAG_KEY);
            rig.engine.configureNormalized(List.of(key), null, 100, 100);
            rig.engine.keyDown(ALT, 0);
            int id = rig.contacts.keySet().iterator().next();
            int ups = rig.touchUps;
            rig.engine.moveHeldMouseFrame(edge == 0 ? -40 : 40, 12, Float.POSITIVE_INFINITY, 99, 99);
            float[] point = rig.contacts.get(id);
            check(point[0] == edge && point[1] == 62 && rig.touchUps == ups,
                    "A subpixel gap at the injected edge blocked movement along it");
            rig.engine.keyUp(ALT);
        }
    }

    private static void heldMouseCanTravelAcrossTheViewport() {
        TestRig rig = new TestRig();
        InputEngine.Binding key = new InputEngine.Binding(ALT, 70, 80, false, false)
                .withMouseLookOnHold(InputEngine.MouseLookOnHold.DRAG_KEY);
        rig.engine.configure(List.of(key), null);
        rig.engine.keyDown(ALT, 0);
        int id = rig.contacts.keySet().iterator().next();
        rig.engine.moveHeldMouseFrame(80, 40, Float.POSITIVE_INFINITY, 199, 199);
        check(rig.contacts.get(id)[0] == 150 && rig.contacts.get(id)[1] == 120 && rig.touchUps == 0,
                "Dragging from the key still hit a smaller region before the screen edge");
        rig.engine.moveHeldMouseFrame(70, 0, Float.POSITIVE_INFINITY, 199, 199);
        check(rig.contacts.get(id)[0] == 91 && rig.contacts.get(id)[1] == 80 && rig.touchUps == 1,
                "The screen edge did not restart from the mapped key and retain the excess motion");
    }

    private static void subpixelMouseMotionAccumulatesBeforeDispatch() {
        TestRig rig = new TestRig();
        rig.touchDown(1, 30, 30);
        MouseLookMotion motion = new MouseLookMotion(1, 30, 30);
        float[] point = rig.contacts.get(1);
        motion.move(rig, 0.2, 0, 20, 100, 100);
        motion.move(rig, 0.2, 0, 20, 100, 100);
        check(rig.contacts.get(1) == point, "Fractional motion dispatched while still in the same pixel");
        motion.move(rig, 0.2, 0, 20, 100, 100);
        check(Math.round(rig.contacts.get(1)[0]) == 31 && rig.touchUps == 0,
                "Fractional motion was lost between updates");
    }

    private static void mouseKeepsRemainderWhenReanchoringNeedsItsOwnFrame() {
        TestRig rig = new TestRig();
        rig.anchorMovesAfterRestart = false;
        rig.touchDown(1, 50, 50);
        MouseLookMotion motion = new MouseLookMotion(1, 50, 50);
        motion.move(rig, 27, 0, 20, 100, 100);
        check(rig.contacts.get(1)[0] == 50 && rig.touchUps == 1 && motion.remainingX() == 7,
                "Restart ran its remaining movement in the same frame or dropped it");
        motion.move(rig, motion.remainingX(), motion.remainingY(), 20, 100, 100);
        check(rig.contacts.get(1)[0] == 57 && rig.touchUps == 1 && motion.remainingX() == 0,
                "Next frame did not apply the motion left after the restart");
    }

    private static void checkInsideCircle(float[] point, float centerX, float centerY, float radius) {
        check(Math.hypot(point[0] - centerX, point[1] - centerY) <= radius + .0001,
                "The touch point was outside the configured circle");
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static final class Job {
        final long time;
        final Runnable action;
        boolean canceled;

        Job(long time, Runnable action) {
            this.time = time;
            this.action = action;
        }
    }

    private static final class TestRig implements InputEngine.Sink {
        final Map<Integer, float[]> contacts = new LinkedHashMap<>();
        final List<float[]> tapPoints = new ArrayList<>();
        final PriorityQueue<Job> jobs = new PriorityQueue<>(Comparator.comparingLong(job -> job.time));
        final InputEngine engine = new InputEngine(this, this::schedule);
        long clock;
        int taps;
        int toggles;
        int gateChanges;
        int touchUps;
        boolean anchorMovesAfterRestart = true;

        InputEngine.Joystick joystick(long delay) {
            return new InputEngine.Joystick(100, 100, 20, 40, true, delay);
        }

        InputEngine.Cancellation schedule(long delay, Runnable action) {
            Job job = new Job(clock + delay, action);
            jobs.add(job);
            return () -> job.canceled = true;
        }

        void advance(long elapsed) {
            long target = clock + elapsed;
            while (!jobs.isEmpty() && jobs.element().time <= target) {
                Job job = jobs.remove();
                clock = job.time;
                if (!job.canceled) {
                    job.action.run();
                }
            }
            clock = target;
        }

        void assertJoystick(int dx, int dy, int radius, int id) {
            float[] point = contacts.get(id);
            double scale = radius / Math.hypot(dx, dy);
            check(point != null && contacts.size() == 1, "Joystick changed contact ID");
            check(Math.abs(point[0] - 100 - dx * scale) < 0.001
                            && Math.abs(point[1] - 100 - dy * scale) < 0.001,
                    "Joystick direction or radius was incorrect");
        }

        @Override
        public void touchDown(int id, float x, float y) {
            check(contacts.put(id, new float[] {x, y}) == null, "Duplicate contact down");
        }

        @Override
        public void touchMove(int id, float x, float y) {
            check(contacts.replace(id, new float[] {x, y}) != null, "Unmatched contact move");
        }

        @Override
        public void touchUp(int id) {
            check(contacts.remove(id) != null, "Unmatched contact up");
            touchUps++;
        }

        @Override
        public boolean restartTouch(int id, float x, float y) {
            InputEngine.Sink.super.restartTouch(id, x, y);
            return anchorMovesAfterRestart;
        }

        @Override
        public void tap(float x, float y) {
            taps++;
            tapPoints.add(new float[] {x, y});
        }

        @Override
        public void toggleMouseVisibility() {
            toggles++;
        }

        @Override
        public void heldMouseLookChanged() {
            gateChanges++;
        }
    }
}
