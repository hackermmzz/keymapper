package dev.codex.wasdoplus;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/** Translates physical key transitions into contacts. All calls run on one event loop. */
public final class InputEngine {
    public interface Sink {
        void touchDown(int id, float x, float y);
        void touchMove(int id, float x, float y);
        default void moveJoystick(int id, float x, float y) { touchMove(id, x, y); }
        void touchUp(int id);
        /** Returns whether a move from the new anchor can be sent in the same frame. */
        default boolean restartTouch(int id, float x, float y) {
            touchUp(id);
            touchDown(id, x, y);
            return true;
        }
        void tap(float x, float y);
        default void repeatTap(int id, float x, float y) { tap(x, y); }
        default void buttonDown(int id, float x, float y) { touchDown(id, x, y); }
        default void buttonTap(float x, float y, float centerX, float centerY) { tap(x, y); }
        default void repeatButtonTap(int id, float x, float y, float centerX, float centerY) { repeatTap(id, x, y); }
        default void cancelRepeatTaps(int id) {}
        void toggleMouseVisibility();
        default void toggleMouseVisibility(int keyCode) { toggleMouseVisibility(); }

        default void heldMouseLookChanged() {}
    }

    @FunctionalInterface
    public interface Scheduler {
        /** Posts the action after the given delay on the engine's event loop. */
        Cancellation schedule(long delayMillis, Runnable action);
    }

    @FunctionalInterface
    public interface Cancellation {
        void cancel();
    }

    public enum PressTiming {
        IMMEDIATE, LONG_PRESS, DOUBLE_PRESS
    }

    public enum MouseLookOnHold {
        OFF, LOOK_REGION, DRAG_KEY
    }

    public static final class Binding {
        public static final int DEFAULT_TURBO_DELAY_MS = 400;
        public static final int DEFAULT_TURBO_INTERVAL_MS = 50;
        public static final int DEFAULT_LONG_PRESS_MS = 400;
        public static final int DEFAULT_DOUBLE_PRESS_MS = 250;

        public final int keyCode;
        public final float x;
        public final float y;
        public final boolean tapOnRelease;
        public final boolean toggleMouseOnPress;
        public final boolean tapOnPress;
        public final long repeatTapIntervalMs;
        public final long repeatTapInitialDelayMs;
        public final boolean releaseOnly;
        public final PressTiming pressTiming;
        public final long timingMs;
        public final MouseLookOnHold mouseLookOnHold;
        private final float touchRadius;

        public Binding(int keyCode, float x, float y, boolean tapOnRelease,
                boolean toggleMouseOnPress) {
            this(keyCode, x, y, tapOnRelease, toggleMouseOnPress, false);
        }

        public Binding(int keyCode, float x, float y, boolean tapOnRelease,
                boolean toggleMouseOnPress, boolean tapOnPress) {
            this(keyCode, x, y, tapOnRelease, toggleMouseOnPress, tapOnPress, 0);
        }

        public Binding(int keyCode, float x, float y, boolean tapOnRelease,
                boolean toggleMouseOnPress, boolean tapOnPress, long repeatTapIntervalMs) {
            this(keyCode, x, y, tapOnRelease, toggleMouseOnPress, tapOnPress, repeatTapIntervalMs,
                    DEFAULT_TURBO_DELAY_MS);
        }

        public Binding(int keyCode, float x, float y, boolean tapOnRelease,
                boolean toggleMouseOnPress, boolean tapOnPress, long repeatTapIntervalMs,
                long repeatTapInitialDelayMs) {
            this(keyCode, x, y, tapOnRelease, toggleMouseOnPress, tapOnPress, repeatTapIntervalMs,
                    repeatTapInitialDelayMs, false);
        }

        public Binding(int keyCode, float x, float y, boolean tapOnRelease,
                boolean toggleMouseOnPress, boolean tapOnPress, long repeatTapIntervalMs,
                long repeatTapInitialDelayMs, boolean releaseOnly) {
            this(keyCode, x, y, tapOnRelease, toggleMouseOnPress, tapOnPress, repeatTapIntervalMs,
                    repeatTapInitialDelayMs, releaseOnly, PressTiming.IMMEDIATE, 0, MouseLookOnHold.OFF, 0);
        }

