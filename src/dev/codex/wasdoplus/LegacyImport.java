package dev.codex.wasdoplus;

import android.util.JsonReader;
import android.util.JsonToken;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Imports controls with an equivalent representation in a Key Mapping Plus profile. */
final class LegacyImport {
    private static final int MAX_BYTES = 8 * 1024 * 1024;
    private static final int MAX_LAYOUTS = 200;
    private static final int MAX_RULES = 100;
    private static final int LEGACY_LAST_MOUSE_BUTTON = 314;
    private static final int DEFAULT_START_DELAY = InputEngine.Binding.DEFAULT_TURBO_DELAY_MS;
    private static final int DEFAULT_REPEAT_INTERVAL = InputEngine.Binding.DEFAULT_TURBO_INTERVAL_MS;

    static final class Result {
        final List<Profiles.Profile> profiles = new ArrayList<>();
        int skipped;
    }

    private LegacyImport() { }

    static Result read(byte[] data) throws IOException, JSONException {
        if (data.length > MAX_BYTES) throw new IOException("备份文件超过 8 MB");
        return read(readJson(hasZipHeader(data) ? readZip(data) : data));
    }

    static JSONObject readJson(byte[] data) throws IOException, JSONException {
        if (data.length > MAX_BYTES) throw new IOException("备份文件超过 8 MB");
        String source = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data)).toString();
        if (source.startsWith("\uFEFF")) source = source.substring(1);
        try (JsonReader reader = new JsonReader(new StringReader(source))) {
            reader.setLenient(false);
            Object document = readValue(reader, 0);
            if (!(document instanceof JSONObject) || reader.peek() != JsonToken.END_DOCUMENT) {
                throw new JSONException("备份应包含一个 JSON 对象");
            }
            return (JSONObject) document;
        }
    }

    static Result read(JSONObject root) throws JSONException {
        if (!"wasdo".equals(root.opt("app")) || integer(root, "format", 2) != 2) {
            throw new JSONException("请选择 Wasdo 格式 2 备份或分享文件");
        }
        JSONObject screen = root.optJSONObject("screen");
        if (screen == null) throw new JSONException("Wasdo 备份缺少原屏幕尺寸");
        int longEdge = (int) number(screen, "longEdge", 1, 32768, true);
        int shortEdge = (int) number(screen, "shortEdge", 1, longEdge, true);
        JSONArray layouts = root.optJSONArray("layouts");
        if (layouts == null || layouts.length() > MAX_LAYOUTS) {
            throw new JSONException("Wasdo 备份的布局列表无效或超出上限");
        }
        Result result = new Result();
        JSONObject settings = root.optJSONObject("settings");
        int repeatDelay = DEFAULT_START_DELAY;
        if (settings != null) {
            try {
                repeatDelay = integer(settings, "repeatStartDelayMs", DEFAULT_START_DELAY, 0, 10000);
            } catch (JSONException unsupportedSetting) {
                result.skipped++;
            }
            if (settings.optInt("repeatIntervalMs", DEFAULT_REPEAT_INTERVAL) != DEFAULT_REPEAT_INTERVAL) {
                result.skipped++;
            }
        }
        for (int i = 0; i < layouts.length(); i++) {
            try {
                readLayout(layouts.getJSONObject(i), longEdge, shortEdge, repeatDelay, result);
            } catch (JSONException invalidLayout) {
                result.skipped++;
            }
        }
        return result;
    }

    private static void readLayout(JSONObject layout, int longEdge, int shortEdge, int repeatDelay,
            Result result) throws JSONException {
        String name = layout.getString("name").trim();
        String game = layout.getString("game");
        if (name.isEmpty() || name.length() > 200 || game.length() > 255
                || !game.matches("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")) {
            throw new JSONException("布局名称或目标包名无效");
        }
        Profiles.Profile profile = new Profiles.Profile(name, game);
        profile.landscape = flag(layout, "landscape", false);
        int width = profile.landscape ? longEdge : shortEdge;
        int height = profile.landscape ? shortEdge : longEdge;
        JSONArray bindings = array(layout, "bindings");
        if (bindings.length() > 1000) throw new JSONException("Wasdo 布局含有过多控件");
        if (flag(layout, "enabled", false)) result.skipped++;
        if (Math.abs(layout.optDouble("hintAlpha", .6) - .6) > .00001) result.skipped++;
        for (int i = 0; i < bindings.length(); i++) {
            try {
                result.skipped += readBinding(profile, bindings.getJSONObject(i), width, height, repeatDelay);
            } catch (JSONException unsupportedBinding) {
                result.skipped++;
            }
        }
        result.profiles.add(profile);
    }

    private static int readBinding(Profiles.Profile profile, JSONObject binding, int width, int height,
            int repeatDelay) throws JSONException {
        JSONObject control = binding.getJSONObject("control");
        JSONArray keys = array(binding, "keys");
        String type = control.getString("type");
        String timing = binding.optString("timing", "PRESS");
        if (flag(binding, "toggle", false) || decimal(binding, "scale", 1, 0, 10) != 1) {
            return 1;
        }
        switch (type) {
            case "hold":
            case "turbo":
                if (keys.length() != 1 || profile.rules.size() >= MAX_RULES
                        || flag(control, "aimDrag", false)) return 1;
                Profiles.Rule rule = new Profiles.Rule(readKey(keys.getJSONObject(0)));
                JSONObject point = control.getJSONObject("point");
                rule.x = axis(point, "x", width);
                rule.y = axis(point, "y", height);
                switch (timing) {
                    case "PRESS":
                        break;
                    case "RELEASE":
                        rule.releaseOnly = true;
                        rule.tapOnRelease = true;
                        break;
                    case "LONG_PRESS":
                        rule.timing = InputEngine.PressTiming.LONG_PRESS;
                        rule.longPressDelay = integer(binding, "longPressMs",
                                InputEngine.Binding.DEFAULT_LONG_PRESS_MS, 1, 10000);
                        break;
                    case "DOUBLE_PRESS":
                        rule.timing = InputEngine.PressTiming.DOUBLE_PRESS;
                        rule.doublePressWindow = integer(binding, "doublePressMs",
                                InputEngine.Binding.DEFAULT_DOUBLE_PRESS_MS, 1, 10000);
                        break;
                    default:
                        return 1;
                }
                if (!rule.releaseOnly && "turbo".equals(type)) {
                    rule.tapOnDown = true;
                    rule.repeatInterval = integer(control, "intervalMs", DEFAULT_REPEAT_INTERVAL, 1, 10000);
                    rule.repeatDelay = repeatDelay;
                }
                profile.rules.add(rule);
                return 0;
            case "wasd":
                if (keys.length() != 0 || profile.dial != null || !"PRESS".equals(timing)) return 1;
                profile.dial = readDial(control, width, height);
                return 0;
            case "look":
                if (keys.length() != 0 || profile.look != null || !"PRESS".equals(timing)) return 1;
                profile.look = readLook(control, width, height);
                boolean usesAds = !control.has("adsKey") || !control.isNull("adsKey");
                return usesAds && control.optDouble("adsScale", .6) != 1 ? 1 : 0;
            default:
                return 1;
        }
    }

    private static Profiles.Dial readDial(JSONObject control, int width, int height) throws JSONException {
        if (integer(control, "directionLock", 8) != 8) throw new JSONException("不支持该摇杆方向模式");
        Profiles.Dial dial = new Profiles.Dial();
        dial.x = axis(control, "centerX", width);
        dial.y = axis(control, "centerY", height);
        double radius = radius(control, width, height);
        dial.inner = (float) (radius * decimal(control, "walkRatio", .6, 0, 4));
        dial.outer = (float) (radius * decimal(control, "sprintRatio", 1, 0, 4));
        if (dial.inner < .005f || dial.outer < dial.inner || dial.outer > 1) {
            throw new JSONException("摇杆半径超出支持范围");
        }
        dial.up = integer(control, "up", InputEngine.Joystick.KEY_W, 1, LEGACY_LAST_MOUSE_BUTTON);
        dial.left = integer(control, "left", InputEngine.Joystick.KEY_A, 1, LEGACY_LAST_MOUSE_BUTTON);
        dial.down = integer(control, "down", InputEngine.Joystick.KEY_S, 1, LEGACY_LAST_MOUSE_BUTTON);
        dial.right = integer(control, "right", InputEngine.Joystick.KEY_D, 1, LEGACY_LAST_MOUSE_BUTTON);
        if (dial.up == dial.left || dial.up == dial.down || dial.up == dial.right
                || dial.left == dial.down || dial.left == dial.right || dial.down == dial.right) {
            throw new JSONException("摇杆方向键必须各不相同");
        }
        dial.sprintKey = integer(control, "sprintKey", InputEngine.Joystick.NO_SPRINT_KEY,
                1, LEGACY_LAST_MOUSE_BUTTON);
        if (dial.sprintKey == dial.up || dial.sprintKey == dial.left
                || dial.sprintKey == dial.down || dial.sprintKey == dial.right) {
            throw new JSONException("冲刺键与摇杆方向键冲突");
        }
        return dial;
    }

    private static Profiles.Look readLook(JSONObject control, int width, int height) throws JSONException {
        double xSensitivity = decimal(control, "sensX", 1, .05, 20);
        double ySensitivity = decimal(control, "sensY", 1, .05, 20);
        if (xSensitivity != ySensitivity || !"LINEAR".equals(control.optString("curve", "LINEAR"))
                || flag(control, "invertY", false) || integer(control, "smoothing", 0) != 0) {
            throw new JSONException("不支持该视角控件的灵敏度、曲线或平滑设置");
        }
        Profiles.Look look = new Profiles.Look();
        look.x = axis(control, "centerX", width);
        look.y = axis(control, "centerY", height);
        look.radius = (float) radius(control, width, height);
        if (look.radius < .005f) throw new JSONException("视角半径过小");
        look.sensitivity = (float) xSensitivity;
        return look;
    }

    private static int readKey(JSONObject key) throws JSONException {
        int code = (int) number(key, "keyCode", 1, LEGACY_LAST_MOUSE_BUTTON, true);
        boolean mouse = code >= Profiles.MOUSE_LEFT;
        String device = key.optString("deviceClass", "ANY");
        if (array(key, "modifiers").length() != 0
                || (!"ANY".equals(device) && !(mouse ? "MOUSE" : "KEYBOARD").equals(device))) {
            throw new JSONException("不支持该绑定的组合键或设备类型");
        }
        return code;
    }

    private static float axis(JSONObject json, String field, int edge) throws JSONException {
        return (float) (number(json, field, 0, edge, true) / edge);
    }

    private static double radius(JSONObject json, int width, int height) throws JSONException {
        int shortEdge = Math.min(width, height);
        return number(json, "radius", 1, shortEdge, true) / shortEdge;
    }

    private static JSONArray array(JSONObject json, String field) throws JSONException {
        return json.has(field) ? json.getJSONArray(field) : new JSONArray();
    }

    private static boolean flag(JSONObject json, String field, boolean fallback) throws JSONException {
        if (!json.has(field)) return fallback;
        Object value = json.get(field);
        if (value instanceof Boolean) return (Boolean) value;
        throw new JSONException("布尔字段无效：" + field);
    }

    private static int integer(JSONObject json, String field, int fallback) throws JSONException {
        return integer(json, field, fallback, Integer.MIN_VALUE, Integer.MAX_VALUE);
    }

    private static int integer(JSONObject json, String field, int fallback, int min, int max) throws JSONException {
        return json.isNull(field) ? fallback : (int) number(json, field, min, max, true);
    }

    private static double decimal(JSONObject json, String field, double fallback, double min, double max)
            throws JSONException {
        return json.has(field) ? number(json, field, min, max, false) : fallback;
    }

    private static double number(JSONObject json, String field, double min, double max, boolean integral)
            throws JSONException {
        Object raw = json.get(field);
        double value = raw instanceof Number ? ((Number) raw).doubleValue() : Double.NaN;
        if (!Double.isFinite(value) || value < min || value > max || (integral && value != Math.rint(value))) {
            throw new JSONException("数值字段超出范围：" + field);
        }
        return value;
    }

    static boolean hasZipHeader(byte[] data) {
        return data.length >= 4 && data[0] == 'P' && data[1] == 'K' && data[2] == 3 && data[3] == 4;
    }

    private static byte[] readZip(byte[] data) throws IOException {
        ByteArrayOutputStream payload = null;
        int total = 0;
        int entries = 0;
        byte[] buffer = new byte[8192];
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(data))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (++entries > 64) throw new IOException("ZIP 文件条目过多");
                String name = entry.getName();
                boolean isPayload = !entry.isDirectory() && name.substring(name.lastIndexOf('/') + 1).equals("data.json");
                if (isPayload) {
                    if (payload != null) throw new IOException("ZIP 有多个 data.json");
                    payload = new ByteArrayOutputStream();
                }
                int amount;
                while ((amount = zip.read(buffer)) != -1) {
                    total += amount;
                    if (total > MAX_BYTES) throw new IOException("ZIP 解压内容超过 8 MB");
                    if (isPayload) payload.write(buffer, 0, amount);
                }
            }
        }
        if (payload == null) throw new IOException("ZIP 缺少 data.json");
        return payload.toByteArray();
    }

    private static Object readValue(JsonReader reader, int depth) throws IOException, JSONException {
        if (depth >= 48) throw new JSONException("备份 JSON 嵌套过深");
        switch (reader.peek()) {
            case BEGIN_OBJECT:
                JSONObject object = new JSONObject();
                reader.beginObject();
                while (reader.hasNext()) {
                    String name = reader.nextName();
                    if (object.has(name)) throw new JSONException("备份 JSON 含有重复字段：" + name);
                    object.put(name, readValue(reader, depth + 1));
                }
                reader.endObject();
                return object;
            case BEGIN_ARRAY:
                JSONArray array = new JSONArray();
                reader.beginArray();
                while (reader.hasNext()) array.put(readValue(reader, depth + 1));
                reader.endArray();
                return array;
            case STRING:
                return reader.nextString();
            case NUMBER:
                double value = reader.nextDouble();
                if (!Double.isFinite(value)) throw new JSONException("备份 JSON 数值超出范围");
                return value;
            case BOOLEAN:
                return reader.nextBoolean();
            case NULL:
                reader.nextNull();
                return JSONObject.NULL;
            default:
                throw new JSONException("备份 JSON 格式无效");
        }
    }
}
