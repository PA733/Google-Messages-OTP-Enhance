package com.ypemc.messagesotpenhance;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.regex.Pattern;

/**
 * A grammar is a protobuf with repeated field 1 (rule). A rule contains the pattern
 * (1), its capture index (2), and sometimes a second validation expression (4).
 * Prepend complete records from the chosen engine. Keep the native table intact as a fallback.
 */
final class GrammarExtension {
    private static final int MAX_BYTES = 256 * 1024;
    private final byte[] prefix;
    private byte[] previous;
    private byte[] merged;

    GrammarExtension() {
        this(Languages.patterns());
    }

    GrammarExtension(String[] patterns) {
        ByteArrayOutputStream extra = new ByteArrayOutputStream();
        for (String source : patterns) {
            Pattern pattern = Pattern.compile(source, Pattern.UNICODE_CASE);
            if (pattern.matcher("").groupCount() != 1 || pattern.matcher("").find()) {
                throw new IllegalArgumentException("Invalid language rule");
            }
            ByteArrayOutputStream part = new ByteArrayOutputStream();
            fieldOne(part, source.getBytes(StandardCharsets.UTF_8));
            part.write(0x10);
            part.write(1);
            fieldOne(extra, part.toByteArray());
        }
        prefix = extra.toByteArray();
    }

    synchronized byte[] extend(byte[] original) {
        if (original == null || original.length == 0 || original.length > MAX_BYTES) return original;
        if (Arrays.equals(original, previous)) return merged;
        if (alreadyExtended(original) || !new Reader(original).isGrammar()) return original;

        byte[] result = Arrays.copyOf(prefix, original.length + prefix.length);
        System.arraycopy(original, 0, result, prefix.length, original.length);
        previous = original.clone();
        merged = result;
        return result;
    }

    private boolean alreadyExtended(byte[] bytes) {
        if (bytes.length < prefix.length) return false;
        for (int i = 0; i < prefix.length; i++) {
            if (bytes[i] != prefix[i]) return false;
        }
        return true;
    }

    private static void fieldOne(ByteArrayOutputStream output, byte[] data) {
        output.write(0x0a);
        int length = data.length;
        while (length > 127) {
            output.write(0x80 | (length & 127));
            length >>>= 7;
        }
        output.write(length);
        output.write(data, 0, data.length);
    }

    /** Reject unknown wire formats. The reader never turns input bytes into text. */
    private static final class Reader {
        private final byte[] bytes;
        private int at;

        Reader(byte[] bytes) {
            this.bytes = bytes;
        }

        private int next(int limit) {
            // All supported lengths, field numbers and group indices fit in three bytes.
            int value = 0;
            for (int shift = 0; shift <= 14 && at < limit; shift += 7) {
                int b = bytes[at++] & 255;
                value |= (b & 127) << shift;
                if (b < 128) return value;
            }
            return -1;
        }

        boolean isGrammar() {
            while (at < bytes.length) {
                if (next(bytes.length) != 10) return false;
                int size = next(bytes.length);
                if (size <= 0 || size > bytes.length - at || !isRule(at + size)) return false;
            }
            return true;
        }

        private boolean isRule(int end) {
            boolean expression = false, group = false, validator = false;
            while (at < end) {
                int tag = next(end);
                if (tag == 16 && !group) {
                    int index = next(end);
                    if (index < 1 || index > 1024) return false;
                    group = true;
                } else if ((tag == 10 && !expression) || (tag == 34 && !validator)) {
                    int size = next(end);
                    if (size < 0 || size > end - at || (tag == 10 && size == 0)) return false;
                    at += size;
                    if (tag == 10) expression = true;
                    else validator = true;
                } else {
                    return false;
                }
            }
            return expression && group;
        }
    }
}