        private Binding(int keyCode, float x, float y, boolean tapOnRelease,
                boolean toggleMouseOnPress, boolean tapOnPress, long repeatTapIntervalMs,
                long repeatTapInitialDelayMs, boolean releaseOnly, PressTiming pressTiming,
                long timingMs, MouseLookOnHold mouseLookOnHold, float touchRadius) {
            requireFinite(x, y);
            if (!Float.isFinite(touchRadius) || touchRadius < 0) {
                throw new IllegalArgumentException("Invalid button touch radius");
            }
            if (repeatTapIntervalMs < 0 || repeatTapInitialDelayMs < 0
                    || (repeatTapIntervalMs > 0 && !tapOnPress)) {
                throw new IllegalArgumentException("Invalid repeat timing or binding mode");
            }
            Objects.requireNonNull(pressTiming);
            if (timingMs < 0 || (pressTiming != PressTiming.IMMEDIATE && (releaseOnly || timingMs == 0))) {
                throw new IllegalArgumentException("Invalid delay or combination for delayed press");
            }
            Objects.requireNonNull(mouseLookOnHold);
            if (mouseLookOnHold == MouseLookOnHold.DRAG_KEY
                    && (tapOnPress || releaseOnly || pressTiming != PressTiming.IMMEDIATE)) {
                throw new IllegalArgumentException("Mouse drag requires an immediate hold contact");
            }
            this.keyCode = keyCode;
            this.x = x;
            this.y = y;
            this.tapOnRelease = tapOnRelease;
            this.toggleMouseOnPress = toggleMouseOnPress;
            this.tapOnPress = tapOnPress;
            this.repeatTapIntervalMs = repeatTapIntervalMs;
            this.repeatTapInitialDelayMs = repeatTapInitialDelayMs;
            this.releaseOnly = releaseOnly;
            this.pressTiming = pressTiming;
            this.timingMs = timingMs;
            this.mouseLookOnHold = mouseLookOnHold;
            this.touchRadius = touchRadius;
        }

        public Binding at(float x, float y) {
            return new Binding(keyCode, x, y, tapOnRelease, toggleMouseOnPress, tapOnPress,
                    repeatTapIntervalMs, repeatTapInitialDelayMs, releaseOnly, pressTiming, timingMs, mouseLookOnHold, touchRadius);
        }

        public Binding withTiming(PressTiming pressTiming, long timingMs) {
            return new Binding(keyCode, x, y, tapOnRelease, toggleMouseOnPress, tapOnPress,
                    repeatTapIntervalMs, repeatTapInitialDelayMs, releaseOnly, pressTiming, timingMs, mouseLookOnHold, touchRadius);
        }

        public Binding withMouseLookOnHold(MouseLookOnHold mouseLookOnHold) {
            return new Binding(keyCode, x, y, tapOnRelease, toggleMouseOnPress, tapOnPress,
                    repeatTapIntervalMs, repeatTapInitialDelayMs, releaseOnly, pressTiming, timingMs, mouseLookOnHold, touchRadius);
        }

        Binding withTouchRadius(float touchRadius) {
            return new Binding(keyCode, x, y, tapOnRelease, toggleMouseOnPress, tapOnPress,
                    repeatTapIntervalMs, repeatTapInitialDelayMs, releaseOnly, pressTiming, timingMs, mouseLookOnHold, touchRadius);
        }

        private TouchPoint sampleTouchPoint() {
            ThreadLocalRandom random = ThreadLocalRandom.current();
            double angle = random.nextDouble(2 * Math.PI);
            // The square root gives equal probability to equal areas of the disk.
            double distance = touchRadius * Math.sqrt(random.nextDouble());
            return new TouchPoint((float) (x + distance * Math.cos(angle)),
                    (float) (y + distance * Math.sin(angle)));
        }
    }

    private static final class TouchPoint {
        final float x;
        final float y;

        TouchPoint(float x, float y) {
            this.x = x;
            this.y = y;
        }
    }

