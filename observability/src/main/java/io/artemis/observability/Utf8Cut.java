package io.artemis.observability;

/** Cuts text to a number of UTF-8 bytes, and says how many bytes are left out (DES-011 Logs). */
final class Utf8Cut {

    private Utf8Cut() {
    }

    /** The UTF-8 bytes of {@code text}; an unpaired surrogate counts as 3, as the character it stands for. */
    static long length(CharSequence text) {
        long bytes = 0;
        for (int i = 0; i < text.length(); i++) {
            int width = width(text, i);
            bytes += width;
            if (width == 4) {
                i++;
            }
        }
        return bytes;
    }

    /** {@code text} when it has at most {@code maxBytes}; otherwise its start with a note of the bytes left out. */
    static String cut(String text, int maxBytes) {
        // No character takes more than 3 bytes for each char, so short text needs no counting.
        if (text.length() * 3L <= maxBytes) {
            return text;
        }
        int bytes = 0;
        int end = 0;
        while (end < text.length()) {
            int width = width(text, end);
            if (bytes + width > maxBytes) {
                return text.substring(0, end) + leftOut(length(text) - bytes);
            }
            bytes += width;
            end += width == 4 ? 2 : 1;
        }
        return text;
    }

    static String leftOut(long bytes) {
        return "… " + bytes + " bytes left out";
    }

    private static int width(CharSequence text, int i) {
        char c = text.charAt(i);
        if (c < 0x80) {
            return 1;
        }
        if (c < 0x800) {
            return 2;
        }
        boolean pair = Character.isHighSurrogate(c) && i + 1 < text.length()
                && Character.isLowSurrogate(text.charAt(i + 1));
        return pair ? 4 : 3;
    }
}
