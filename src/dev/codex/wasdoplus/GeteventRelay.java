package dev.codex.wasdoplus;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/** Copies keyboard transitions and device lifecycle records from getevent -t. */
final class GeteventRelay {
    private static final int CHUNK_BYTES = 4096;
    private static final int MAX_RECORD_BYTES = 1024;

    private GeteventRelay() { }

    static void copy(InputStream source, OutputStream destination) throws IOException {
        byte[] input = new byte[CHUNK_BYTES];
        byte[] record = new byte[MAX_RECORD_BYTES];
        byte[] accepted = new byte[CHUNK_BYTES + MAX_RECORD_BYTES];
        int length = 0;
        for (int amount; (amount = source.read(input)) != -1;) {
            int forwarded = 0;
            for (int i = 0; i < amount; i++) {
                byte value = input[i];
                if (value == '\n') {
                    if (keep(record, length)) {
                        System.arraycopy(record, 0, accepted, forwarded, length);
                        forwarded += length;
                        accepted[forwarded++] = '\n';
                    }
                    length = 0;
                } else if (length >= 0) {
                    // A stock lexical record fits this buffer. Discard a longer line until LF.
                    if (length == record.length) length = -1;
                    else record[length++] = value;
                }
            }
            if (forwarded != 0) destination.write(accepted, 0, forwarded);
        }
        if (keep(record, length)) destination.write(record, 0, length);
    }

    private static boolean keep(byte[] line, int length) {
        if (starts(line, 0, length, "add device ") || starts(line, 0, length, "remove device ")) return true;
        if (length <= 0 || line[0] != '[') return false;
        int colon = 1;
        while (colon < length && line[colon] != ':') colon++;
        int typeStart = skipSpaces(line, colon + 1, length);
        if (starts(line, typeStart, length, "0000")) {
            int codeStart = skipSpaces(line, typeStart + 4, length);
            return starts(line, codeStart, length, "0003") && isSpace(line, codeStart + 4, length);
        }
        if (!starts(line, typeStart, length, "0001") || !isSpace(line, typeStart + 4, length)) return false;
        int codeStart = skipSpaces(line, typeStart + 4, length);
        int code = scanCode(line, codeStart, length);
        if (code < 0 || !isSpace(line, codeStart + 4, length)) return false;
        int stateStart = skipSpaces(line, codeStart + 4, length);
        boolean edge = starts(line, stateStart, length, "00000000") || starts(line, stateStart, length, "00000001");
        return edge && skipSpaces(line, stateStart + 8, length) == length;
    }

    private static boolean starts(byte[] line, int start, int length, String token) {
        if (start + token.length() > length) return false;
        for (int i = 0; i < token.length(); i++) {
            if (line[start + i] != token.charAt(i)) return false;
        }
        return true;
    }

    private static int skipSpaces(byte[] line, int start, int length) {
        while (isSpace(line, start, length)) start++;
        return start;
    }

    private static boolean isSpace(byte[] line, int offset, int length) {
        if (offset >= length) return false;
        return line[offset] == ' ' || line[offset] == '\t' || line[offset] == '\r';
    }

    private static int scanCode(byte[] line, int start, int length) {
        if (start + 4 > length) return -1;
        int result = 0;
        for (int offset = start; offset < start + 4; offset++) {
            int digit = Character.digit(line[offset], 16);
            if (digit < 0) return -1;
            result = (result << 4) | digit;
        }
        return result;
    }
}