    public static final class Joystick {
        public static final int KEY_W = 51;
        public static final int KEY_A = 29;
        public static final int KEY_S = 47;
        public static final int KEY_D = 32;
        public static final int NO_SPRINT_KEY = -1;

        public final float centerX;
        public final float centerY;
        public final float innerRadius;
        public final float outerRadius;
        public final boolean outerEnabled;
        public final long outerDelayMs;
        public final int upKey;
        public final int leftKey;
        public final int downKey;
        public final int rightKey;
        public final int sprintKey;

        public Joystick(float centerX, float centerY, float innerRadius, float outerRadius,
                boolean outerEnabled, long outerDelayMs) {
            this(centerX, centerY, innerRadius, outerRadius, outerEnabled, outerDelayMs,
                    NO_SPRINT_KEY);
        }

        public Joystick(float centerX, float centerY, float innerRadius, float outerRadius,
                boolean outerEnabled, long outerDelayMs, int sprintKey) {
            this(centerX, centerY, innerRadius, outerRadius, outerEnabled, outerDelayMs,
                    KEY_W, KEY_A, KEY_S, KEY_D, sprintKey);
        }

        public Joystick(float centerX, float centerY, float innerRadius, float outerRadius,
                boolean outerEnabled, long outerDelayMs, int upKey, int leftKey, int downKey,
                int rightKey) {
            this(centerX, centerY, innerRadius, outerRadius, outerEnabled, outerDelayMs,
                    upKey, leftKey, downKey, rightKey, NO_SPRINT_KEY);
        }

        public Joystick(float centerX, float centerY, float innerRadius, float outerRadius,
                boolean outerEnabled, long outerDelayMs, int upKey, int leftKey, int downKey,
                int rightKey, int sprintKey) {
            requireFinite(centerX, centerY);
            requireFinite(innerRadius, outerRadius);
            if (innerRadius <= 0 || outerRadius < innerRadius || outerDelayMs < 0) {
                throw new IllegalArgumentException("Invalid joystick radius or delay");
            }
            if (upKey == leftKey || upKey == downKey || upKey == rightKey
                    || leftKey == downKey || leftKey == rightKey || downKey == rightKey) {
                throw new IllegalArgumentException("Joystick direction keys must be distinct");
            }
            this.centerX = centerX;
            this.centerY = centerY;
            this.innerRadius = innerRadius;
            this.outerRadius = outerRadius;
            this.outerEnabled = outerEnabled;
            this.outerDelayMs = outerDelayMs;
            this.upKey = upKey;
            this.leftKey = leftKey;
            this.downKey = downKey;
            this.rightKey = rightKey;
            this.sprintKey = sprintKey;
        }

        private boolean handles(int keyCode) {
            return keyCode == upKey || keyCode == leftKey || keyCode == downKey || keyCode == rightKey
                    || (sprintKey != NO_SPRINT_KEY && keyCode == sprintKey);
        }
    }

    private static final class ActiveButton {
        private final Binding binding;
        private int contactId;
        private int repeatId;
        private MouseLookMotion mouseDrag;
        private boolean held = true;
        private Cancellation pendingAction;

        private ActiveButton(Binding binding) {
            this.binding = binding;
        }
    }

    private static final class DoublePressWindow {
        private Cancellation expiration;
    }

    private static final float DIAGONAL_SCALE = (float) (1 / Math.sqrt(2));

    private final Sink sink;
    private final Scheduler scheduler;
    private final Set<Integer> heldKeys = new HashSet<>();
    private final BitSet contactIds = new BitSet();
    private final Map<Integer, List<ActiveButton>> activeButtons = new LinkedHashMap<>();
    private final Map<Binding, DoublePressWindow> doublePressWindows = new LinkedHashMap<>();

    private Map<Integer, List<Binding>> bindings = new LinkedHashMap<>();
    private ActiveButton mouseLookButton;
    private Joystick joystick;
    private int joystickId;
    private float joystickX;
    private float joystickY;
    private int lastHorizontalKey;
    private int lastVerticalKey;
    private boolean outerReady;
    private Cancellation pendingOuter;
    private long outerGeneration;

    public InputEngine(Sink sink, Scheduler scheduler) {
        this.sink = Objects.requireNonNull(sink);
        this.scheduler = Objects.requireNonNull(scheduler);
    }

