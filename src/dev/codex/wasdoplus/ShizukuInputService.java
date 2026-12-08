package dev.codex.wasdoplus;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Binder;
import android.os.Build;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;
import android.util.Log;
import android.view.Display;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.MotionEvent;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/** Runs with the identity of the Shizuku server after the user grants access. */
public final class ShizukuInputService extends IWasdoInputService.Stub {
    private static final String TAG = "KeyMappingPlus";
    private static final int WAIT_FOR_RESULT = 1;
    private final Context context;
    private final int clientUid;
    private final SystemInput systemInput;
    private EventStream stream;

    public ShizukuInputService(Context context) {
        this.context = context;
        clientUid = context.getApplicationInfo().uid;
        SystemInput input;
        try {
            input = new SystemInput();
        } catch (ReflectiveOperationException | RuntimeException unsupported) {
            Log.w(TAG, "System input interfaces are unavailable to the Shizuku service", unsupported);
            input = null;
        }
        systemInput = input;
    }

    @Override
    public boolean ready() {
        enforceClient();
        return systemInput != null;
    }

    @Override
    public boolean inject(MotionEvent event, int targetUid) {
        enforceClient();
        if (event == null) return false;
        long identity = Binder.clearCallingIdentity();
        try {
            if (systemInput == null || targetUid < 0
                    || !event.isFromSource(InputDevice.SOURCE_TOUCHSCREEN)) return false;
            systemInput.setDisplay.invoke(event, Display.DEFAULT_DISPLAY);
            if (systemInput.targeted) {
                return (boolean) systemInput.inject.invoke(systemInput.input, event, WAIT_FOR_RESULT, targetUid);
            }
            ComponentName focused = systemInput.foreground();
            if (focused == null || context.getPackageManager().getPackageUid(focused.getPackageName(), 0)
                    != targetUid) return false;
            return (boolean) systemInput.inject.invoke(systemInput.input, event, WAIT_FOR_RESULT);
        } catch (ReflectiveOperationException | PackageManager.NameNotFoundException | RuntimeException denied) {
            return false;
        } finally {
            Binder.restoreCallingIdentity(identity);
            event.recycle();
        }
    }

    @Override
    public String foregroundPackage() {
        enforceClient();
        if (systemInput == null) return null;
        long identity = Binder.clearCallingIdentity();
        try {
            ComponentName top = systemInput.foreground();
            return top == null ? null : top.getPackageName();
        } catch (ReflectiveOperationException | RuntimeException unavailable) {
            return null;
        } finally {
            Binder.restoreCallingIdentity(identity);
        }
    }

    @Override
    public synchronized ParcelFileDescriptor openInputEvents() {
        enforceClient();
        closeStream();
        ParcelFileDescriptor[] pipe = null;
        try {
            pipe = ParcelFileDescriptor.createPipe();
            Process command = new ProcessBuilder("/system/bin/getevent", "-t")
                    .redirectErrorStream(true).start();
            stream = new EventStream(command, pipe[1]);
            stream.start();
            return pipe[0];
        } catch (IOException | RuntimeException unavailable) {
            closeStream();
            if (pipe != null) {
                closeQuietly(pipe[0]);
                closeQuietly(pipe[1]);
            }
            Log.w(TAG, "Could not start read-only input event capture", unavailable);
            return null;
        }
    }

    @Override
    public synchronized void closeInputEvents() {
        enforceClient();
        closeStream();
    }

    @Override
    public void destroy() {
        int caller = Binder.getCallingUid();
        if (caller != clientUid && caller != android.os.Process.myUid() && caller != 0 && caller != 1000) {
            throw new SecurityException("Unexpected user-service owner");
        }
        synchronized (this) {
            closeStream();
        }
        System.exit(0);
    }

    private void enforceClient() {
        if (Binder.getCallingUid() != clientUid) throw new SecurityException("Unexpected input-service caller");
    }

    private void closeStream() {
        if (stream == null) return;
        stream.close();
        stream = null;
    }

    private static void closeQuietly(Closeable handle) {
        try {
            handle.close();
        } catch (IOException ignored) {
            // The reader or process may have closed it already.
        }
    }

    private static final class EventStream extends Thread implements Closeable {
        private final Process command;
        private final ParcelFileDescriptor writer;

        EventStream(Process command, ParcelFileDescriptor writer) {
            super("wasdo-input-pipe");
            setDaemon(true);
            this.command = command;
            this.writer = writer;
        }

        @Override
        public void run() {
            try (InputStream input = command.getInputStream();
                    OutputStream output = new ParcelFileDescriptor.AutoCloseOutputStream(writer)) {
                GeteventRelay.copy(input, output);
            } catch (IOException disconnected) {
                // Closing the app-side pipe ends this stream.
            } finally {
                command.destroy();
            }
        }

        @Override
        public void close() {
            command.destroy();
            closeQuietly(writer);
        }
    }

    private static final class SystemInput {
        final Object input;
        final Method inject;
        final Method setDisplay;
        final boolean targeted;
        private final Object tasks;
        private final Method focusedTask;

        SystemInput() throws ReflectiveOperationException {
            Class<?> inputType = Class.forName("android.hardware.input.IInputManager");
            Class<?> taskType = Class.forName("android.app.IActivityTaskManager");
            input = systemService("input", inputType);
            tasks = systemService("activity_task", taskType);
            targeted = Build.VERSION.SDK_INT >= 33;
            inject = targeted
                    ? inputType.getMethod("injectInputEventToTarget", InputEvent.class, int.class, int.class)
                    : inputType.getMethod("injectInputEvent", InputEvent.class, int.class);
            setDisplay = MotionEvent.class.getMethod("setDisplayId", int.class);
            focusedTask = Build.VERSION.SDK_INT >= 31
                    ? taskType.getMethod("getFocusedRootTaskInfo")
                    : taskType.getMethod("getFocusedStackInfo");
        }

        private static Object systemService(String name, Class<?> type) throws ReflectiveOperationException {
            IBinder binder = (IBinder) Class.forName("android.os.ServiceManager")
                    .getMethod("getService", String.class).invoke(null, name);
            if (binder == null) throw new IllegalStateException(name + " service is unavailable");
            return Class.forName(type.getName() + "$Stub").getMethod("asInterface", IBinder.class)
                    .invoke(null, binder);
        }

        ComponentName foreground() throws InvocationTargetException, IllegalAccessException, NoSuchFieldException {
            Object task = focusedTask.invoke(tasks);
            if (task == null || task.getClass().getField("displayId").getInt(task) != Display.DEFAULT_DISPLAY) return null;
            return (ComponentName) task.getClass().getField("topActivity").get(task);
        }
    }
}
