package dev.codex.wasdoplus;

import java.util.ArrayList;
import java.util.List;

public final class VisiblePointerMotionTest {
    public static void main(String[] args) {
        centersAndMovesWithoutPhantomTouches();
        primaryUsesOneContactAtThePointer();
        ordinarySwipesStartAtThePointer();
        edgesReserveRoomForBothSwipeDirections();
        swipesRespectSystemInsetsAndDegenerateBounds();
        System.out.println("VisiblePointerMotion: 5 regression cases passed");
    }

    private static void centersAndMovesWithoutPhantomTouches() {
        Rig rig = new Rig();
        rig.pointer.center(1001, 500);
        near(rig.pointer.x(), 500.5f, "An odd width should retain the half-pixel center");
        near(rig.pointer.y(), 250, "Pointer did not center vertically");
        check(rig.pointer.move(-900, 1000), "Pointer failed to move to the display edge");
        near(rig.pointer.x(), 0, "Pointer passed the left edge");
        near(rig.pointer.y(), 499, "Pointer passed the bottom edge");
        check(!rig.pointer.move(-1, 1) && !rig.pointer.move(Double.NaN, 50),
                "An invalid or clamped move reported a visual change");
        check(rig.events.isEmpty(), "Pointer movement without a button generated a touch");
    }

    private static void primaryUsesOneContactAtThePointer() {
        Rig rig = new Rig();
        rig.pointer.center(1000, 500);
        rig.pointer.move(20, -15);
        rig.pointer.press();
        rig.pointer.press();
        rig.pointer.move(4, 8);
        rig.pointer.cancel();
        rig.pointer.release();
        rig.pointer.move(4, 8);
        check(rig.events.equals(List.of("down -4 520.0 235.0", "move -4 524.0 243.0", "up -4")),
                "Primary transitions did not preserve the contact at the visible position");

        rig.pointer.press();
        rig.pointer.center(600, 300);
        check(rig.events.get(4).equals("up -4"), "Centering an active pointer should lift first");
        near(rig.pointer.x(), 300, "Centering after a size change used the old width");
        near(rig.pointer.y(), 150, "Centering after a size change used the old height");
    }

    private static void ordinarySwipesStartAtThePointer() {
        Rig rig = new Rig();
        rig.pointer.center(1000, 500);
        rig.pointer.move(15, -10);
        List<WheelDragMotion.Drag> rules = rig.pointer.swipeRules();
        check(rules.size() == 2, "Both wheel directions should have a valid swipe");
        WheelDragMotion.Drag down = rules.get(0);
        WheelDragMotion.Drag up = rules.get(1);
        check(down.up && !up.up && down.durationMs == 130 && up.durationMs == 130,
                "Wheel rules used an unexpected direction or duration");
        near(down.startX, 515, "Swipe did not use the current horizontal position");
        near(up.endX, 515, "Swipe should remain vertical");
        near(down.startY, 240, "Downward finger swipe did not begin at the cursor");
        near(down.endY, 320, "Positive wheel should make the finger move down");
        near(up.startY, 240, "Upward finger swipe did not begin at the cursor");
        near(up.endY, 160, "Negative wheel should make the finger move up");
        check(rig.events.isEmpty(), "Constructing a swipe should not inject a touch");
    }

    private static void edgesReserveRoomForBothSwipeDirections() {
        Rig rig = new Rig();
        rig.pointer.center(1000, 600);
        rig.pointer.move(0, 290);
        List<WheelDragMotion.Drag> rules = rig.pointer.swipeRules();
        WheelDragMotion.Drag down = rules.get(0);
        near(down.startY, 544, "The lower edge should shift the start only as far as necessary");
        near(down.endY, 584, "The lower edge should still leave a 40px swipe");
        near(rules.get(1).startY, 584, "An upward swipe should use the nearest safe starting point");

        rig.pointer.move(0, -1000);
        rules = rig.pointer.swipeRules();
        WheelDragMotion.Drag up = rules.get(1);
        near(up.startY, 55, "The upper edge should shift the start only as far as necessary");
        near(up.endY, 15, "The upper edge should still leave a 40px swipe");
    }

    private static void swipesRespectSystemInsetsAndDegenerateBounds() {
        Rig rig = new Rig();
        rig.pointer.center(1000, 600);
        rig.pointer.move(1000, 1000);
        List<WheelDragMotion.Drag> rules = rig.pointer.swipeRules(30, 70, 50, 90);
        near(rules.get(0).startX, 949, "The cursor was not moved clear of the right inset");
        near(rules.get(0).endY, 509, "The downward swipe crossed the bottom system inset");
        check(rules.get(1).endY >= 70, "The upward swipe crossed the top system inset");

        rig.pointer.center(12, 24);
        rules = rig.pointer.swipeRules(0, 10, 0, 10);
        near(rules.get(0).endY - rules.get(0).startY, 3, "A tiny screen should use its available travel");
        rig.pointer.center(1, 1);
        check(rig.pointer.swipeRules().isEmpty(), "A zero-length swipe should never be returned");
    }

    private static void near(float actual, float expected, String message) {
        check(Math.abs(actual - expected) < .001f, message + ": " + actual);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static final class Rig implements InputEngine.Sink {
        final List<String> events = new ArrayList<>();
        final VisiblePointerMotion pointer = new VisiblePointerMotion(this);

        @Override
        public void touchDown(int id, float x, float y) { events.add("down " + id + " " + x + " " + y); }

        @Override
        public void touchMove(int id, float x, float y) { events.add("move " + id + " " + x + " " + y); }

        @Override
        public void touchUp(int id) { events.add("up " + id); }

        @Override
        public void tap(float x, float y) { throw new AssertionError("Unexpected tap"); }

        @Override
        public void toggleMouseVisibility() { throw new AssertionError("Unexpected visibility toggle"); }
    }
}
