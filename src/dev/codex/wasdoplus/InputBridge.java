package dev.codex.wasdoplus;

import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Insets;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.hardware.input.InputManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import android.view.Display;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import rikka.shizuku.Shizuku;

public final class InputBridge extends Service {
    public static final int KEY_MOUSE_LEFT = 310;
    public static final int KEY_MOUSE_RIGHT = 311;
    public static final int KEY_MOUSE_MIDDLE = 312;
    public static final int KEY_MOUSE_BACK = 313;
    public static final int KEY_MOUSE_FORWARD = 314;

    private static final String TAG = "KeyMappingPlus";
    private static final String NOTIFICATION_CHANNEL = "mapping";
    private static final String STOP = "dev.codex.wasdoplus.STOP";
    private static final int NOTIFICATION_ID = 1;
    private static final long FOREGROUND_POLL_MS = 180;
    private static final int LOOK_CONTACT = -1;
    private static final long LOOK_FRAME_MS = 8;
    private static final long LOOK_MAX_PENDING_MS = 48;
    private static final long LOOK_IDLE_RELEASE_MS = 1000;
    private static final long ZOOM_WHEEL_AIM_PAUSE_MS = 100;
    private static final int[] MOUSE_BUTTONS = {
        MotionEvent.BUTTON_PRIMARY, MotionEvent.BUTTON_SECONDARY, MotionEvent.BUTTON_TERTIARY,
        MotionEvent.BUTTON_BACK, MotionEvent.BUTTON_FORWARD
    };
    private static InputBridge running;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final TouchSink touchSink = new TouchSink();
    private final VisiblePointerMotion visiblePointer = new VisiblePointerMotion(touchSink);
    private final WheelDragMotion wheelDrags = new WheelDragMotion(touchSink);
    private final ZoomSliderMotion zoomSlider = new ZoomSliderMotion(touchSink);
    private final LookInterpolation lookInterpolation = new LookInterpolation((int) LOOK_FRAME_MS);
    private final LookTurnRate lookTurnRate = new LookTurnRate((int) LOOK_FRAME_MS, (int) LOOK_MAX_PENDING_MS);
    private final Runnable releaseLookTask = this::releaseLook;
    private final Runnable requestLookFrameTask = this::requestLookFrame;
    private final Runnable requestWheelFrameTask = this::requestWheelFrame;
    private final Runnable updateMouseRoutingTask = this::updateMouseRouting;
    private final Set<Long> consumedKeys = new HashSet<>();
    private final Map<Integer, Integer> heldKeys = new HashMap<>();
    private final Set<View> overlays = new HashSet<>();
    private final SharedPreferences.OnSharedPreferenceChangeListener motionSettingsChanged =
            (preferences, key) -> reloadMotionSettings();
    private final BroadcastReceiver screenReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            stopForegroundChecks();
            refreshForeground();
            scheduleForegroundCheck(0);
        }
    };
    private final InputManager.InputDeviceListener devices = new InputManager.InputDeviceListener() {
        @Override
        public void onInputDeviceAdded(int deviceId) { refreshMouseDevices(); }
        @Override
        public void onInputDeviceChanged(int deviceId) { refreshMouseDevices(); }
        @Override
        public void onInputDeviceRemoved(int deviceId) {
            consumedKeys.removeIf(key -> (int) (key >>> 32) == deviceId);
            resetContacts();
            refreshMouseDevices();
        }
    };
    private final DisplayManager.DisplayListener displayChanges = new DisplayManager.DisplayListener() {
        @Override
        public void onDisplayAdded(int displayId) {}

        @Override
        public void onDisplayRemoved(int displayId) {}

        @Override
        public void onDisplayChanged(int displayId) {
            if (displayId == Display.DEFAULT_DISPLAY && isMapping() && updateScreenSize()) {
                reconfigureMapping();
            }
        }
    };

    private WindowManager windows;
    private DisplayManager displays;
    private Context overlayContext;
    private InputManager inputs;
    private SharedPreferences motionSettings;
    private InputEngine engine;
    private TouchDispatcher gestures;
    private ShizukuBackend backend;
    private KeyboardEvents keyboard;
    private HandlerThread foregroundThread;
    private Handler foregroundWorker;
    private final Runnable foregroundCheck = this::checkForeground;
    private boolean foregroundCheckPending;
    private int foregroundGeneration;
    private String foregroundPackage;
    private CaptureView capture;
    private VisibleMouseCursor visibleCursor;
    private FloatingBall floatingBall;
    private FloatingMenu floatingMenu;
    private Profiles.Profile floatingProfile;
    private String targetPackage;
    private int mappingGeneration;
    private String zoomLayoutId;
    private int zoomSteps;
    private int zoomStartPercent;
    private int zoomResetKey = -1;
    private long zoomAimPausedUntil;
    private List<InputEngine.Binding> bindings = Collections.emptyList();
    private InputEngine.Joystick joystick;
    private Profiles.Look look;
    private boolean normalized;
    private boolean targetActive;
    private boolean editing;
    private boolean menuOpen;
    private boolean mouseHidden;
    private boolean skipHeldMouseLook;
    private InputEngine.MouseLookOnHold heldMouseLook = InputEngine.MouseLookOnHold.OFF;
    private boolean captureUnavailable;
    private boolean mouseConnected;
    private boolean pointerRoutingHidden;
    private boolean visiblePointerShown;
    private boolean mousePressOnBall;
    private boolean captureWindowUnavailable;
    private boolean keyboardReading;
    private int width = 1;
    private int height = 1;
    private int displayRotation = -1;
    private int mouseButtons;
    private MouseLookMotion lookContact;
    private double pendingLookX;
    private double pendingLookY;
    private double remainingLookX;
    private double remainingLookY;
    private long lookSampleAt = MouseLookMotion.NO_INPUT_TIME;
    private long lastLookInputAt;
    private long nextLookFrameAt;
    private boolean interpolateLook;
    private double lookShortSidesPerSecond;
    private float globalMouseSensitivity = AppSettings.DEFAULT_MOUSE_SENSITIVITY;
    private float visiblePointerSpeed = AppSettings.DEFAULT_POINTER_SPEED;
    private long postedLookFrameAt = LookInterpolation.IDLE;

    public static InputBridge current() { return running; }

    public static void ensureRunning(Context context) {
        context.startForegroundService(new Intent(context, InputBridge.class));
    }

    public static boolean isShizukuRunning() {
        return Shizuku.pingBinder();
    }

    public static boolean hasShizukuPermission() {
        if (!isShizukuRunning()) return false;
        try {
            return Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (RuntimeException disconnected) {
            return false;
        }
    }

    public static boolean requestShizukuPermission(int requestCode) {
        if (!isShizukuRunning()) return false;
        try {
            if (!hasShizukuPermission()) Shizuku.requestPermission(requestCode);
            return true;
        } catch (RuntimeException disconnected) {
            return false;
        }
    }

    public boolean isBackendReady() {
        return backend != null && backend.state() == ShizukuBackend.State.READY;
    }

    Context overlayContext() { return overlayContext; }

    Insets overlaySafeInsets() {
        return windows.getMaximumWindowMetrics().getWindowInsets().getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
    }

    @Override
    public void onCreate() {
        super.onCreate();
        startForeground(NOTIFICATION_ID, mappingNotification());
        windows = getSystemService(WindowManager.class);
        overlayContext = this;
        displays = getSystemService(DisplayManager.class);
        if (displays != null) {
            Display display = displays.getDisplay(Display.DEFAULT_DISPLAY);
            if (display != null) {
                try {
                    Context host = createDisplayContext(display).createWindowContext(
                            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null);
                    WindowManager hostManager = host.getSystemService(WindowManager.class);
                    if (hostManager != null) {
                        windows = hostManager;
                        overlayContext = host;
                    }
                } catch (RuntimeException unavailable) {
                    Log.w(TAG, "Could not create an overlay window context", unavailable);
                }
            }
        }
        inputs = getSystemService(InputManager.class);
        mouseConnected = hasConnectedPointer();
        motionSettings = AppSettings.preferences(this);
        reloadMotionSettings();
        motionSettings.registerOnSharedPreferenceChangeListener(motionSettingsChanged);
        visibleCursor = new VisibleMouseCursor(this);
        floatingBall = new FloatingBall(overlayContext, this, this::showFloatingMenu);
        floatingMenu = new FloatingMenu(this);
        foregroundThread = new HandlerThread("Mapping foreground");
        foregroundThread.start();
        foregroundWorker = new Handler(foregroundThread.getLooper());
        backend = new ShizukuBackend(this, this::onBackendStateChanged);
        // Input work shares the main looper and can run during UI traversal barriers.
        Handler inputHandler = Handler.createAsync(handler.getLooper());
        gestures = new TouchDispatcher(backend, inputHandler, this::resetContacts, this::prepareTouchFrame);
        engine = new InputEngine(touchSink, (delay, action) -> {
            handler.postDelayed(action, delay);
            return () -> handler.removeCallbacks(action);
        });
        keyboard = new KeyboardEvents(backend, inputHandler, new KeyboardEvents.Listener() {
            @Override
            public void onReadingChanged(boolean reading) {
                if (keyboardReading == reading) return;
                keyboardReading = reading;
                resetContacts();
                updateMouseRouting();
            }

            @Override
            public void onKey(int device, int code, boolean down) {
                if (targetActive) handleKey(device, code, down, 0, false);
            }

            @Override
            public void onDeviceLost() { resetContacts(); }
        });
        if (inputs != null) inputs.registerInputDeviceListener(devices, handler);
        if (displays != null) displays.registerDisplayListener(displayChanges, handler);
        IntentFilter screen = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        screen.addAction(Intent.ACTION_SCREEN_ON);
        screen.addAction(Intent.ACTION_USER_PRESENT);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(screenReceiver, screen, RECEIVER_NOT_EXPORTED);
        else registerReceiver(screenReceiver, screen);
        running = this;
        backend.attach();
    }

    private Notification mappingNotification() {
        NotificationManager notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel(
                NOTIFICATION_CHANNEL, "键鼠映射", NotificationManager.IMPORTANCE_LOW));
        int flags = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), flags);
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, InputBridge.class).setAction(STOP), flags);
        return new Notification.Builder(this, NOTIFICATION_CHANNEL)
                .setSmallIcon(R.drawable.ic_app)
                .setContentTitle("键映 Plus")
                .setContentText("Shizuku 键鼠映射服务")
                .setContentIntent(open)
                .addAction(new Notification.Action.Builder(null, "停止", stop).build())
                .setOngoing(true)
                .build();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && STOP.equals(intent.getAction())) stopSelf();
        else backend.retry();
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    public void start(String packageName, List<InputEngine.Binding> controls, InputEngine.Joystick dial) {
        startMapping(packageName, controls, dial, null, false, null);
    }

    public void startNormalized(String packageName, List<InputEngine.Binding> controls,
            InputEngine.Joystick dial) {
        startNormalized(packageName, controls, dial, null);
    }

    public void startNormalized(String packageName, List<InputEngine.Binding> controls,
            InputEngine.Joystick dial, Profiles.Look mouseLook) {
        startNormalized(packageName, controls, dial, mouseLook, null);
    }

    public void startNormalized(String packageName, List<InputEngine.Binding> controls,
            InputEngine.Joystick dial, Profiles.Look mouseLook, Profiles.Profile profile) {
        startMapping(packageName, controls, dial, mouseLook, true, profile);
    }

    private void startMapping(String packageName, List<InputEngine.Binding> controls,
            InputEngine.Joystick dial, Profiles.Look mouseLook, boolean useFractions, Profiles.Profile profile) {
        if (packageName == null || packageName.trim().isEmpty() || packageName.equals(getPackageName())) {
            throw new IllegalArgumentException("Choose the app to receive mapped input");
        }
        boolean sameLayout = packageName.equals(targetPackage)
                && (profile == null || floatingProfile == null || profile.id.equals(floatingProfile.id));
        int targetUid;
        try {
            targetUid = getPackageManager().getApplicationInfo(packageName, 0).uid;
        } catch (PackageManager.NameNotFoundException unavailable) {
            throw new IllegalArgumentException("Target app is unavailable", unavailable);
        }
        removeFloatingMenu();
        mappingGeneration++;
        resetContacts();
        if (!sameLayout) zoomLayoutId = null;
        if (!packageName.equals(targetPackage)) {
            stopForegroundChecks();
            targetActive = false;
            keyboard.stop();
        }
        gestures.setTargetUid(targetUid);
        targetPackage = packageName;
        floatingProfile = profile;
        bindings = new ArrayList<>(controls);
        joystick = dial;
        look = copyLook(mouseLook);
        normalized = useFractions;
        mouseHidden = sameLayout ? mouseHidden : look != null && !hasHeldMouseLook(controls);
        captureUnavailable = false;
        captureWindowUnavailable = false;
        configureEngine();
        refreshForeground();
        scheduleForegroundCheck(0);
        relayoutFloatingBall();
    }

    private Profiles.Look copyLook(Profiles.Look source) {
        if (source == null) return null;
        Profiles.Look copy = new Profiles.Look();
        copy.x = source.x;
        copy.y = source.y;
        copy.radius = source.radius;
        copy.sensitivity = source.sensitivity;
        return copy;
    }

    private static boolean hasHeldMouseLook(List<InputEngine.Binding> controls) {
        for (InputEngine.Binding binding : controls) {
            if (binding.mouseLookOnHold != InputEngine.MouseLookOnHold.OFF) return true;
        }
        return false;
    }

    public void stopMapping() {
        removeFloatingMenu();
        mappingGeneration++;
        targetPackage = null;
        stopForegroundChecks();
        floatingProfile = null;
        zoomLayoutId = null;
        zoomResetKey = -1;
        targetActive = false;
        mouseHidden = false;
        keyboard.stop();
        resetContacts();
        updateMouseRouting();
        updateFloatingBall();
        GameEditor.close(this);
    }

    public boolean isMapping() { return targetPackage != null; }
    public boolean isTargetActive() { return targetActive; }
    public boolean isTargetForeground() {
        return targetPackage != null && isBackendReady() && targetPackage.equals(foregroundPackage)
                && screenUsable() && Settings.canDrawOverlays(this);
    }

    public void setEditing(boolean value) {
        if (editing == value) return;
        editing = value;
        refreshForeground();
    }

    public boolean isMouseHidden() {
        return wantsMouseHidden() && capture != null && capture.hasPointerCapture();
    }

    private boolean wantsMouseHidden() {
        return mouseHidden || (!skipHeldMouseLook && (heldMouseLook == InputEngine.MouseLookOnHold.DRAG_KEY
                || (heldMouseLook == InputEngine.MouseLookOnHold.LOOK_REGION && look != null)));
    }

    public void setMouseHidden(boolean hidden) {
        if (mouseHidden == hidden) return;
        boolean wasHidden = wantsMouseHidden();
        mouseHidden = hidden;
        if (hidden) captureUnavailable = false;
        if (wasHidden != wantsMouseHidden()) releaseLook();
        if (!wantsMouseHidden()) cancelWheelMotion();
        updateMouseRouting();
    }

    private void toggleMouseWithEscape(boolean wasHidden) {
        if (wasHidden) {
            // Recover the pointer even when an Alt look binding is still being held.
            skipHeldMouseLook = heldMouseLook != InputEngine.MouseLookOnHold.OFF;
            mouseHidden = false;
            releaseLook();
            cancelWheelMotion();
            updateMouseRouting();
        } else {
            setMouseHidden(true);
        }
    }

    public void addOverlay(View view, WindowManager.LayoutParams params) {
        if (params.type != WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY) {
            throw new IllegalArgumentException("Use an application overlay window");
        }
        windows.addView(view, params);
        overlays.add(view);
    }

    public void removeOverlay(View view) {
        if (!overlays.remove(view)) return;
        try {
            windows.removeViewImmediate(view);
        } catch (IllegalArgumentException removedBySystem) {
            Log.d(TAG, "Overlay was already removed");
        }
    }

    void updateOverlay(View view, WindowManager.LayoutParams params) {
        if (!overlays.contains(view)) return;
        try {
            windows.updateViewLayout(view, params);
        } catch (IllegalArgumentException removedBySystem) {
            Log.d(TAG, "Overlay was already removed");
        }
    }

    @Override
    public void onConfigurationChanged(Configuration configuration) {
        super.onConfigurationChanged(configuration);
        if (!isMapping()) return;
        if (updateScreenSize()) reconfigureMapping();
        else relayoutFloatingBall();
    }

    private void reconfigureMapping() {
        removeFloatingMenu();
        resetContacts();
        configureEngine();
        refreshForeground();
        relayoutFloatingBall();
    }

    private boolean handleKey(int deviceId, int code, boolean down, int repeat, boolean canceled) {
        if (code >= KEY_MOUSE_LEFT && code <= KEY_MOUSE_FORWARD) return false;
        long deviceKey = ((long) deviceId << 32) | (code & 0xffffffffL);
        if (!down) {
            if (!consumedKeys.remove(deviceKey)) return false;
            Integer count = heldKeys.get(code);
            if (count != null && count > 1) heldKeys.put(code, count - 1);
            else if (count != null) {
                heldKeys.remove(code);
                engine.keyUp(code, canceled);
            }
            return true;
        }
        if (consumedKeys.contains(deviceKey)) return true;
        if (!targetActive) return false;
        boolean calibrateZoom = zoomLayoutId != null && code == zoomResetKey;
        if (!calibrateZoom && code == KeyEvent.KEYCODE_F8 && floatingProfile != null && !engine.handlesKey(code)) {
            consumedKeys.add(deviceKey);
            if (repeat == 0) openGameEditor();
            return true;
        }
        boolean escape = code == KeyEvent.KEYCODE_ESCAPE;
        if ((!escape && !calibrateZoom && !engine.handlesKey(code)) || repeat != 0) return false;
        consumedKeys.add(deviceKey);
        if (heldKeys.merge(code, 1, Integer::sum) == 1) {
            boolean wasHidden = wantsMouseHidden();
            engine.keyDown(code, 0);
            if (calibrateZoom) {
                handler.removeCallbacks(requestWheelFrameTask);
                zoomSlider.calibrate();
                zoomAimPausedUntil = 0;
            }
            if (escape) toggleMouseWithEscape(wasHidden);
        }
        return true;
    }

    private static boolean isMouseKeyEvent(KeyEvent event) {
        return event.isFromSource(InputDevice.SOURCE_MOUSE) || event.isFromSource(InputDevice.SOURCE_MOUSE_RELATIVE);
    }

    @Override
    public void onDestroy() {
        if (running == this) running = null;
        if (engine != null) {
            stopMapping();
            keyboard.close();
            gestures.close(backend::close);
            unregisterReceiver(screenReceiver);
        }
        if (foregroundThread != null) foregroundThread.quitSafely();
        if (motionSettings != null) motionSettings.unregisterOnSharedPreferenceChangeListener(motionSettingsChanged);
        if (inputs != null) inputs.unregisterInputDeviceListener(devices);
        if (displays != null) displays.unregisterDisplayListener(displayChanges);
        handler.removeCallbacks(updateMouseRoutingTask);
        for (View overlay : new ArrayList<>(overlays)) removeOverlay(overlay);
        super.onDestroy();
    }

    private void refreshForeground() {
        refreshForeground(isTargetForeground());
    }

    private void refreshForeground(boolean foreground) {
        if (menuOpen && !foreground) removeFloatingMenu();
        if (editing && !foreground) GameEditor.close(this);
        boolean active = !editing && !menuOpen && foreground;
        if (targetActive != active) {
            targetActive = active;
            if (!active) {
                keyboard.stop();
                resetContacts();
            } else {
                captureUnavailable = false;
                captureWindowUnavailable = false;
                if (updateScreenSize()) configureEngine();
                keyboard.start();
            }
        }
        updateMouseRouting();
        updateFloatingBall();
    }

    private void updateFloatingBall() {
        if (floatingBall == null) return;
        if (targetActive && floatingProfile != null) {
            floatingBall.show(floatingProfile, windows, width, height);
        } else {
            floatingBall.hide();
        }
    }

    private void relayoutFloatingBall() {
        if (floatingBall != null && floatingProfile != null && targetActive) {
            floatingBall.relayout(floatingProfile, windows, width, height);
        }
    }

    private void openGameEditor() {
        if (targetActive && floatingProfile != null && isTargetForeground()) GameEditor.open(this, floatingProfile);
    }

    private void showFloatingMenu() {
        if (!targetActive || floatingProfile == null || !isTargetForeground()) return;
        Rect anchor = floatingBall.bounds();
        menuOpen = true;
        refreshForeground();
        if (!menuOpen) return;
        try {
            floatingMenu.show(anchor, mouseHidden, this::dismissFloatingMenu,
                    this::editFromFloatingMenu, this::toggleMouseFromFloatingMenu);
        } catch (RuntimeException unavailable) {
            Log.w(TAG, "Could not open the floating menu", unavailable);
            dismissFloatingMenu();
        }
    }

    private void removeFloatingMenu() {
        if (!menuOpen) return;
        menuOpen = false;
        floatingMenu.close();
    }

    private void dismissFloatingMenu() {
        removeFloatingMenu();
        refreshForeground();
    }

    private void editFromFloatingMenu() {
        if (!menuOpen) return;
        removeFloatingMenu();
        if (floatingProfile == null || !isTargetForeground()) {
            refreshForeground();
            return;
        }
        try {
            GameEditor.open(this, floatingProfile);
            setEditing(true);
        } catch (RuntimeException unavailable) {
            Log.w(TAG, "Could not open the game editor from the floating menu", unavailable);
            refreshForeground();
        }
    }

    private void toggleMouseFromFloatingMenu() {
        if (!menuOpen) return;
        if (isTargetForeground()) setMouseHidden(!mouseHidden);
        dismissFloatingMenu();
    }

    private boolean screenUsable() {
        PowerManager power = getSystemService(PowerManager.class);
        KeyguardManager keyguard = getSystemService(KeyguardManager.class);
        return (power == null || power.isInteractive())
                && (keyguard == null || !keyguard.isKeyguardLocked());
    }

    private void onBackendStateChanged(ShizukuBackend.State state) {
        stopForegroundChecks();
        refreshForeground();
        if (state == ShizukuBackend.State.READY) {
            gestures.retryCancellation();
            scheduleForegroundCheck(0);
        }
    }

    private void scheduleForegroundCheck(long delay) {
        if (foregroundCheckPending || !isMapping() || !isBackendReady()) return;
        handler.removeCallbacks(foregroundCheck);
        handler.postDelayed(foregroundCheck, delay);
    }

    private void stopForegroundChecks() {
        foregroundGeneration++;
        foregroundPackage = null;
        foregroundCheckPending = false;
        handler.removeCallbacks(foregroundCheck);
    }

    private void checkForeground() {
        if (!isMapping() || !isBackendReady()) return;
        int generation = foregroundGeneration;
        String expectedPackage = targetPackage;
        foregroundCheckPending = true;
        foregroundWorker.post(() -> {
            boolean usable = screenUsable();
            String visible = usable ? backend.foregroundPackage() : null;
            boolean foreground = expectedPackage.equals(visible) && Settings.canDrawOverlays(this);
            handler.post(() -> {
                if (generation != foregroundGeneration) return;
                foregroundPackage = visible;
                foregroundCheckPending = false;
                refreshForeground(foreground);
                if (usable) scheduleForegroundCheck(FOREGROUND_POLL_MS);
            });
        });
    }

    @SuppressWarnings("deprecation")
    private boolean updateScreenSize() {
        Display display = displays == null ? null : displays.getDisplay(Display.DEFAULT_DISPLAY);
        Point size = new Point();
        int rotation = displayRotation;
        if (display != null) {
            // Injected coordinates follow the current logical display as soon as it rotates.
            display.getRealSize(size);
            rotation = display.getRotation();
        }
        if (size.x <= 0 || size.y <= 0) {
            Rect bounds = windows.getMaximumWindowMetrics().getBounds();
            size.set(bounds.width(), bounds.height());
        }
        int newWidth = Math.max(1, size.x);
        int newHeight = Math.max(1, size.y);
        boolean changed = width != newWidth || height != newHeight || displayRotation != rotation;
        width = newWidth;
        height = newHeight;
        displayRotation = rotation;
        return changed;
    }

    private void configureEngine() {
        updateScreenSize();
        if (normalized) {
            engine.configureNormalized(bindings, joystick, width, height);
        } else {
            engine.configure(bindings, joystick);
        }
        configureWheelMotion();
    }

    private void configureWheelMotion() {
        handler.removeCallbacks(requestWheelFrameTask);
        List<WheelDragMotion.Drag> scaled = new ArrayList<>();
        Profiles.ZoomSlider slider = floatingProfile == null ? null : floatingProfile.zoomSlider;
        if (floatingProfile != null && slider == null) {
            for (Profiles.WheelDrag drag : floatingProfile.wheelDrags) {
                float startX = drag.startX * width, startY = drag.startY * height;
                float endX = drag.endX * width, endY = drag.endY * height;
                if (clampX(startX) == clampX(endX) && clampY(startY) == clampY(endY)) continue;
                long duration = Math.max(Profiles.WheelDrag.MIN_DURATION_MS,
                        Math.min(Profiles.WheelDrag.MAX_DURATION_MS, drag.durationMs));
                scaled.add(new WheelDragMotion.Drag(drag.up, startX, startY, endX, endY, duration));
            }
        }
        wheelDrags.configure(scaled);
        configureZoomSlider(slider);
    }

    private void configureZoomSlider(Profiles.ZoomSlider slider) {
        zoomSlider.cancel();
        zoomResetKey = -1;
        if (slider == null) {
            zoomLayoutId = null;
            return;
        }
        float lowX = clampX(slider.lowX * width), lowY = clampY(slider.lowY * height);
        float highX = clampX(slider.highX * width), highY = clampY(slider.highY * height);
        if (lowX == highX && lowY == highY) {
            zoomLayoutId = null;
            return;
        }
        if (floatingProfile.id.equals(zoomLayoutId) && zoomSteps == slider.steps
                && zoomStartPercent == slider.startPercent) {
            zoomSlider.resize(lowX, lowY, highX, highY);
        } else {
            zoomSlider.configure(lowX, lowY, highX, highY, slider.steps, slider.startPercent);
        }
        zoomLayoutId = floatingProfile.id;
        zoomSteps = slider.steps;
        zoomStartPercent = slider.startPercent;
        zoomResetKey = slider.resetKey;
    }

    private void resetContacts() {
        if (engine == null) return;
        engine.cancel();
        consumedKeys.clear();
        heldKeys.clear();
        mouseButtons = 0;
        hideVisiblePointer();
        lookContact = null;
        handler.removeCallbacks(releaseLookTask);
        clearPendingLook();
        cancelWheelMotion();
        gestures.releaseAll();
    }

    private void updateMouseRouting() {
        synchronizePointerMode();
        boolean needsPointer = !captureUnavailable && mouseConnected;
        boolean useCapture = targetActive && !captureWindowUnavailable && (!keyboardReading || needsPointer);
        if (useCapture && capture == null) addCapture();
        if (!useCapture && capture != null) removeCapture();
        if (capture != null) capture.updatePointerCapture();
        updateVisiblePointer();
    }

    private void synchronizePointerMode() {
        boolean hidden = wantsMouseHidden();
        if (pointerRoutingHidden == hidden) return;
        pointerRoutingHidden = hidden;
        cancelMouseBindings();
    }

    private void updateVisiblePointer() {
        if (!targetActive || pointerRoutingHidden || captureUnavailable || capture == null || !capture.hasPointerCapture()) {
            hideVisiblePointer();
            return;
        }
        if (visiblePointerShown && visibleCursor.isShowing()) return;
        hideVisiblePointer();
        visiblePointer.center(width, height);
        visiblePointerShown = visibleCursor.show(visiblePointer.x(), visiblePointer.y());
        if (!visiblePointerShown) captureFailed(null);
    }

    private void hideVisiblePointer() {
        if (!visiblePointerShown) return;
        visiblePointerShown = false;
        mousePressOnBall = false;
        visiblePointer.cancel();
        if (floatingBall != null) floatingBall.cancelMousePress();
        visibleCursor.hide();
    }

    private void refreshMouseDevices() {
        mouseConnected = hasConnectedPointer();
        captureUnavailable = false;
        captureWindowUnavailable = false;
        updateMouseRouting();
    }

    private boolean hasConnectedPointer() {
        if (inputs == null) return false;
        for (int id : inputs.getInputDeviceIds()) {
            InputDevice device = inputs.getInputDevice(id);
            if (device != null && (device.supportsSource(InputDevice.SOURCE_MOUSE)
                    || device.supportsSource(InputDevice.SOURCE_MOUSE_RELATIVE)
                    || device.supportsSource(InputDevice.SOURCE_TOUCHPAD))) return true;
        }
        return false;
    }

    private void reloadMotionSettings() {
        globalMouseSensitivity = AppSettings.mouseSensitivity(this);
        visiblePointerSpeed = AppSettings.pointerSpeed(this);
        boolean enabled = AppSettings.isLookInterpolationEnabled(this);
        AppSettings.LookRate lookRate = AppSettings.lookRate(this);
        double shortSidesPerSecond = lookRate.custom ? lookRate.degreesPerSecond / 360.0 * lookRate.turnDistance : 0;
        if (interpolateLook != enabled || (enabled && shortSidesPerSecond != lookShortSidesPerSecond)) {
            clearPendingLook();
        }
        interpolateLook = enabled;
        lookShortSidesPerSecond = shortSidesPerSecond;
    }

    private void addCapture() {
        CaptureView view = new CaptureView(overlayContext);
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(1, 1,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT);
        params.setFitInsetsTypes(0);
        // Keep a visible window token for key focus while staying below Android's touch occlusion limit.
        params.alpha = .01f;
        params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        params.setTitle("键映 Plus 键鼠捕获");
        params.gravity = Gravity.TOP | Gravity.END;
        capture = view;
        try {
            addOverlay(view, params);
            view.requestFocus();
        } catch (RuntimeException failed) {
            capture = null;
            captureWindowUnavailable = true;
            captureFailed(failed);
        }
    }

    private void removeCapture() {
        CaptureView old = capture;
        capture = null;
        if (old.hasPointerCapture()) old.releasePointerCapture();
        removeOverlay(old);
        cancelMouseBindings();
    }

    private void captureFailed(RuntimeException cause) {
        if (cause != null) Log.w(TAG, "Could not open the mouse capture window", cause);
        if (wantsMouseHidden() && targetActive) Toast.makeText(this, "当前未能隐藏鼠标光标", Toast.LENGTH_SHORT).show();
        captureUnavailable = true;
        mouseHidden = false;
        updateMouseRouting();
    }

    private void handleCapturedMouse(MotionEvent event) {
        synchronizePointerMode();
        if (!pointerRoutingHidden) {
            updateVisiblePointer();
            if (visiblePointerShown) handleVisibleMouse(event);
            return;
        }
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_CANCEL) {
            cancelMouseBindings();
            return;
        }
        if (action == MotionEvent.ACTION_SCROLL) {
            handleWheelScroll(event);
            return;
        }
        int previousButtons = mouseButtons;
        // Motion snapshots can include a button that was already held before capture began.
        if (action == MotionEvent.ACTION_BUTTON_PRESS) mouseButtons |= event.getActionButton();
        else if (action == MotionEvent.ACTION_BUTTON_RELEASE) mouseButtons &= ~event.getActionButton();
        else if (action == MotionEvent.ACTION_DOWN && isPrimaryDown(event)) mouseButtons |= MotionEvent.BUTTON_PRIMARY;
        else if (action == MotionEvent.ACTION_UP) mouseButtons &= event.getButtonState();
        int changes = previousButtons ^ mouseButtons;
        for (int i = 0; i < MOUSE_BUTTONS.length; i++) {
            int button = MOUSE_BUTTONS[i];
            if ((changes & button) == 0) continue;
            int keyCode = KEY_MOUSE_LEFT + i;
            if ((mouseButtons & button) != 0) engine.keyDown(keyCode, 0);
            else engine.keyUp(keyCode);
        }
        if (action != MotionEvent.ACTION_MOVE && action != MotionEvent.ACTION_HOVER_MOVE) return;
        queueLook(capturedDelta(event, MotionEvent.AXIS_X), capturedDelta(event, MotionEvent.AXIS_Y), event);
    }

    private void handleVisibleMouse(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_CANCEL) {
            visiblePointer.cancel();
            if (floatingBall != null) floatingBall.cancelMousePress();
            mousePressOnBall = false;
            cancelWheelMotion();
            return;
        }
        if (action == MotionEvent.ACTION_SCROLL) {
            handleWheelScroll(event);
            return;
        }
        int physical = event.getButtonState();
        boolean primaryAction = event.getActionButton() == MotionEvent.BUTTON_PRIMARY;
        if ((action == MotionEvent.ACTION_BUTTON_PRESS && primaryAction)
                || (action == MotionEvent.ACTION_DOWN && isPrimaryDown(event))) {
            if (!mousePressOnBall && !visiblePointer.isPressed()) {
                mousePressOnBall = floatingBall != null && floatingBall.beginMousePress(visiblePointer.x(), visiblePointer.y());
                if (!mousePressOnBall) visiblePointer.press();
            }
        } else if ((action == MotionEvent.ACTION_BUTTON_RELEASE && primaryAction)
                || (action == MotionEvent.ACTION_UP && (physical & MotionEvent.BUTTON_PRIMARY) == 0)) {
            if (mousePressOnBall) {
                mousePressOnBall = false;
                floatingBall.finishMousePress(visiblePointer.x(), visiblePointer.y());
            } else {
                visiblePointer.release();
            }
        }
        if (action != MotionEvent.ACTION_MOVE && action != MotionEvent.ACTION_HOVER_MOVE) return;
        double dx = capturedDelta(event, MotionEvent.AXIS_X), dy = capturedDelta(event, MotionEvent.AXIS_Y);
        if (visiblePointer.move(dx * visiblePointerSpeed, dy * visiblePointerSpeed)) {
            visibleCursor.move(visiblePointer.x(), visiblePointer.y());
            if (mousePressOnBall) floatingBall.moveMousePress(visiblePointer.x(), visiblePointer.y());
        }
    }

    private static double capturedDelta(MotionEvent event, int axis) {
        double distance = event.getAxisValue(axis);
        for (int i = 0; i < event.getHistorySize(); i++) distance += event.getHistoricalAxisValue(axis, i);
        return distance;
    }

    private static boolean isPrimaryDown(MotionEvent event) {
        int buttons = event.getButtonState();
        return buttons == 0 || buttons == MotionEvent.BUTTON_PRIMARY;
    }

    private void cancelMouseBindings() {
        int heldButtons = mouseButtons;
        mouseButtons = 0;
        for (int i = 0; i < MOUSE_BUTTONS.length; i++) {
            if ((heldButtons & MOUSE_BUTTONS[i]) != 0) engine.keyUp(KEY_MOUSE_LEFT + i, true);
        }
        releaseLook();
        cancelWheelMotion();
        hideVisiblePointer();
    }

    private boolean handleWheelScroll(MotionEvent event) {
        if (!targetActive || capture == null || !capture.hasPointerCapture()) return false;
        synchronizePointerMode();
        if (!pointerRoutingHidden && !visiblePointerShown) return false;
        List<WheelDragMotion.Drag> visibleRules = null;
        if (!pointerRoutingHidden) {
            Insets insets = overlaySafeInsets();
            visibleRules = visiblePointer.swipeRules(insets.left, insets.top, insets.right, insets.bottom);
        }
        long now = SystemClock.uptimeMillis();
        boolean zoomWasActive = zoomSlider.ownsContact();
        for (int i = 0; i < event.getHistorySize(); i++) {
            scrollWheel(event.getHistoricalAxisValue(MotionEvent.AXIS_VSCROLL, i),
                    event.getHistoricalEventTime(i), now, visibleRules);
        }
        scrollWheel(event.getAxisValue(MotionEvent.AXIS_VSCROLL), event.getEventTime(), now, visibleRules);
        if (!zoomWasActive && zoomSlider.ownsContact()) releaseLook(true);
        else if (zoomAimPausedUntil > now) clearPendingLook();
        scheduleWheelFrame();
        return true;
    }

    private void scrollWheel(float amount, long eventTime, long now, List<WheelDragMotion.Drag> visibleRules) {
        if (visibleRules != null) {
            wheelDrags.scroll(amount, eventTime, now, visibleRules);
            return;
        }
        if (!usesZoomSlider()) {
            wheelDrags.scroll(amount, eventTime, now);
            return;
        }
        if (Float.isFinite(amount) && amount != 0) zoomAimPausedUntil = now + ZOOM_WHEEL_AIM_PAUSE_MS;
        zoomSlider.scroll(amount, eventTime, now);
    }

    private boolean usesZoomSlider() { return pointerRoutingHidden && zoomLayoutId != null; }

    private long nextWheelFrameAt() {
        return usesZoomSlider() ? zoomSlider.nextFrameAt() : wheelDrags.nextFrameAt();
    }

    private void scheduleWheelFrame() {
        handler.removeCallbacks(requestWheelFrameTask);
        long when = nextWheelFrameAt();
        if (when != WheelDragMotion.IDLE) handler.postAtTime(requestWheelFrameTask, when);
    }

    private void requestWheelFrame() {
        if (nextWheelFrameAt() != WheelDragMotion.IDLE) gestures.requestFrame();
    }

    private void cancelWheelMotion() {
        handler.removeCallbacks(requestWheelFrameTask);
        wheelDrags.cancel();
        zoomSlider.cancel();
        zoomAimPausedUntil = 0;
    }

    private void prepareTouchFrame() {
        if (!zoomPausesAim()) prepareLookFrame();
        if (nextWheelFrameAt() == WheelDragMotion.IDLE) return;
        if (!targetActive || capture == null || !capture.hasPointerCapture() || (!pointerRoutingHidden && !visiblePointerShown)) {
            cancelWheelMotion();
            return;
        }
        long now = SystemClock.uptimeMillis();
        if (usesZoomSlider()) zoomSlider.frame(now);
        else wheelDrags.frame(now);
        scheduleWheelFrame();
    }

    private boolean dragsHeldKey() {
        return !skipHeldMouseLook && heldMouseLook == InputEngine.MouseLookOnHold.DRAG_KEY;
    }

    private boolean zoomPausesAim() {
        return zoomSlider.ownsContact() || SystemClock.uptimeMillis() < zoomAimPausedUntil;
    }

    private void queueLook(double dx, double dy, MotionEvent event) {
        if (zoomPausesAim()) return;
        if (!Double.isFinite(dx) || !Double.isFinite(dy) || (dx == 0 && dy == 0)) return;
        boolean dragKey = dragsHeldKey();
        if (!dragKey && look == null) return;
        long now = SystemClock.uptimeMillis();
        if (now - lastLookInputAt > LOOK_MAX_PENDING_MS) clearPendingLook();
        lastLookInputAt = now;
        lookSampleAt = event.getEventTime();
        if (interpolateLook && !usesCustomLookRate()) {
            for (int i = 0; i < event.getHistorySize(); i++) {
                lookInterpolation.recordSampleTime(event.getHistoricalEventTime(i));
            }
            lookInterpolation.recordSampleTime(lookSampleAt);
        }
        float sensitivity = globalMouseSensitivity * (look == null ? 1f : look.sensitivity);
        pendingLookX += dx * sensitivity;
        pendingLookY += dy * sensitivity;
        if (!dragKey && (skipHeldMouseLook || heldMouseLook != InputEngine.MouseLookOnHold.LOOK_REGION)) {
            handler.removeCallbacks(releaseLookTask);
            handler.postDelayed(releaseLookTask, LOOK_IDLE_RELEASE_MS);
        }
        scheduleLook();
    }

    private void scheduleLook() {
        long due = Math.max(nextLookWorkAt(), SystemClock.uptimeMillis());
        if (due >= postedLookFrameAt) return;
        handler.removeCallbacks(requestLookFrameTask);
        postedLookFrameAt = due;
        handler.postAtTime(requestLookFrameTask, due);
    }

    private void requestLookFrame() {
        postedLookFrameAt = LookInterpolation.IDLE;
        if (nextLookWorkAt() != LookInterpolation.IDLE) gestures.requestFrame();
    }

    private long nextLookWorkAt() {
        if (pendingLookX != 0 || pendingLookY != 0 || remainingLookX != 0 || remainingLookY != 0) {
            return nextLookFrameAt;
        }
        return Math.max(nextLookFrameAt, usesCustomLookRate() ? lookTurnRate.nextFrameAt() : lookInterpolation.nextFrameAt());
    }

    private boolean usesCustomLookRate() { return interpolateLook && lookShortSidesPerSecond > 0; }

    private void prepareLookFrame() {
        long nextWorkAt = nextLookWorkAt();
        if (nextWorkAt == LookInterpolation.IDLE) return;
        long now = SystemClock.uptimeMillis();
        boolean dragKey = dragsHeldKey();
        if (!targetActive || !isMouseHidden() || (!dragKey && look == null)
                || now - lastLookInputAt > LOOK_MAX_PENDING_MS) {
            clearPendingLook();
            return;
        }
        if (now < nextWorkAt) {
            scheduleLook();
            return;
        }
        handler.removeCallbacks(requestLookFrameTask);
        postedLookFrameAt = LookInterpolation.IDLE;
        // Cancel only the part of the unfinished edge movement that opposes fresh input.
        double inputLength = Math.hypot(pendingLookX, pendingLookY);
        if (inputLength > 0) {
            double directionX = pendingLookX / inputLength;
            double directionY = pendingLookY / inputLength;
            double projected = remainingLookX * directionX + remainingLookY * directionY;
            if (projected < 0) {
                remainingLookX -= projected * directionX;
                remainingLookY -= projected * directionY;
            }
        }
        double dx = pendingLookX + remainingLookX;
        double dy = pendingLookY + remainingLookY;
        boolean customRate = usesCustomLookRate();
        if (customRate) {
            double pixelsPerSecond = lookShortSidesPerSecond * Math.min(width, height);
            lookTurnRate.advance(pendingLookX, pendingLookY, remainingLookX, remainingLookY, now, pixelsPerSecond);
            dx = lookTurnRate.dx();
            dy = lookTurnRate.dy();
        } else if (interpolateLook) {
            lookInterpolation.advance(pendingLookX, pendingLookY, now);
            dx = lookInterpolation.dx() + remainingLookX;
            dy = lookInterpolation.dy() + remainingLookY;
        }
        // MouseLookMotion preserves excess travel across strokes, including batches larger than the look area.
        MouseLookMotion motion = null;
        if (dragKey) {
            // This contact starts on the mapped button and can travel to the actual screen edge.
            motion = engine.moveHeldMouseFrame(dx, dy, Float.POSITIVE_INFINITY, width - 1, height - 1);
        } else if (look != null && (dx != 0 || dy != 0)) {
            if (lookContact == null) {
                float x = clampX(look.x * width), y = clampY(look.y * height);
                lookContact = new MouseLookMotion(LOOK_CONTACT, x, y, MouseLookMotion.Policy.ORDINARY_LOOK);
                touchSink.touchDown(LOOK_CONTACT, x, y);
            }
            motion = lookContact;
            motion.move(touchSink, dx, dy, look.radius * Math.min(width, height), width - 1, height - 1,
                    now, lookSampleAt, pendingLookX, pendingLookY);
        }
        pendingLookX = 0;
        pendingLookY = 0;
        lookSampleAt = MouseLookMotion.NO_INPUT_TIME;
        remainingLookX = motion == null ? 0 : motion.remainingX();
        remainingLookY = motion == null ? 0 : motion.remainingY();
        if (customRate) {
            // A return to the anchor still uses the same per-frame turn budget.
            nextLookFrameAt = now + LOOK_FRAME_MS;
        } else {
            // An edge restart can use an extra frame without postponing a pending interpolation step.
            nextLookFrameAt = remainingLookX == 0 && remainingLookY == 0
                    ? Math.min(now + LOOK_FRAME_MS, lookInterpolation.nextFrameAt()) : now;
        }
        scheduleLook();
    }

    private void clearPendingLook() {
        handler.removeCallbacks(requestLookFrameTask);
        postedLookFrameAt = LookInterpolation.IDLE;
        lookInterpolation.clear();
        lookTurnRate.clear();
        pendingLookX = 0;
        pendingLookY = 0;
        remainingLookX = 0;
        remainingLookY = 0;
        lookSampleAt = MouseLookMotion.NO_INPUT_TIME;
        lastLookInputAt = 0;
        nextLookFrameAt = 0;
    }

    private void releaseLook() {
        releaseLook(false);
    }

    private void releaseLook(boolean discardPending) {
        handler.removeCallbacks(releaseLookTask);
        clearPendingLook();
        if (discardPending) {
            lookContact = null;
            gestures.interruptContact(LOOK_CONTACT);
        } else if (lookContact != null) {
            lookContact = null;
            gestures.up(LOOK_CONTACT);
        }
    }

    private float clampX(float x) { return clampTouchX(Math.round(x)); }
    private float clampY(float y) { return clampTouchY(Math.round(y)); }
    private float clampTouchX(float x) { return Math.max(0, Math.min(width - 1, x)); }
    private float clampTouchY(float y) { return Math.max(0, Math.min(height - 1, y)); }

    private final class TouchSink implements InputEngine.Sink {
        @Override
        public void touchDown(int id, float x, float y) { gestures.down(id, clampX(x), clampY(y)); }
        @Override
        public void touchMove(int id, float x, float y) {
            if (id == LOOK_CONTACT) gestures.move(id, x, y);
            else gestures.move(id, clampX(x), clampY(y));
        }
        @Override
        public void moveJoystick(int id, float x, float y) { gestures.moveJoystick(id, clampX(x), clampY(y)); }
        @Override
        public void touchUp(int id) { gestures.up(id); }
        @Override
        public boolean restartTouch(int id, float x, float y) {
            return gestures.restart(id, clampX(x), clampY(y));
        }
        @Override
        public void tap(float x, float y) { gestures.tap(clampX(x), clampY(y)); }
        @Override
        public void repeatTap(int id, float x, float y) { gestures.repeatTap(id, clampX(x), clampY(y)); }
        @Override
        public void buttonDown(int id, float x, float y) { gestures.down(id, clampTouchX(x), clampTouchY(y)); }
        @Override
        public void buttonTap(float x, float y, float centerX, float centerY) {
            gestures.tap(clampTouchX(x), clampTouchY(y), clampX(centerX), clampY(centerY));
        }
        @Override
        public void repeatButtonTap(int id, float x, float y, float centerX, float centerY) {
            gestures.repeatTap(id, clampTouchX(x), clampTouchY(y), clampX(centerX), clampY(centerY));
        }
        @Override
        public void cancelRepeatTaps(int id) { gestures.cancelRepeatTaps(id); }

        @Override
        public void toggleMouseVisibility() {
            int generation = mappingGeneration;
            handler.post(() -> {
                if (targetActive && generation == mappingGeneration) setMouseHidden(!mouseHidden);
            });
        }

        @Override
        public void toggleMouseVisibility(int keyCode) {
            // Escape already toggles directly in handleKey, even if its binding requests the same action.
            if (keyCode != KeyEvent.KEYCODE_ESCAPE) toggleMouseVisibility();
        }

        @Override
        public void heldMouseLookChanged() {
            InputEngine.MouseLookOnHold mode = engine.heldMouseLook();
            clearPendingLook();
            if (heldMouseLook == mode) return;
            boolean previouslyHidden = wantsMouseHidden();
            heldMouseLook = mode;
            if (mode == InputEngine.MouseLookOnHold.OFF) skipHeldMouseLook = false;
            if (!previouslyHidden && wantsMouseHidden()) captureUnavailable = false;
            releaseLook();
            // Capture changes can cancel mouse bindings. Let the current engine transition finish first.
            handler.removeCallbacks(updateMouseRoutingTask);
            handler.post(updateMouseRoutingTask);
        }
    }

    private final class CaptureView extends View {
        private final Runnable requestCapture = this::tryCapture;
        private final Runnable captureTimeout = () -> {
            if (wantsPointerCapture() && hasWindowFocus() && !hasPointerCapture()) captureFailed(null);
        };
        private int attempts;

        CaptureView(Context context) {
            super(context);
            setFocusable(true);
            setFocusableInTouchMode(true);
            setBackgroundColor(0xff000000);
        }

        private boolean wantsPointerCapture() {
            return capture == this && targetActive
                    && !captureUnavailable && mouseConnected;
        }

        void updatePointerCapture() {
            if (wantsPointerCapture()) {
                if (hasWindowFocus() && !hasPointerCapture() && !handler.hasCallbacks(captureTimeout)) {
                    attempts = 0;
                    handler.post(requestCapture);
                    handler.postDelayed(captureTimeout, 3000);
                }
            } else {
                handler.removeCallbacks(requestCapture);
                handler.removeCallbacks(captureTimeout);
                if (hasPointerCapture()) releasePointerCapture();
            }
        }

        @Override
        protected void onDetachedFromWindow() {
            handler.removeCallbacks(requestCapture);
            handler.removeCallbacks(captureTimeout);
            super.onDetachedFromWindow();
        }

        @Override
        public void onWindowFocusChanged(boolean hasFocus) {
            super.onWindowFocusChanged(hasFocus);
            handler.removeCallbacks(requestCapture);
            handler.removeCallbacks(captureTimeout);
            if (hasFocus) updatePointerCapture();
        }

        private void tryCapture() {
            if (!wantsPointerCapture() || !hasWindowFocus() || hasPointerCapture()) return;
            if (attempts++ >= 25) {
                captureFailed(null);
                return;
            }
            requestPointerCapture();
            handler.postDelayed(requestCapture, 80);
        }

        @Override
        public void onPointerCaptureChange(boolean captured) {
            super.onPointerCaptureChange(captured);
            if (capture != this) return;
            requestUnbufferedDispatch(captured ? InputDevice.SOURCE_CLASS_TRACKBALL : InputDevice.SOURCE_CLASS_NONE);
            handler.removeCallbacks(captureTimeout);
            if (captured) {
                handler.removeCallbacks(requestCapture);
                synchronizePointerMode();
                updateVisiblePointer();
            } else if (capture == this) {
                cancelMouseBindings();
                updatePointerCapture();
            }
        }

        @Override
        public boolean onCapturedPointerEvent(MotionEvent event) {
            if (capture != this || !hasPointerCapture() || !targetActive) return false;
            handleCapturedMouse(event);
            return true;
        }

        @Override
        public boolean onGenericMotionEvent(MotionEvent event) {
            if (capture == this && event.getActionMasked() == MotionEvent.ACTION_SCROLL
                    && (event.isFromSource(InputDevice.SOURCE_MOUSE)
                            || event.isFromSource(InputDevice.SOURCE_MOUSE_RELATIVE))
                    && handleWheelScroll(event)) return true;
            return super.onGenericMotionEvent(event);
        }

        @Override
        public boolean dispatchKeyEvent(KeyEvent event) {
            if (isMouseKeyEvent(event)) return hasPointerCapture() || super.dispatchKeyEvent(event);
            int code = event.getKeyCode();
            int action = event.getAction();
            if (code == KeyEvent.KEYCODE_BACK && isMouseHidden() && !engine.handlesKey(code)) {
                if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) toggleMouseWithEscape(true);
                return true;
            }
            // A physical key in the getevent stream has already been routed independently of focus.
            if (keyboardReading && event.getScanCode() != 0 && event.getDeviceId() >= 0) return true;
            if ((action == KeyEvent.ACTION_DOWN || action == KeyEvent.ACTION_UP)
                    && handleKey(event.getDeviceId(), code, action == KeyEvent.ACTION_DOWN,
                            event.getRepeatCount(), event.isCanceled())) return true;
            return super.dispatchKeyEvent(event);
        }
    }

}
