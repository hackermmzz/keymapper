package dev.codex.wasdoplus;

import android.content.Context;
import android.content.SharedPreferences;

final class AppSettings {
    static final float MIN_MOUSE_SENSITIVITY = .1f;
    static final float MAX_MOUSE_SENSITIVITY = 5f;
    static final float DEFAULT_MOUSE_SENSITIVITY = 1f;
    static final float MIN_POINTER_SPEED = .25f;
    static final float MAX_POINTER_SPEED = 4f;
    static final float DEFAULT_POINTER_SPEED = 1f;
    static final float MIN_LOOK_DEGREES_PER_SECOND = 10f;
    static final float MAX_LOOK_DEGREES_PER_SECOND = 3600f;
    static final float DEFAULT_LOOK_DEGREES_PER_SECOND = 720f;
    static final float MIN_LOOK_TURN_DISTANCE = .1f;
    static final float MAX_LOOK_TURN_DISTANCE = 20f;
    static final float DEFAULT_LOOK_TURN_DISTANCE = 1f;
    private static final String MOUSE_SENSITIVITY = "mouse_sensitivity";
    private static final String POINTER_SPEED = "pointer_speed";
    private static final String LOOK_INTERPOLATION = "look_interpolation";
    private static final String LOOK_RATE_CUSTOM = "look_rate_custom";
    private static final String LOOK_RATE_SMOOTH = "look_rate_smooth";
    private static final String LOOK_RATE_DEGREES = "look_rate_degrees";
    private static final String LOOK_RATE_TURN_DISTANCE = "look_rate_turn_distance";

    static final class LookRate {
        final LookFrameQueue.Mode mode;
        final float degreesPerSecond;
        final float turnDistance;

        LookRate(LookFrameQueue.Mode mode, float degreesPerSecond, float turnDistance) {
            this.mode = mode;
            this.degreesPerSecond = degreesPerSecond;
            this.turnDistance = turnDistance;
        }
    }

    private AppSettings() {}

    static float mouseSensitivity(Context context) {
        return readMultiplier(context, MOUSE_SENSITIVITY, DEFAULT_MOUSE_SENSITIVITY,
                MIN_MOUSE_SENSITIVITY, MAX_MOUSE_SENSITIVITY);
    }

    static void setMouseSensitivity(Context context, float value) {
        if (!Float.isFinite(value) || value < MIN_MOUSE_SENSITIVITY || value > MAX_MOUSE_SENSITIVITY) {
            throw new IllegalArgumentException("Invalid mouse sensitivity");
        }
        preferences(context).edit().putFloat(MOUSE_SENSITIVITY, value).apply();
    }

    static float pointerSpeed(Context context) {
        return readMultiplier(context, POINTER_SPEED, DEFAULT_POINTER_SPEED, MIN_POINTER_SPEED, MAX_POINTER_SPEED);
    }

    static void setPointerSpeed(Context context, float value) {
        if (!Float.isFinite(value) || value < MIN_POINTER_SPEED || value > MAX_POINTER_SPEED) {
            throw new IllegalArgumentException("Invalid pointer speed");
        }
        preferences(context).edit().putFloat(POINTER_SPEED, value).apply();
    }

    private static float readMultiplier(Context context, String key, float fallback, float min, float max) {
        float value = preferences(context).getFloat(key, fallback);
        return Float.isFinite(value) ? Math.max(min, Math.min(max, value)) : fallback;
    }

    static boolean isLookInterpolationEnabled(Context context) {
        return preferences(context).getBoolean(LOOK_INTERPOLATION, true);
    }

    static void setLookInterpolationEnabled(Context context, boolean enabled) {
        preferences(context).edit().putBoolean(LOOK_INTERPOLATION, enabled).apply();
    }

    static LookRate lookRate(Context context) {
        SharedPreferences prefs = preferences(context);
        LookFrameQueue.Mode mode = prefs.getBoolean(LOOK_RATE_CUSTOM, false) ? LookFrameQueue.Mode.CUSTOM
                : prefs.getBoolean(LOOK_RATE_SMOOTH, false) ? LookFrameQueue.Mode.SMOOTH : LookFrameQueue.Mode.AUTO;
        return new LookRate(mode,
                readMultiplier(context, LOOK_RATE_DEGREES, DEFAULT_LOOK_DEGREES_PER_SECOND,
                        MIN_LOOK_DEGREES_PER_SECOND, MAX_LOOK_DEGREES_PER_SECOND),
                readMultiplier(context, LOOK_RATE_TURN_DISTANCE, DEFAULT_LOOK_TURN_DISTANCE,
                        MIN_LOOK_TURN_DISTANCE, MAX_LOOK_TURN_DISTANCE));
    }

    static void setLookRate(Context context, LookFrameQueue.Mode mode, float degreesPerSecond, float turnDistance) {
        if (!Float.isFinite(degreesPerSecond) || degreesPerSecond < MIN_LOOK_DEGREES_PER_SECOND
                || degreesPerSecond > MAX_LOOK_DEGREES_PER_SECOND || !Float.isFinite(turnDistance)
                || turnDistance < MIN_LOOK_TURN_DISTANCE || turnDistance > MAX_LOOK_TURN_DISTANCE) {
            throw new IllegalArgumentException("Invalid look rate calibration");
        }
        preferences(context).edit().putBoolean(LOOK_RATE_CUSTOM, mode == LookFrameQueue.Mode.CUSTOM)
                .putBoolean(LOOK_RATE_SMOOTH, mode == LookFrameQueue.Mode.SMOOTH)
                .putFloat(LOOK_RATE_DEGREES, degreesPerSecond)
                .putFloat(LOOK_RATE_TURN_DISTANCE, turnDistance).apply();
    }

    static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences("app_settings", Context.MODE_PRIVATE);
    }
}
