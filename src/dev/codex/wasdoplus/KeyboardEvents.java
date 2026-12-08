package dev.codex.wasdoplus;

import android.os.Handler;
import android.os.HandlerThread;
import android.os.ParcelFileDescriptor;
import android.view.KeyEvent;

import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class KeyboardEvents {
    interface Listener {
        void onReadingChanged(boolean reading);
        void onKey(int device, int code, boolean down);
        void onDeviceLost();
    }

    private static final Pattern EVENT = Pattern.compile(
            "^\\[\\s*\\d+\\.\\d+\\]\\s+/dev/input/event(\\d+):\\s+0001\\s+"
                    + "([0-9a-fA-F]{4})\\s+(00000000|00000001)\\s*$");
    private static final Pattern KEY = Pattern.compile("^\\s*key\\s+(\\d+)\\s+([A-Z0-9_]+)(?:\\s|$)");
    private static final int MAX_RECOVERY_ATTEMPTS = 3;
    private static final long RECOVERY_DELAY_MS = 500;

    private final ShizukuBackend backend;
    private final Handler main;
    private final Listener listener;
    private final HandlerThread thread = new HandlerThread("Mapping keyboard connection");
    private final Handler worker;
    private final Runnable recovery = this::recover;
    private int generation;
    private int recoveryAttempts;
    private boolean requested;
    private boolean closed;
    private ParcelFileDescriptor activePipe;
    private boolean streamOpen;

    KeyboardEvents(ShizukuBackend backend, Handler main, Listener listener) {
        this.backend = backend;
        this.main = main;
        this.listener = listener;
        thread.start();
        worker = new Handler(thread.getLooper());
    }

    void start() {
        if (closed || requested) return;
        requested = true;
        recoveryAttempts = 0;
        connect();
    }

    private void connect() {
        int session = ++generation;
        worker.post(() -> {
            Map<Integer, Integer> keycodes = loadKeycodes();
            if (keycodes.isEmpty()) {
                main.post(() -> streamEnded(session));
                return;
            }
            ParcelFileDescriptor pipe = backend.openInputEvents();
            if (pipe == null) {
                main.post(() -> streamEnded(session));
                return;
            }
            activePipe = pipe;
            streamOpen = true;
            Thread reader = new Thread(() -> read(session, pipe, keycodes), "Mapping keyboard events");
            reader.start();
        });
    }

    void stop() {
        if (!requested) return;
        requested = false;
        generation++;
        main.removeCallbacks(recovery);
        listener.onReadingChanged(false);
        worker.post(this::disconnect);
    }

    void close() {
        closed = true;
        stop();
        thread.quitSafely();
    }

    private void recover() {
        if (!closed && requested) {
            recoveryAttempts++;
            connect();
        }
    }

    private void streamEnded(int session) {
        if (!requested || session != generation) return;
        listener.onReadingChanged(false);
        worker.post(this::disconnect);
        if (recoveryAttempts < MAX_RECOVERY_ATTEMPTS) {
            main.removeCallbacks(recovery);
            main.postDelayed(recovery, RECOVERY_DELAY_MS * (recoveryAttempts + 1));
        }
    }

    private void disconnect() {
        if (!streamOpen) return;
        streamOpen = false;
        try {
            activePipe.close();
        } catch (IOException closed) {
            // The reader may have already closed the same pipe.
        }
        activePipe = null;
        backend.closeInputEvents();
    }

    private void read(int session, ParcelFileDescriptor pipe, Map<Integer, Integer> keycodes) {
        boolean ready = false;
        try (BufferedReader input = new BufferedReader(
                new InputStreamReader(new ParcelFileDescriptor.AutoCloseInputStream(pipe)))) {
            for (String line; (line = input.readLine()) != null;) {
                Matcher event = EVENT.matcher(line);
                boolean keyEvent = event.matches();
                if (!ready && (keyEvent || line.startsWith("add device "))) {
                    ready = true;
                    main.post(() -> {
                        if (session == generation) listener.onReadingChanged(true);
                    });
                }
                if (keyEvent) {
                    Integer code = keycodes.get(Integer.parseInt(event.group(2), 16));
                    if (code == null) continue;
                    int device = ~Integer.parseInt(event.group(1));
                    boolean down = "00000001".equals(event.group(3));
                    main.post(() -> {
                        if (session != generation) return;
                        recoveryAttempts = 0;
                        listener.onKey(device, code, down);
                    });
                } else if (line.startsWith("remove device ") || line.contains(": 0000 0003 ")) {
                    main.post(() -> {
                        if (session == generation) listener.onDeviceLost();
                    });
                }
            }
        } catch (IOException closed) {
            // A stopped mapping or disconnected Shizuku closes the input pipe.
        } finally {
            main.post(() -> streamEnded(session));
        }
    }

    private static Map<Integer, Integer> loadKeycodes() {
        Map<Integer, Integer> keycodes = new HashMap<>();
        try (BufferedReader layout = new BufferedReader(new FileReader("/system/usr/keylayout/Generic.kl"))) {
            for (String line; (line = layout.readLine()) != null;) {
                Matcher key = KEY.matcher(line);
                if (!key.find()) continue;
                int scanCode = Integer.parseInt(key.group(1));
                // Mouse button events go through Android pointer capture.
                if (scanCode >= 0x110 && scanCode <= 0x11f) continue;
                int code = KeyEvent.keyCodeFromString("KEYCODE_" + key.group(2));
                if (code != KeyEvent.KEYCODE_UNKNOWN) keycodes.put(scanCode, code);
            }
        } catch (IOException unavailable) {
            keycodes.clear();
        }
        return keycodes;
    }
}
