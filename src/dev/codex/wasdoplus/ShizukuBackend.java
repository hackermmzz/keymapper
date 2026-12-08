package dev.codex.wasdoplus;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;
import android.util.Log;
import android.view.MotionEvent;

import java.util.UUID;
import java.util.function.Consumer;

import rikka.shizuku.Shizuku;

final class ShizukuBackend {
    enum State { UNAVAILABLE, NEED_PERMISSION, CONNECTING, READY, FAILED }

    private static final String TAG = "KeyMappingPlus";
    private static final int PERMISSION_REQUEST = 972;
    private static final int BIND_TIMEOUT_MS = 8000;
    private static final int MAX_RECOVERY_ATTEMPTS = 3;
    private static final long RECOVERY_DELAY_MS = 500;
    private static final long STABLE_CONNECTION_MS = 5000;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Shizuku.UserServiceArgs args;
    private final Consumer<State> listener;
    private final Shizuku.OnBinderReceivedListener received = this::refresh;
    private final Shizuku.OnBinderDeadListener dead = this::disconnected;
    private final Shizuku.OnRequestPermissionResultListener permission = (code, result) -> {
        if (code == PERMISSION_REQUEST) refresh();
    };
    private final Runnable timeout = this::timedOut;
    private final Runnable recovery = this::recover;
    private final Runnable stableConnection = this::stopRecovery;

    private volatile State state = State.UNAVAILABLE;
    private volatile IWasdoInputService remote;
    private Connection connection;
    private boolean attached;
    private boolean recovering;
    private int recoveryAttempts;

    ShizukuBackend(Context context, Consumer<State> listener) {
        this.listener = listener;
        args = new Shizuku.UserServiceArgs(new ComponentName(context, ShizukuInputService.class))
                .processNameSuffix("input")
                .tag("wasdo-input-" + UUID.randomUUID())
                .daemon(false)
                .debuggable(false)
                .version(1);
    }

    void attach() {
        if (attached) return;
        attached = true;
        Shizuku.addBinderDeadListener(dead, main);
        Shizuku.addRequestPermissionResultListener(permission, main);
        Shizuku.addBinderReceivedListenerSticky(received, main);
        refresh();
    }

    State state() { return state; }

    void retry() {
        if (state != State.FAILED) return;
        main.removeCallbacks(recovery);
        refresh();
    }

    void requestPermission() {
        refresh();
        if (state != State.NEED_PERMISSION) return;
        try {
            if (!Shizuku.shouldShowRequestPermissionRationale()) Shizuku.requestPermission(PERMISSION_REQUEST);
        } catch (RuntimeException failure) {
            Log.w(TAG, "Could not request Shizuku permission", failure);
            setState(State.FAILED);
        }
    }

    void close() {
        if (!attached) return;
        attached = false;
        Shizuku.removeBinderReceivedListener(received);
        Shizuku.removeBinderDeadListener(dead);
        Shizuku.removeRequestPermissionResultListener(permission);
        stopRecovery();
        closeRemote();
        setState(State.UNAVAILABLE);
    }

    boolean inject(MotionEvent event, int targetUid) {
        IWasdoInputService service = remote;
        if (service == null) return false;
        try {
            return service.inject(event, targetUid);
        } catch (RemoteException | RuntimeException unavailable) {
            return false;
        }
    }

    String foregroundPackage() {
        IWasdoInputService service = remote;
        if (service == null) return null;
        try {
            return service.foregroundPackage();
        } catch (RemoteException | RuntimeException unavailable) {
            return null;
        }
    }

    ParcelFileDescriptor openInputEvents() {
        IWasdoInputService service = remote;
        if (service == null) return null;
        try {
            return service.openInputEvents();
        } catch (RemoteException | RuntimeException unavailable) {
            return null;
        }
    }

    void closeInputEvents() {
        IWasdoInputService service = remote;
        if (service == null) return;
        try {
            service.closeInputEvents();
        } catch (RemoteException | RuntimeException unavailable) {
            // A disconnected process has already lost its stream.
        }
    }

    private void refresh() {
        if (!attached) return;
        try {
            if (!Shizuku.pingBinder() || Shizuku.isPreV11()) {
                disconnected();
                return;
            }
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                stopRecovery();
                closeRemote();
                setState(State.NEED_PERMISSION);
                return;
            }
            if (connection == null) {
                connection = new Connection();
                setState(State.CONNECTING);
                Shizuku.bindUserService(args, connection);
                main.postDelayed(timeout, BIND_TIMEOUT_MS);
            }
        } catch (RuntimeException unavailable) {
            Log.w(TAG, "Could not start the Shizuku input service", unavailable);
            connectionFailed();
        }
    }

    private void disconnected() {
        stopRecovery();
        main.removeCallbacks(timeout);
        connection = null;
        remote = null;
        setState(State.UNAVAILABLE);
    }

    private void timedOut() {
        if (!attached || state != State.CONNECTING) return;
        connectionFailed();
    }

    private void connectionFailed() {
        main.removeCallbacks(stableConnection);
        closeRemote();
        setState(State.FAILED);
        if (attached && recovering && recoveryAttempts < MAX_RECOVERY_ATTEMPTS) {
            main.removeCallbacks(recovery);
            main.postDelayed(recovery, RECOVERY_DELAY_MS * (recoveryAttempts + 1));
        }
    }

    private void recover() {
        if (!attached || state != State.FAILED) return;
        recoveryAttempts++;
        refresh();
    }

    private void stopRecovery() {
        main.removeCallbacks(recovery);
        main.removeCallbacks(stableConnection);
        recovering = false;
        recoveryAttempts = 0;
    }

    private void closeRemote() {
        main.removeCallbacks(timeout);
        Connection old = connection;
        connection = null;
        remote = null;
        if (old != null && Shizuku.pingBinder()) {
            try {
                Shizuku.unbindUserService(args, old, true);
            } catch (RuntimeException unavailable) {
                Log.w(TAG, "Could not release the Shizuku input service", unavailable);
            }
        }
    }

    private void setState(State state) {
        if (this.state == state) return;
        this.state = state;
        listener.accept(state);
    }

    private final class Connection implements ServiceConnection {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            IWasdoInputService service = IWasdoInputService.Stub.asInterface(binder);
            new Thread(() -> {
                boolean ready = false;
                try {
                    ready = service != null && service.ready();
                } catch (RemoteException | RuntimeException unavailable) {
                    Log.w(TAG, "Shizuku input-service initialization failed", unavailable);
                }
                boolean usable = ready;
                main.post(() -> {
                    if (connection != this) return;
                    main.removeCallbacks(timeout);
                    if (usable) {
                        remote = service;
                        if (recovering) main.postDelayed(stableConnection, STABLE_CONNECTION_MS);
                        setState(State.READY);
                    } else {
                        connectionFailed();
                    }
                });
            }, "wasdo-shizuku-ready").start();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            main.post(() -> {
                if (connection != this) return;
                if (attached && Shizuku.pingBinder()) {
                    recovering = true;
                    connectionFailed();
                } else {
                    disconnected();
                }
            });
        }
    }
}
