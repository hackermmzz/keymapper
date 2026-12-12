package dev.codex.wasdoplus;

import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Owns a single synthetic touchscreen stream and serializes its Binder transactions. */
final class TouchDispatcher {
    private static final int MAX_POINTERS = 16;
    private static final long TAP_DURATION_MS = 36;
    private static final long JOYSTICK_SETTLE_MS = 9;
    private static final float JOYSTICK_APPROACH_PX = 0.5f;

    private enum Kind { DOWN, MOVE, JOYSTICK_MOVE, UP, TAP, REPEAT_TAP, RESTART }

    private static final class Operation {
        final Kind kind;
        final int id;
        final float x;
        final float y;
        final float anchorX;
        final float anchorY;

        Operation(Kind kind, int id, float x, float y) {
            this(kind, id, x, y, x, y);
        }

        Operation(Kind kind, int id, float x, float y, float anchorX, float anchorY) {
            this.kind = kind;
            this.id = id;
            this.x = x;
            this.y = y;
            this.anchorX = anchorX;
            this.anchorY = anchorY;
        }

        boolean matchesTap(float x, float y, float anchorX, float anchorY) {
            return (this.x == x && this.y == y) || (this.anchorX == anchorX && this.anchorY == anchorY);
        }
    }

    private static final class Pointer {
        final int id;
        final long releaseAt;
        final float anchorX;
        final float anchorY;
        float x;
        float y;
        float settledX;
        float settledY;
        long settleAt;

        Pointer(int id, Operation op, long releaseAt) {
            this.id = id;
            this.x = op.x;
            this.y = op.y;
            this.anchorX = op.anchorX;
            this.anchorY = op.anchorY;
            this.releaseAt = releaseAt;
        }
    }

    private final ShizukuBackend backend;
    private final Handler handler;
    private final Runnable onLostContacts;
    private final Runnable beforeFrame;
    private final HandlerThread dispatchThread = new HandlerThread("wasdo-touch-dispatch");
    private final Handler dispatch;
    private final ArrayDeque<Operation> pending = new ArrayDeque<>();
    private final Map<Integer, Operation> trailingMoves = new HashMap<>();
    private final LinkedHashMap<Integer, Pointer> active = new LinkedHashMap<>();
    private final MotionEvent.PointerProperties[] eventProperties = new MotionEvent.PointerProperties[MAX_POINTERS];
    private final MotionEvent.PointerCoords[] eventCoords = new MotionEvent.PointerCoords[MAX_POINTERS];
    private final Runnable drainTask = this::drain;
    private final Runnable timedWork = this::onTimedWorkDue;

    private boolean posted;
    private boolean collecting;
    private boolean inFlight;
    private boolean frameRequested;
    private boolean cancelRequested;
    private boolean closed;
    private volatile long generation;
    private int targetUid = -1;
    private long downTime;
    private long scheduledWorkAt = Long.MAX_VALUE;

    // Only the dispatch thread accesses the events already accepted by Android.
    private MotionEvent accepted;
    private int acceptedUid = -1;
    private boolean deferredCancellation;

