package dev.codex.wasdoplus;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public final class LegacyImportTest {
    public static void main(String[] args) throws Exception {
        String json = "{\"app\":\"wasdo\",\"format\":2,\"appVersion\":202,"
                + "\"screen\":{\"longEdge\":2400,\"shortEdge\":1080},"
                + "\"settings\":{\"repeatStartDelayMs\":320},"
                + "\"layouts\":[{\"game\":\"dev.example.game\",\"name\":\"测试布局\",\"landscape\":true,"
                + "\"bindings\":["
                + "{\"keys\":[{\"keyCode\":62}],\"control\":{\"type\":\"turbo\",\"intervalMs\":80,\"point\":{\"x\":1800,\"y\":540}}},"
                + "{\"keys\":[{\"keyCode\":310,\"deviceClass\":\"MOUSE\"}],\"timing\":\"RELEASE\",\"control\":{\"type\":\"hold\",\"point\":{\"x\":1200,\"y\":810}}},"
                + "{\"keys\":[{\"keyCode\":33}],\"timing\":\"LONG_PRESS\",\"longPressMs\":610,\"control\":{\"type\":\"hold\",\"point\":{\"x\":1400,\"y\":810}}},"
                + "{\"keys\":[{\"keyCode\":34}],\"timing\":\"DOUBLE_PRESS\",\"control\":{\"type\":\"hold\",\"point\":{\"x\":1500,\"y\":810}}},"
                + "{\"control\":{\"type\":\"wasd\",\"centerX\":480,\"centerY\":810,\"radius\":108,\"walkRatio\":0.6,\"sprintKey\":59}},"
                + "{\"control\":{\"type\":\"look\",\"centerX\":1200,\"centerY\":540,\"radius\":216,\"adsKey\":null}},"
                + "{\"control\":{\"type\":\"sequence\"}}]}]}";
        byte[] plain = utf8("\uFEFF" + json);
        checkLayout(LegacyImport.read(plain));
        checkLayout(LegacyImport.read(zip(plain, "data.json")));

        String portrait = json.replace("\"landscape\":true", "\"landscape\":false");
        LegacyImport.Result restored = LegacyImport.read(utf8(portrait));
        check(!restored.profiles.get(0).landscape && restored.profiles.get(0).rules.isEmpty(),
                "Portrait layout accepted points beyond its source width");

        rejects(() -> LegacyImport.read(zip(plain, "data.json", "duplicate/data.json")));
        rejects(() -> LegacyImport.read(zip(plain, "details.json")));
        rejects(() -> LegacyImport.read(zip(new byte[8 * 1024 * 1024 + 1], "data.json")));
        rejects(() -> LegacyImport.readJson(utf8("{\"a\":1,\"a\":2}")));
        rejects(() -> LegacyImport.readJson(utf8("{a:1}")));
        rejects(() -> LegacyImport.readJson(utf8("{\"a\":" + "[".repeat(50) + "0" + "]".repeat(50) + "}")));
        checksButtonTouchRadiusRoundTrip();
        checksReleaseOnlyTiming();
        System.out.println("LegacyImport: JSON, ZIP, orientation, malformed data and touch radius checks passed");
    }

    private static void checksReleaseOnlyTiming() throws JSONException {
        for (String timing : new String[] {"LONG_PRESS", "DOUBLE_PRESS"}) {
            JSONObject rule = new JSONObject().put("key", 62).put("tapOnDown", true)
                    .put("timing", timing).put("releaseOnly", true);
            JSONObject layout = new JSONObject().put("schema", 1).put("name", "Test")
                    .put("rules", new org.json.JSONArray().put(rule));
            Profiles.Rule saved = Profiles.read(layout).rules.get(0);
            check(saved.releaseOnly && saved.tapOnRelease && !saved.tapOnDown
                    && saved.timing == InputEngine.PressTiming.IMMEDIATE,
                    "Release-only binding kept an incompatible press trigger");
        }
    }

    private static void checkLayout(LegacyImport.Result result) {
        check(result.profiles.size() == 1 && result.skipped == 1, "Incorrect profile or skip count");
        Profiles.Profile layout = result.profiles.get(0);
        check(layout.landscape && layout.name.equals("测试布局") && layout.packageName.equals("dev.example.game"),
                "Incorrect package, name or direction");
        check(layout.rules.size() == 4, "Supported rules were not imported");
        Profiles.Rule turbo = layout.rules.get(0);
        check(turbo.tapOnDown && turbo.repeatInterval == 80 && turbo.repeatDelay == 320
                && near(turbo.x, .75f) && near(turbo.y, .5f), "Turbo options or positions were lost");
        check(near(turbo.touchRadiusFraction, .5f), "Wasdo import did not default to a 50% button radius");
        Profiles.Rule release = layout.rules.get(1);
        check(release.keyCode == 310 && release.releaseOnly && release.tapOnRelease,
                "Mouse release trigger was not preserved");
        Profiles.Rule longPress = layout.rules.get(2);
        check(longPress.timing == InputEngine.PressTiming.LONG_PRESS && longPress.longPressDelay == 610,
                "Long-press delay was not preserved");
        Profiles.Rule doublePress = layout.rules.get(3);
        check(doublePress.timing == InputEngine.PressTiming.DOUBLE_PRESS && doublePress.doublePressWindow == 250,
                "Double-press default was not applied");
        check(layout.dial.sprintKey == 59 && near(layout.dial.inner, .06f) && near(layout.dial.outer, .1f),
                "Incorrect WASD radii or sprint key");
        check(layout.look != null && near(layout.look.radius, .2f), "Incorrect look radius");
    }

    private static void checksButtonTouchRadiusRoundTrip() throws JSONException {
        JSONObject existing = new JSONObject("{\"schema\":1,\"name\":\"Test\",\"rules\":[{\"key\":62},{\"key\":59}]}");
        Profiles.Profile profile = Profiles.read(existing);
        check(near(profile.rules.get(0).touchRadiusFraction, .5f), "Existing layout did not default to 50%");
        check(near(new Profiles.Rule(62).touchRadiusFraction, .5f), "New rule did not default to 50%");
        profile.rules.get(0).touchRadiusFraction = .375f;
        profile.rules.get(1).touchRadiusFraction = 0;
        Profiles.Profile restored = Profiles.read(new JSONObject(Profiles.write(profile).toString()));
        check(near(restored.rules.get(0).touchRadiusFraction, .375f), "Fractional percent was lost on round trip");
        check(restored.rules.get(1).touchRadiusFraction == 0, "Explicit 0% was lost on round trip");
    }

    private static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] zip(byte[] data, String... names) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            for (String name : names) {
                zip.putNextEntry(new ZipEntry(name));
                zip.write(data);
                zip.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    private static void rejects(CheckedAction action) throws Exception {
        try {
            action.run();
        } catch (IOException | JSONException expected) {
            return;
        }
        throw new AssertionError("Invalid backup was accepted");
    }

    @FunctionalInterface
    private interface CheckedAction {
        void run() throws Exception;
    }

    private static boolean near(float actual, float expected) {
        return Math.abs(actual - expected) < .0001f;
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