    /** Scales layout positions and joystick radii to screen pixels. Button touch radii are already in pixels. */
    void configureNormalized(List<Binding> newBindings, Joystick newJoystick, int width, int height) {
        List<Binding> scaled = new ArrayList<>(newBindings.size());
        for (Binding binding : newBindings) {
            float x = Math.max(0, Math.min(width - 1, binding.x * width));
            float y = Math.max(0, Math.min(height - 1, binding.y * height));
            scaled.add(binding.at(x, y));
        }
        Joystick dial = newJoystick;
        if (dial != null) {
            int shortSide = Math.min(width, height);
            dial = new Joystick(dial.centerX * width, dial.centerY * height,
                    dial.innerRadius * shortSide, dial.outerRadius * shortSide, dial.outerEnabled,
                    dial.outerDelayMs, dial.upKey, dial.leftKey, dial.downKey, dial.rightKey, dial.sprintKey);
        }
        configure(scaled, dial);
    }

    /** Releases active contacts before swapping in a snapshot of the new configuration. */
    public void configure(List<Binding> newBindings, Joystick newJoystick) {
        Map<Integer, List<Binding>> indexedBindings = new LinkedHashMap<>();
        for (Binding binding : newBindings) {
            // Held drags start on whole pixels in TouchSink. A fractional gap at the edge
            // would otherwise clip motion along the edge when the mouse also moves outwards.
            boolean drag = binding.mouseLookOnHold == MouseLookOnHold.DRAG_KEY;
            // Each configured occurrence gets its own double-press window.
            indexedBindings.computeIfAbsent(binding.keyCode, ignored -> new ArrayList<>())
                    .add(drag ? binding.at(Math.round(binding.x), Math.round(binding.y))
                            : binding.at(binding.x, binding.y));
        }
        cancel();
        bindings = indexedBindings;
        joystick = newJoystick;
    }

    public boolean handlesKey(int keyCode) {
        return bindings.containsKey(keyCode) || (joystick != null && joystick.handles(keyCode));
    }

    public MouseLookOnHold heldMouseLook() {
        return mouseLookButton == null ? MouseLookOnHold.OFF : mouseLookButton.binding.mouseLookOnHold;
    }

    /** Moves the held key's contact with screen-pixel deltas and inclusive screen bounds. */
    public boolean moveHeldMouse(double dx, double dy, float radius, float maxX, float maxY) {
        return moveHeldMouseFrame(dx, dy, radius, maxX, maxY) != null;
    }

    MouseLookMotion moveHeldMouseFrame(double dx, double dy, float radius, float maxX, float maxY) {
        ActiveButton button = mouseLookButton;
        if (button == null || button.binding.mouseLookOnHold != MouseLookOnHold.DRAG_KEY) return null;

        requireFinite(maxX, maxY);
        if (!Double.isFinite(dx) || !Double.isFinite(dy) || !(radius > 0) || maxX < 0 || maxY < 0) {
            throw new IllegalArgumentException("Invalid mouse drag bounds or radius");
        }
        if (button.mouseDrag == null) button.mouseDrag = new MouseLookMotion(button.contactId, button.binding.x, button.binding.y);
        button.mouseDrag.move(sink, dx, dy, radius, maxX, maxY);
        return button.mouseDrag;
    }

    public boolean keyDown(int keyCode, int repeatCount) {
        if (!handlesKey(keyCode)) {
            return false;
        }
        if (repeatCount > 0 || !heldKeys.add(keyCode)) {
            return true;
        }
        pressButtons(keyCode);
        if (joystick != null && joystick.handles(keyCode)) {
            if (keyCode == joystick.leftKey || keyCode == joystick.rightKey) {
                lastHorizontalKey = keyCode;
            } else if (keyCode == joystick.upKey || keyCode == joystick.downKey) {
                lastVerticalKey = keyCode;
            }
            if (keyCode == joystick.upKey) {
                armOuterRing();
            }
            updateJoystick();
        }
        updateHeldMouseLook();
        return true;
    }

    public boolean keyUp(int keyCode) {
        return keyUp(keyCode, false);
    }