    TouchDispatcher(ShizukuBackend backend, Handler handler, Runnable onLostContacts, Runnable beforeFrame) {
        this.backend = backend;
        this.handler = handler;
        this.onLostContacts = onLostContacts;
        this.beforeFrame = beforeFrame;
        for (int i = 0; i < MAX_POINTERS; i++) {
            eventProperties[i] = new MotionEvent.PointerProperties();
            eventProperties[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
            eventCoords[i] = new MotionEvent.PointerCoords();
        }
        dispatchThread.start();
        dispatch = new Handler(dispatchThread.getLooper());
    }

    void setTargetUid(int uid) {
        if (targetUid == uid) return;
        releaseAll();
        targetUid = uid;
    }

    void requestFrame() {
        if (closed) return;
        frameRequested = true;
        scheduleDrain();
    }

    // A timer is already running on the input looper. Let any pending drain
    // or in-flight completion pick up this request, otherwise collect it now.
    void requestFrameNow() {
        if (closed) return;
        frameRequested = true;
        if (canDrain()) drain();
    }

    void down(int id, float x, float y) { enqueue(new Operation(Kind.DOWN, id, x, y)); }
    void move(int id, float x, float y) { enqueue(new Operation(Kind.MOVE, id, x, y)); }
    void moveJoystick(int id, float x, float y) { enqueue(new Operation(Kind.JOYSTICK_MOVE, id, x, y)); }
    void tap(float x, float y) { tap(x, y, x, y); }

    void tap(float x, float y, float anchorX, float anchorY) {
        enqueue(new Operation(Kind.TAP, 0, x, y, anchorX, anchorY));
    }

    void repeatTap(int id, float x, float y) {
        repeatTap(id, x, y, x, y);
    }

    void repeatTap(int id, float x, float y, float anchorX, float anchorY) {
        Operation repeat = new Operation(Kind.REPEAT_TAP, id, x, y, anchorX, anchorY);
        if (!canStartTap(repeat, SystemClock.uptimeMillis())) return;
        for (Operation op : pending) {
            if ((op.kind == Kind.TAP || op.kind == Kind.REPEAT_TAP) && op.matchesTap(x, y, anchorX, anchorY)) return;
        }
        enqueue(repeat);
    }

    void cancelRepeatTaps(int id) {
        pending.removeIf(operation -> operation.kind == Kind.REPEAT_TAP && operation.id == id);
    }

    void up(int id) {
        // A physical release cancels any rebasing down that hasn't been sent yet.
        boolean discarding = false;
        Iterator<Operation> ops = pending.iterator();
        while (ops.hasNext()) {
            Operation op = ops.next();
            if (op.id != id) continue;
            if (op.kind == Kind.RESTART) {
                discarding = true;
                ops.remove();
            } else if (discarding && op.kind == Kind.MOVE) {
                ops.remove();
                trailingMoves.remove(id, op);
            }
        }
        enqueue(new Operation(Kind.UP, id, 0, 0));
    }

    void interruptContact(int id) {
        pending.removeIf(operation -> operation.id == id);
        trailingMoves.remove(id);
        if (active.containsKey(id)) enqueue(new Operation(Kind.UP, id, 0, 0));
    }

    boolean restart(int id, float x, float y) {
        if (closed) return false;
        enqueue(new Operation(Kind.RESTART, id, x, y));
        return true;
    }

    void releaseAll() {
        if (closed) return;
        generation++;
        clearPlan();
        cancelRequested = true;
        scheduleDrain();
    }

    void retryCancellation() {
        if (closed) return;
        dispatch.post(() -> {
            if (deferredCancellation) cancelRemote();
        });
    }

    void close() { close(() -> {}); }

    void close(Runnable afterReleasing) {
        if (closed) {
            handler.post(afterReleasing);
            return;
        }
        closed = true;
        generation++;
        clearPlan();
        handler.removeCallbacks(drainTask);
        dispatch.post(() -> {
            cancelRemote();
            forgetAccepted();
            dispatchThread.quitSafely();
            handler.post(afterReleasing);
        });
    }

    private void clearPlan() {
        active.clear();
        pending.clear();
        trailingMoves.clear();
        frameRequested = false;
        downTime = 0;
        if (scheduledWorkAt != Long.MAX_VALUE) {
            handler.removeCallbacks(timedWork);
            scheduledWorkAt = Long.MAX_VALUE;
        }
    }

    private void enqueue(Operation operation) {
        if (closed || targetUid < 0) return;
        if (operation.kind == Kind.MOVE) {
            Operation old = trailingMoves.put(operation.id, operation);
            if (old != null) pending.removeLastOccurrence(old);
        } else {
            trailingMoves.clear();
        }
        pending.addLast(operation);
        scheduleDrain();
    }

    private boolean canDrain() {
        return !closed && !posted && !collecting && !inFlight;
    }

    private void scheduleDrain() {
        if (!canDrain() || (!cancelRequested && !frameRequested && pending.isEmpty())) return;
        posted = true;
        handler.post(drainTask);
    }

    private void drain() {
        posted = false;
        if (closed || inFlight) return;
        frameRequested = false;
        collecting = true;
        try {
            beforeFrame.run();
        } finally {
            collecting = false;
        }
        if (closed) return;
        boolean cancelBefore = cancelRequested;
        cancelRequested = false;
        long now = SystemClock.uptimeMillis();
        List<MotionEvent> events = new ArrayList<>();
        expireTaps(now, events);
        applyOperations(now, events);
        scheduleTimedWork();
        if (cancelBefore || !events.isEmpty()) {
            int uid = targetUid;
            long batchGeneration = generation;
            inFlight = true;
            dispatch.post(() -> send(events, uid, cancelBefore, batchGeneration));
        } else if (frameRequested) {
            scheduleDrain();
        }
    }

    private void expireTaps(long now, List<MotionEvent> events) {
        List<Integer> expired = null;
        for (Map.Entry<Integer, Pointer> entry : active.entrySet()) {
            long releaseAt = entry.getValue().releaseAt;
            if (releaseAt != 0 && releaseAt <= now) {
                if (expired == null) expired = new ArrayList<>();
                expired.add(entry.getKey());
            }
        }
        if (expired == null) return;
        for (int id : expired) finish(id, now, events);
    }

    private void applyOperations(long now, List<MotionEvent> events) {
        ArrayDeque<Operation> waitingTaps = null;
        boolean moving = false;
        while (!pending.isEmpty()) {
            Operation op = pending.removeFirst();
            Pointer pointer = active.get(op.id);
            if (op.kind == Kind.MOVE) {
                trailingMoves.remove(op.id, op);
                if (pointer != null && (pointer.x != op.x || pointer.y != op.y)) {
                    pointer.x = op.x;
                    pointer.y = op.y;
                    moving = true;
                }
                continue;
            }
            if (op.kind == Kind.JOYSTICK_MOVE) {
                if (pointer != null && updateJoystick(pointer, op.x, op.y, now)) {
                    events.add(event(now, MotionEvent.ACTION_MOVE, -1));
                    moving = false;
                }
                continue;
            }
            if (moving) {
                events.add(event(now, MotionEvent.ACTION_MOVE, -1));
                moving = false;
            }
            switch (op.kind) {
                case DOWN:
                    if (pointer == null) start(op.id, op, now, 0, events);
                    break;
                case UP:
                    finish(op.id, now, events);
                    break;
                case RESTART:
                    finish(op.id, now, events);
                    start(op.id, op, now, 0, events);
                    break;
                case TAP:
                case REPEAT_TAP:
                    if (!canStartTap(op, now)) {
                        if (op.kind == Kind.TAP) {
                            if (waitingTaps == null) waitingTaps = new ArrayDeque<>();
                            waitingTaps.addLast(op);
                        }
                    } else {
                        int id = -100;
                        while (active.containsKey(id)) id--;
                        start(id, op, now, now + TAP_DURATION_MS, events);
                    }
                    break;
                default:
                    break;
            }
        }
        for (Pointer pointer : active.values()) {
            if (pointer.settleAt == 0 || now < pointer.settleAt) continue;
            pointer.x = pointer.settledX;
            pointer.y = pointer.settledY;
            pointer.settleAt = 0;
            moving = true;
        }
        if (moving) events.add(event(now, MotionEvent.ACTION_MOVE, -1));
        if (waitingTaps != null) pending.addAll(waitingTaps);
    }

    private static boolean updateJoystick(Pointer pointer, float x, float y, long now) {
        float dx = x - pointer.x;
        float dy = y - pointer.y;
        if (dx == 0 && dy == 0) {
            pointer.settleAt = 0;
            return false;
        }
        // Android can keep a predicted coordinate when consecutive samples are identical.
        // Approach the new point immediately and finish it past the prediction window.
        double distance = Math.hypot(dx, dy);
        double approach = Math.min(JOYSTICK_APPROACH_PX, distance / 2) / distance;
        pointer.x = (float) (x - dx * approach);
        pointer.y = (float) (y - dy * approach);
        pointer.settledX = x;
        pointer.settledY = y;
        pointer.settleAt = now + JOYSTICK_SETTLE_MS;
        return true;
    }

    private boolean canStartTap(Operation op, long now) {
        int occupied = 0;
        for (Pointer pointer : active.values()) {
            if (pointer.releaseAt != 0) {
                // A repeat timer can run before the release timer at the same
                // deadline. The next drain always expires old taps first.
                if (pointer.releaseAt <= now) continue;
                if (op.matchesTap(pointer.x, pointer.y, pointer.anchorX, pointer.anchorY)) return false;
            }
            occupied++;
        }
        return occupied < MAX_POINTERS;
    }

    private void start(int logicalId, Operation op, long now, long releaseAt, List<MotionEvent> events) {
        int count = active.size();
        if (count >= MAX_POINTERS) return;
        int occupied = 0;
        for (Pointer pointer : active.values()) occupied |= 1 << pointer.id;
        int pointerId = Integer.numberOfTrailingZeros(~occupied);
        active.put(logicalId, new Pointer(pointerId, op, releaseAt));
        if (count == 0) downTime = now;
        int action = count == 0 ? MotionEvent.ACTION_DOWN
                : MotionEvent.ACTION_POINTER_DOWN | count << MotionEvent.ACTION_POINTER_INDEX_SHIFT;
        events.add(event(now, action, -1));
    }

    private void finish(int logicalId, long now, List<MotionEvent> events) {
        Pointer removed = active.get(logicalId);
        if (removed == null) return;
        int index = 0;
        for (Pointer pointer : active.values()) {
            if (pointer == removed) break;
            index++;
        }
        int action = active.size() == 1 ? MotionEvent.ACTION_UP
                : MotionEvent.ACTION_POINTER_UP | index << MotionEvent.ACTION_POINTER_INDEX_SHIFT;
        events.add(event(now, action, index));
        active.remove(logicalId);
        if (active.isEmpty()) downTime = 0;
    }

    private MotionEvent event(long now, int action, int liftedIndex) {
        int count = active.size();
        int i = 0;
        for (Pointer pointer : active.values()) {
            eventProperties[i].id = pointer.id;
            MotionEvent.PointerCoords location = eventCoords[i];
            location.x = pointer.x;
            location.y = pointer.y;
            location.pressure = i == liftedIndex ? 0 : 1;
            location.size = 1;
            i++;
        }
        // MotionEvent copies exactly the requested pointer count into native storage.
        return obtain(downTime, now, action, count, eventProperties, eventCoords);
    }

    private static MotionEvent obtain(long downTime, long now, int action, int count,
            MotionEvent.PointerProperties[] properties, MotionEvent.PointerCoords[] coords) {
        return MotionEvent.obtain(downTime, now, action, count, properties, coords,
                0, 0, 1, 1, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
    }

    private void scheduleTimedWork() {
        long earliest = Long.MAX_VALUE;
        for (Pointer pointer : active.values()) {
            if (pointer.releaseAt != 0) earliest = Math.min(earliest, pointer.releaseAt);
            if (pointer.settleAt != 0) earliest = Math.min(earliest, pointer.settleAt);
        }
        if (earliest == scheduledWorkAt) return;
        if (scheduledWorkAt != Long.MAX_VALUE) handler.removeCallbacks(timedWork);
        scheduledWorkAt = earliest;
        if (earliest != Long.MAX_VALUE) handler.postAtTime(timedWork, earliest);
    }

    private void onTimedWorkDue() {
        scheduledWorkAt = Long.MAX_VALUE;
        requestFrameNow();
    }

    private boolean canAdvance() {
        if (cancelRequested || frameRequested) return true;
        if (pending.isEmpty()) return false;
        long now = SystemClock.uptimeMillis();
        for (Operation op : pending) {
            if (op.kind != Kind.TAP || canStartTap(op, now)) return true;
        }
        return false;
    }

    private void send(List<MotionEvent> events, int uid, boolean cancelBefore, long batchGeneration) {
        if (cancelBefore || deferredCancellation) cancelRemote();
        boolean sent = true;
        for (MotionEvent event : events) {
            if (sent && batchGeneration == generation) {
                sent = backend.inject(event, uid);
                if (sent) remember(event, uid);
            }
            if (event != accepted) event.recycle();
        }
        if (!sent || batchGeneration != generation) cancelRemote();
        boolean delivered = sent;
        handler.post(() -> {
            inFlight = false;
            if (closed) return;
            if (!delivered && batchGeneration == generation) {
                clearPlan();
                cancelRequested = false;
                onLostContacts.run();
            }
            // Nothing else can be sent before this acknowledgement. Pick up
            // coalesced input here, unless the reset callback posted a drain.
            if (canDrain() && canAdvance()) drain();
        });
    }

    private void remember(MotionEvent event, int uid) {
        forgetAccepted();
        if (event.getActionMasked() != MotionEvent.ACTION_UP && event.getActionMasked() != MotionEvent.ACTION_CANCEL) {
            // The synchronous Binder call has returned. Keep ownership of the
            // original until it is replaced or cancelled instead of copying it.
            accepted = event;
            acceptedUid = uid;
        }
    }

    private void forgetAccepted() {
        if (accepted != null) accepted.recycle();
        accepted = null;
        acceptedUid = -1;
        deferredCancellation = false;
    }

    private void cancelRemote() {
        if (accepted == null) return;
        int liftedIndex = accepted.getActionMasked() == MotionEvent.ACTION_POINTER_UP
                ? accepted.getActionIndex() : -1;
        int count = accepted.getPointerCount() - (liftedIndex < 0 ? 0 : 1);
        MotionEvent.PointerProperties[] properties = new MotionEvent.PointerProperties[count];
        MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[count];
        int out = 0;
        for (int i = 0; i < accepted.getPointerCount(); i++) {
            if (i == liftedIndex) continue;
            properties[out] = new MotionEvent.PointerProperties();
            coords[out] = new MotionEvent.PointerCoords();
            accepted.getPointerProperties(i, properties[out]);
            accepted.getPointerCoords(i, coords[out]);
            out++;
        }
        MotionEvent cancel = obtain(accepted.getDownTime(), SystemClock.uptimeMillis(),
                MotionEvent.ACTION_CANCEL, count, properties, coords);
        boolean cancelled = backend.inject(cancel, acceptedUid);
        cancel.recycle();
        if (cancelled) forgetAccepted();
        else deferredCancellation = true;
    }
}
