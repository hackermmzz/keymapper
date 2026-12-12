package dev.codex.wasdoplus;

import android.content.Context;
import android.content.SharedPreferences;
import android.view.KeyEvent;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

final class Profiles {
    private static final String FILE = "layouts";
    private static final String ITEMS = "items";
    private static final String UNREADABLE_ITEMS = "unreadable_items";
    private static final Object STORE_LOCK = new Object();
    static final int MOUSE_LEFT = 310;
    static final int MOUSE_RIGHT = 311;
    static final int MOUSE_MIDDLE = 312;
    static final int MOUSE_BACK = 313;
    static final int MOUSE_FORWARD = 314;
    static final int MAX_WHEEL_DRAGS = 100;
    private final SharedPreferences preferences;

    Profiles(Context context) {
        preferences = context.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    static final class Profile {
        String id = UUID.randomUUID().toString();
        String name;
        String packageName;
        boolean landscape = true;
        Dial dial;
        Look look;
        ZoomSlider zoomSlider;
        final List<Rule> rules = new ArrayList<>();
        final List<WheelDrag> wheelDrags = new ArrayList<>();

        Profile(String name, String packageName) {
            this.name = name;
            this.packageName = packageName;
        }

        WheelDrag draftWheelDrag() {
            WheelDrag draft = new WheelDrag();
            boolean hasUp = false, hasDown = false;
            for (WheelDrag drag : wheelDrags) {
                if (drag.up) hasUp = true;
                else hasDown = true;
            }
            draft.startX = draft.endX = .42f + wheelDrags.size() % 4 * .10f;
            if (hasUp && !hasDown) {
                draft.up = false;
                float y = draft.startY;
                draft.startY = draft.endY;
                draft.endY = y;
            }
            return draft;
        }

        boolean usesMouseLookRegion() {
            for (Rule rule : rules) {
                if (rule.mouseLookOnHold == InputEngine.MouseLookOnHold.LOOK_REGION) return true;
            }
            return false;
        }

        void ensureMouseLookRegion() {
            if (look == null && usesMouseLookRegion()) look = new Look();
        }

        void removeMouseLookRegion() {
            if (usesMouseLookRegion()) throw new IllegalArgumentException("请先修改正在使用此区域的按键设置");
            look = null;
        }
    }

    static final class Rule {
        int keyCode;
        float x = .78f;
        float y = .65f;
        float touchRadiusFraction = .5f;
        boolean tapOnDown;
        boolean tapOnRelease;
        boolean releaseOnly;
        boolean toggleMouse;
        InputEngine.MouseLookOnHold mouseLookOnHold = InputEngine.MouseLookOnHold.OFF;
        long repeatInterval;
        long repeatDelay = InputEngine.Binding.DEFAULT_TURBO_DELAY_MS;
        InputEngine.PressTiming timing = InputEngine.PressTiming.IMMEDIATE;
        long longPressDelay = 400;
        long doublePressWindow = 250;

        Rule(int keyCode) { this.keyCode = keyCode; }
    }

    static final class Dial {
        float x = .18f;
        float y = .74f;
        float inner = .085f;
        float outer = .16f;
        boolean sprint;
        long delay = 400;
        int up = KeyEvent.KEYCODE_W;
        int left = KeyEvent.KEYCODE_A;
        int down = KeyEvent.KEYCODE_S;
        int right = KeyEvent.KEYCODE_D;
        int sprintKey = InputEngine.Joystick.NO_SPRINT_KEY;
    }

    static final class Look {
        float x = .68f;
        float y = .42f;
        float radius = .18f;
        float sensitivity = 1f;
    }

    static final class WheelDrag {
        static final int MIN_DURATION_MS = 20;
        static final int MAX_DURATION_MS = 2000;

        boolean up = true;
        float startX = .48f;
        float startY = .73f;
        float endX = .48f;
        float endY = .27f;
        long durationMs = 120;

        String directionLabel() { return up ? "滚轮向上" : "滚轮向下"; }
    }

    static final class ZoomSlider {
        static final int MIN_STEPS = 2;
        static final int MAX_STEPS = 30;
        static final int NO_RESET_KEY = -1;

        float highX = .82f;
        float highY = .27f;
        float lowX = .82f;
        float lowY = .72f;
        int steps = 10;
        int startPercent = 100;
        int resetKey = KeyEvent.KEYCODE_F7;
    }

    List<Profile> all() {
        List<Profile> profiles = new ArrayList<>();
        try {
            JSONArray list = new JSONArray(preferences.getString(ITEMS, "[]"));
            for (int i = 0; i < list.length(); i++) {
                try {
                    profiles.add(read(list.getJSONObject(i)));
                } catch (JSONException unreadable) {
                    android.util.Log.w("KeyMappingPlus", "Reading saved profile " + i, unreadable);
                }
            }
        } catch (JSONException invalidPreferences) {
            android.util.Log.w("KeyMappingPlus", "Reading saved profiles", invalidPreferences);
        }
        return profiles;
    }

    Profile active() {
        String selected = preferences.getString("active", "");
        for (Profile profile : all()) if (profile.id.equals(selected)) return profile;
        return null;
    }

    void select(Profile profile) {
        synchronized (STORE_LOCK) {
            preferences.edit().putString("active", profile == null ? "" : profile.id).apply();
        }
    }

    void save(Profile profile) {
        update(profile.id, write(profile));
    }

    void remove(Profile profile) {
        update(profile.id, null);
    }

    void addImported(List<Profile> imported) {
        synchronized (STORE_LOCK) {
            SharedPreferences.Editor editor = preferences.edit();
            JSONArray items = itemsForWrite(editor);
            for (Profile profile : imported) {
                profile.id = UUID.randomUUID().toString();
                items.put(write(profile));
            }
            editor.putString(ITEMS, items.toString()).apply();
        }
    }

    private void update(String id, JSONObject replacement) {
        synchronized (STORE_LOCK) {
            SharedPreferences.Editor editor = preferences.edit();
            JSONArray items = itemsForWrite(editor);
            JSONArray updated = new JSONArray();
            boolean replaced = false;
            for (int i = 0; i < items.length(); i++) {
                Object item = items.opt(i);
                boolean matches = item instanceof JSONObject && id.equals(((JSONObject) item).optString("id"));
                if (!matches || (replacement != null && replaced)) {
                    updated.put(item);
                } else if (replacement != null) {
                    updated.put(replacement);
                    replaced = true;
                }
            }
            if (replacement != null && !replaced) updated.put(replacement);
            if (replacement == null && id.equals(preferences.getString("active", ""))) editor.putString("active", "");
            editor.putString(ITEMS, updated.toString()).apply();
        }
    }

    private JSONArray itemsForWrite(SharedPreferences.Editor editor) {
        String stored = preferences.getString(ITEMS, "[]");
        try {
            return new JSONArray(stored);
        } catch (JSONException unreadable) {
            android.util.Log.w("KeyMappingPlus", "Recovering unreadable layout storage", unreadable);
            editor.putString(UNREADABLE_ITEMS, stored);
            return new JSONArray();
        }
    }

    static JSONObject write(Profile profile) {
        try {
            JSONObject json = new JSONObject();
            json.put("schema", 1).put("id", profile.id).put("name", profile.name)
                .put("package", profile.packageName).put("landscape", profile.landscape);
            JSONArray rules = new JSONArray();
            for (Rule rule : profile.rules) {
                rules.put(spot(rule.x, rule.y).put("key", rule.keyCode).put("tapOnDown", rule.tapOnDown)
                    .put("touchRadiusFraction", rule.touchRadiusFraction)
                    .put("tapOnRelease", rule.tapOnRelease).put("toggleMouse", rule.toggleMouse)
                    .put("mouseLookOnHold", rule.mouseLookOnHold.name())
                    .put("releaseOnly", rule.releaseOnly).put("repeatInterval", rule.repeatInterval).put("repeatDelay", rule.repeatDelay)
                    .put("timing", rule.timing.name()).put("longPressDelay", rule.longPressDelay).put("doublePressWindow", rule.doublePressWindow));
            }
            json.put("rules", rules);
            if (!profile.wheelDrags.isEmpty()) {
                JSONArray wheelDrags = new JSONArray();
                for (WheelDrag drag : profile.wheelDrags) {
                    wheelDrags.put(new JSONObject().put("up", drag.up)
                            .put("startX", drag.startX).put("startY", drag.startY)
                            .put("endX", drag.endX).put("endY", drag.endY).put("durationMs", drag.durationMs));
                }
                json.put("wheelDrags", wheelDrags);
            }
            Dial dial = profile.dial;
            if (dial != null) json.put("wasd", spot(dial.x, dial.y).put("inner", dial.inner)
                .put("outer", dial.outer).put("sprint", dial.sprint).put("delayMs", dial.delay)
                .put("up", dial.up).put("left", dial.left).put("down", dial.down).put("right", dial.right).put("sprintKey", dial.sprintKey));
            Look look = profile.look;
            if (look != null) json.put("look", spot(look.x, look.y).put("radius", look.radius)
                .put("sensitivity", look.sensitivity));
            ZoomSlider zoom = profile.zoomSlider;
            if (zoom != null) json.put("zoomSlider", new JSONObject().put("highX", zoom.highX).put("highY", zoom.highY)
                    .put("lowX", zoom.lowX).put("lowY", zoom.lowY).put("steps", zoom.steps)
                    .put("startPercent", zoom.startPercent).put("resetKey", zoom.resetKey));
            return json;
        } catch (JSONException invalid) {
            throw new IllegalArgumentException("Invalid profile", invalid);
        }
    }

    private static JSONObject spot(float x, float y) throws JSONException {
        return new JSONObject().put("x", x).put("y", y);
    }

    static Profile read(JSONObject json) throws JSONException {
        if (json.optInt("schema") != 1) throw new JSONException("Unsupported layout version");
        Profile profile = new Profile(json.getString("name"), json.optString("package"));
        if (profile.name.trim().isEmpty() || profile.name.length() > 200 || profile.packageName.length() > 255) {
            throw new JSONException("Invalid layout name or package name");
        }
        profile.id = json.optString("id", profile.id);
        profile.landscape = json.optBoolean("landscape", true);
        JSONArray list = json.getJSONArray("rules");
        if (list.length() > 100) throw new JSONException("Too many bindings");
        for (int i = 0; i < list.length(); i++) {
            JSONObject value = list.getJSONObject(i);
            Rule rule = new Rule(value.getInt("key"));
            if (rule.keyCode < 1 || rule.keyCode > 1000) throw new JSONException("Invalid key");
            rule.x = ratio(value, "x", rule.x);
            rule.y = ratio(value, "y", rule.y);
            rule.touchRadiusFraction = ratio(value, "touchRadiusFraction", rule.touchRadiusFraction);
            rule.tapOnDown = value.optBoolean("tapOnDown");
            rule.tapOnRelease = value.optBoolean("tapOnRelease");
            rule.releaseOnly = value.optBoolean("releaseOnly");
            rule.toggleMouse = value.optBoolean("toggleMouse");
            rule.repeatInterval = Math.min(10000, Math.max(0, value.optLong("repeatInterval", 0)));
            rule.repeatDelay = Math.min(10000, Math.max(0, value.optLong("repeatDelay", rule.repeatDelay)));
            if (rule.repeatInterval > 0 && (!rule.tapOnDown || rule.releaseOnly)) throw new JSONException("Invalid repeat mode");
            try { rule.timing = InputEngine.PressTiming.valueOf(value.optString("timing", "IMMEDIATE")); }
            catch (IllegalArgumentException invalid) { throw new JSONException("Invalid press trigger"); }
            if (rule.releaseOnly) {
                // Both editors hide press triggers for a release-only binding.
                // Older backups can still contain a stale double/long press selection.
                rule.tapOnRelease = true;
                rule.tapOnDown = false;
                rule.timing = InputEngine.PressTiming.IMMEDIATE;
            }
            try { rule.mouseLookOnHold = InputEngine.MouseLookOnHold.valueOf(value.optString("mouseLookOnHold", "OFF")); }
            catch (IllegalArgumentException invalid) { throw new JSONException("Invalid held mouse mode"); }
            if (rule.mouseLookOnHold == InputEngine.MouseLookOnHold.DRAG_KEY
                    && (rule.releaseOnly || rule.tapOnDown || rule.timing != InputEngine.PressTiming.IMMEDIATE)) {
                throw new JSONException("Dragging from a key needs an immediate touch hold");
            }
            rule.longPressDelay = Math.min(10000, Math.max(1, value.optLong("longPressDelay", rule.longPressDelay)));
            rule.doublePressWindow = Math.min(10000, Math.max(1, value.optLong("doublePressWindow", rule.doublePressWindow)));
            profile.rules.add(rule);
        }
        if (json.has("wheelDrags")) {
            JSONArray wheelDrags = json.getJSONArray("wheelDrags");
            if (wheelDrags.length() > MAX_WHEEL_DRAGS) throw new JSONException("Too many wheel drags");
            for (int i = 0; i < wheelDrags.length(); i++) {
                JSONObject value = wheelDrags.getJSONObject(i);
                WheelDrag drag = new WheelDrag();
                drag.up = value.optBoolean("up", drag.up);
                drag.startX = ratio(value, "startX", drag.startX);
                drag.startY = ratio(value, "startY", drag.startY);
                drag.endX = ratio(value, "endX", drag.endX);
                drag.endY = ratio(value, "endY", drag.endY);
                drag.durationMs = Math.min(WheelDrag.MAX_DURATION_MS,
                        Math.max(WheelDrag.MIN_DURATION_MS, value.optLong("durationMs", drag.durationMs)));
                profile.wheelDrags.add(drag);
            }
        }
        JSONObject dial = json.optJSONObject("wasd");
        if (dial != null) {
            profile.dial = new Dial();
            profile.dial.x = ratio(dial, "x", profile.dial.x);
            profile.dial.y = ratio(dial, "y", profile.dial.y);
            profile.dial.inner = Math.max(.005f, ratio(dial, "inner", profile.dial.inner));
            profile.dial.outer = Math.max(profile.dial.inner, ratio(dial, "outer", profile.dial.outer));
            profile.dial.sprint = dial.optBoolean("sprint");
            profile.dial.delay = Math.min(10000, Math.max(0, dial.optLong("delayMs", 400)));
            profile.dial.up = dial.optInt("up", profile.dial.up);
            profile.dial.left = dial.optInt("left", profile.dial.left);
            profile.dial.down = dial.optInt("down", profile.dial.down);
            profile.dial.right = dial.optInt("right", profile.dial.right);
            profile.dial.sprintKey = dial.optInt("sprintKey", profile.dial.sprintKey);
            java.util.Set<Integer> directions = new java.util.HashSet<>(java.util.Arrays.asList(profile.dial.up, profile.dial.left, profile.dial.down, profile.dial.right));
            if (directions.size() != 4 || java.util.Collections.min(directions) < 1 || directions.contains(profile.dial.sprintKey)
                    || profile.dial.sprintKey < -1 || profile.dial.sprintKey == 0) throw new JSONException("Invalid WASD keys");
        }
        JSONObject look = json.optJSONObject("look");
        if (look != null) {
            profile.look = new Look();
            profile.look.x = ratio(look, "x", profile.look.x);
            profile.look.y = ratio(look, "y", profile.look.y);
            profile.look.radius = Math.max(.005f, ratio(look, "radius", profile.look.radius));
            profile.look.sensitivity = bounded(look, "sensitivity", 1, .05f, 20);
        }
        JSONObject zoom = json.optJSONObject("zoomSlider");
        if (zoom != null) {
            ZoomSlider slider = new ZoomSlider();
            slider.highX = ratio(zoom, "highX", slider.highX);
            slider.highY = ratio(zoom, "highY", slider.highY);
            slider.lowX = ratio(zoom, "lowX", slider.lowX);
            slider.lowY = ratio(zoom, "lowY", slider.lowY);
            slider.steps = Math.min(ZoomSlider.MAX_STEPS, Math.max(ZoomSlider.MIN_STEPS, zoom.optInt("steps", slider.steps)));
            slider.startPercent = Math.min(100, Math.max(0, zoom.optInt("startPercent", slider.startPercent)));
            int resetKey = zoom.optInt("resetKey", slider.resetKey);
            if (resetKey == ZoomSlider.NO_RESET_KEY || (resetKey >= 1 && resetKey <= 1000)) slider.resetKey = resetKey;
            profile.zoomSlider = slider;
        }
        profile.ensureMouseLookRegion();
        return profile;
    }

    private static float ratio(JSONObject json, String field, float fallback) {
        return bounded(json, field, fallback, 0, 1);
    }

    private static float bounded(JSONObject json, String field, float fallback, float min, float max) {
        double value = json.optDouble(field, fallback);
        return Double.isFinite(value) ? (float) Math.max(min, Math.min(max, value)) : fallback;
    }

    static String keyName(int code) {
        switch (code) {
            case MOUSE_LEFT: return "鼠标左键";
            case MOUSE_RIGHT: return "鼠标右键";
            case MOUSE_MIDDLE: return "鼠标中键";
            case MOUSE_BACK: return "鼠标侧键 1";
            case MOUSE_FORWARD: return "鼠标侧键 2";
            default: return KeyEvent.keyCodeToString(code).replace("KEYCODE_", "");
        }
    }
}
