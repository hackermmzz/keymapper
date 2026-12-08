package dev.codex.wasdoplus;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

public final class GeteventRelayTest {
    private static final String ADD = "add device 6: /dev/input/event6\n";
    private static final String REMOVE = "remove device 7: /dev/input/event6\n";
    private static final String MOVE = "[ 108.124018] /dev/input/event10: 0002 0000 fffffffe\n";
    private static final String REPORT = "[ 108.124018] /dev/input/event10: 0000 0000 00000000\n";
    private static final String KEY_DOWN = "[ 108.124020] /dev/input/event6: 0001 0011 00000001\n";
    private static final String KEY_UP = "[ 108.124021] /dev/input/event6: 0001 0011 00000000\n";
    private static final String KEY_REPEAT = "[ 108.124021] /dev/input/event6: 0001 0011 00000002\n";
    private static final String SYN_DROPPED = "[ 108.124021] /dev/input/event6: 0000 0003 00000000\n";
    private static final String VENDOR_KEY = "[ 108.124021] /dev/input/event8:\t0001  FFA0  00000000\r\n";

    public static void main(String[] args) throws IOException {
        String kept = ADD + KEY_DOWN + VENDOR_KEY + KEY_UP + SYN_DROPPED + REMOVE;
        String mixed = ADD + MOVE + KEY_DOWN + REPORT + VENDOR_KEY + KEY_REPEAT + KEY_UP + SYN_DROPPED + REMOVE;
        assertEqual(kept, relay(mixed, 4096));
        assertEqual(kept, relay(mixed, 1));
        assertEqual(kept, relay(mixed, 53));
        assertEqual(KEY_DOWN, relay("a".repeat(5400) + "\n" + KEY_DOWN, 4096));
        assertEqual(KEY_DOWN.stripTrailing(), relay(KEY_DOWN.stripTrailing(), 4096));
        assertEqual("", relay(MOVE + REPORT + ": 0000 0003 false\n" + KEY_REPEAT, 4096));

        ByteArrayOutputStream output = new ByteArrayOutputStream();
        InputStream firstThenMove = new ByteArrayInputStream(utf8(KEY_DOWN + MOVE)) {
            private int reads;

            @Override
            public int read(byte[] destination) {
                if (reads++ != 0) assertEqual(KEY_DOWN, output.toString(StandardCharsets.UTF_8));
                return read(destination, 0, KEY_DOWN.length());
            }
        };
        GeteventRelay.copy(firstThenMove, output);
        String highRate = (MOVE + REPORT).repeat(10_000) + KEY_DOWN + KEY_UP;
        assertEqual(KEY_DOWN + KEY_UP, relay(highRate, 4096));
        System.out.printf("Relay cases passed. 10,000 mouse packets with two lines each: %,d → %d bytes.%n",
                highRate.length(), KEY_DOWN.length() + KEY_UP.length());
    }

    private static String relay(String input, int chunk) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        InputStream stream = new ByteArrayInputStream(utf8(input)) {
            @Override
            public int read(byte[] destination) {
                return read(destination, 0, chunk);
            }
        };
        GeteventRelay.copy(stream, output);
        return output.toString(StandardCharsets.UTF_8);
    }

    private static byte[] utf8(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private static void assertEqual(String expected, String actual) {
        if (!expected.equals(actual)) throw new AssertionError("Expected " + expected + " but got " + actual);
    }
}