    public boolean keyUp(int keyCode, boolean canceled) {
        if (!handlesKey(keyCode)) {
            return false;
        }
        if (!heldKeys.remove(keyCode)) {
            return true;
        }
        List<ActiveButton> buttons = activeButtons.remove(keyCode);
        releaseButtons(buttons);
        if (joystick != null && joystick.handles(keyCode)) {
            if (keyCode == joystick.upKey) {
                resetOuterRing();
            }
            updateJoystick();
        }
        if (buttons != null) {
            for (ActiveButton button : buttons) {
                Binding binding = button.binding;
                if (canceled) {
                    cancelDoublePressWindow(binding);
                } else if (binding.tapOnRelease) {
                    tapButton(binding);
                }
            }
        }
        updateHeldMouseLook();
        return true;
    }

    /** Resets physical-key state and releases every contact without generating release taps. */
    public void cancel() {
        resetOuterRing();
        heldKeys.clear();
        lastHorizontalKey = 0;
        lastVerticalKey = 0;
        for (DoublePressWindow window : doublePressWindows.values()) {
            window.expiration.cancel();
        }
        doublePressWindows.clear();
        for (List<ActiveButton> buttons : activeButtons.values()) {
            releaseButtons(buttons);
        }
        activeButtons.clear();
        releaseJoystick();
        updateHeldMouseLook();
    }

    private void updateHeldMouseLook() {
        ActiveButton next = null;
        // Active keys retain press order. The last eligible binding wins, including ties on one key.
        for (List<ActiveButton> buttons : activeButtons.values()) {
            for (ActiveButton button : buttons) {
                if (button.binding.mouseLookOnHold != MouseLookOnHold.OFF) next = button;
            }
        }
        if (next != mouseLookButton) {
            mouseLookButton = next;
            sink.heldMouseLookChanged();
        }
    }

    private void pressButtons(int keyCode) {
        List<Binding> matching = bindings.get(keyCode);
        if (matching == null) {
            return;
        }
        List<ActiveButton> buttons = new ArrayList<>(matching.size());
        activeButtons.put(keyCode, buttons);
        boolean toggleMouse = false;
        for (Binding binding : matching) {
            ActiveButton button = new ActiveButton(binding);
            buttons.add(button);
            toggleMouse |= binding.toggleMouseOnPress;
            if (binding.releaseOnly) {
                continue;
            }
            switch (binding.pressTiming) {
                case LONG_PRESS:
                    button.pendingAction = scheduler.schedule(binding.timingMs, () -> {
                        if (button.held) {
                            button.pendingAction = null;
                            startButton(button);
                        }
                    });
                    break;
                case DOUBLE_PRESS:
                    if (advanceDoublePress(binding)) startButton(button);
                    break;
                case IMMEDIATE:
                    startButton(button);
                    break;
            }
        }
        if (toggleMouse) {
            sink.toggleMouseVisibility(keyCode);
        }
    }

    private void startButton(ActiveButton button) {
        Binding binding = button.binding;
        if (binding.tapOnPress) {
            tapButton(binding);
            if (binding.repeatTapIntervalMs > 0) {
                button.repeatId = allocateId();
                scheduleRepeat(button, binding.repeatTapInitialDelayMs);
            }
        } else {
            button.contactId = allocateId();
            if (binding.touchRadius == 0 || binding.mouseLookOnHold == MouseLookOnHold.DRAG_KEY) {
                sink.touchDown(button.contactId, binding.x, binding.y);
            } else {
                TouchPoint point = binding.sampleTouchPoint();
                sink.buttonDown(button.contactId, point.x, point.y);
            }
        }
    }

    private void tapButton(Binding binding) {
        if (binding.touchRadius == 0) {
            sink.tap(binding.x, binding.y);
        } else {
            TouchPoint point = binding.sampleTouchPoint();
            sink.buttonTap(point.x, point.y, binding.x, binding.y);
        }
    }

    private boolean advanceDoublePress(Binding binding) {
        if (cancelDoublePressWindow(binding)) return true;
        DoublePressWindow window = new DoublePressWindow();
        doublePressWindows.put(binding, window);
        window.expiration = scheduler.schedule(binding.timingMs, () -> doublePressWindows.remove(binding, window));
        return false;
    }

    private boolean cancelDoublePressWindow(Binding binding) {
        DoublePressWindow window = doublePressWindows.remove(binding);
        if (window == null) return false;
        window.expiration.cancel();
        return true;
    }

    private void scheduleRepeat(ActiveButton button, long delayMs) {
        Binding binding = button.binding;
        button.pendingAction = scheduler.schedule(delayMs, () -> {
            if (button.held) {
                if (binding.touchRadius == 0) {
                    sink.repeatTap(button.repeatId, binding.x, binding.y);
                } else {
                    TouchPoint point = binding.sampleTouchPoint();
                    sink.repeatButtonTap(button.repeatId, point.x, point.y, binding.x, binding.y);
                }
                scheduleRepeat(button, binding.repeatTapIntervalMs);
            }
        });
    }

    private void releaseButtons(List<ActiveButton> buttons) {
        if (buttons == null) {
            return;
        }
        for (ActiveButton button : buttons) {
            button.held = false;
            if (button.pendingAction != null) {
                button.pendingAction.cancel();
            }
            if (button.contactId != 0) {
                releaseId(button.contactId);
            }
            if (button.repeatId != 0) {
                sink.cancelRepeatTaps(button.repeatId);
                contactIds.clear(button.repeatId);
            }
        }
    }

    private void armOuterRing() {
        if (!joystick.outerEnabled) {
            return;
        }
        if (joystick.outerDelayMs == 0) {
            outerReady = true;
            return;
        }
        long generation = ++outerGeneration;
        pendingOuter = scheduler.schedule(joystick.outerDelayMs, () -> {
            if (generation == outerGeneration && heldKeys.contains(joystick.upKey)) {
                pendingOuter = null;
                outerReady = true;
                updateJoystick();
            }
        });
    }

    private void resetOuterRing() {
        outerGeneration++;
        if (pendingOuter != null) {
            pendingOuter.cancel();
            pendingOuter = null;
        }
        outerReady = false;
    }

    private void updateJoystick() {
        int horizontal = direction(joystick.leftKey, joystick.rightKey, lastHorizontalKey);
        int vertical = direction(joystick.upKey, joystick.downKey, lastVerticalKey);
        if (horizontal == 0 && vertical == 0) {
            releaseJoystick();
            return;
        }
        boolean manualSprint = joystick.sprintKey != Joystick.NO_SPRINT_KEY
                && heldKeys.contains(joystick.sprintKey);
        boolean useOuterRadius = manualSprint || (outerReady && vertical < 0);
        float radius = useOuterRadius ? joystick.outerRadius : joystick.innerRadius;
        float scale = horizontal != 0 && vertical != 0 ? radius * DIAGONAL_SCALE : radius;
        float x = joystick.centerX + horizontal * scale;
        float y = joystick.centerY + vertical * scale;
        if (joystickId == 0) {
            joystickId = allocateId();
            joystickX = joystick.centerX;
            joystickY = joystick.centerY;
            sink.touchDown(joystickId, joystickX, joystickY);
        }
        if (x != joystickX || y != joystickY) {
            joystickX = x;
            joystickY = y;
            sink.moveJoystick(joystickId, x, y);
        }
    }

    private int direction(int negativeKey, int positiveKey, int lastKey) {
        boolean negative = heldKeys.contains(negativeKey);
        boolean positive = heldKeys.contains(positiveKey);
        if (negative && (!positive || lastKey == negativeKey)) {
            return -1;
        }
        return positive ? 1 : 0;
    }

    private void releaseJoystick() {
        if (joystickId != 0) {
            releaseId(joystickId);
            joystickId = 0;
        }
    }

    private int allocateId() {
        int id = contactIds.nextClearBit(1);
        contactIds.set(id);
        return id;
    }

    private void releaseId(int id) {
        sink.touchUp(id);
        contactIds.clear(id);
    }

    private static void requireFinite(float x, float y) {
        if (!Float.isFinite(x) || !Float.isFinite(y)) {
            throw new IllegalArgumentException("Coordinates and radii must be finite");
        }
    }
}
