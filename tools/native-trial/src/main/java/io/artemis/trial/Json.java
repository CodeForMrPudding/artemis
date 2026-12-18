package io.artemis.trial;

/** A check that a text is one JSON value, so the trial needs no JSON library. Strict on structure and strings;
 * lenient on numbers, which accepts any run of digits, signs, points and exponents. */
final class Json {

    private final String s;
    private int i;

    private Json(String s) {
        this.s = s;
    }

    static boolean isValid(String text) {
        Json j = new Json(text);
        try {
            j.space();
            j.value();
            j.space();
            return j.i == text.length();
        } catch (IllegalStateException | IndexOutOfBoundsException e) {
            return false;
        }
    }

    private void space() {
        while (i < s.length() && " \t\r\n".indexOf(s.charAt(i)) >= 0) {
            i++;
        }
    }

    private void expect(char c) {
        if (s.charAt(i++) != c) {
            throw new IllegalStateException();
        }
    }

    private void value() {
        char c = s.charAt(i);
        switch (c) {
            case '{' -> object();
            case '[' -> array();
            case '"' -> string();
            case 't' -> word("true");
            case 'f' -> word("false");
            case 'n' -> word("null");
            default -> number();
        }
    }

    private void object() {
        expect('{');
        space();
        if (s.charAt(i) == '}') {
            i++;
            return;
        }
        while (true) {
            space();
            string();
            space();
            expect(':');
            space();
            value();
            space();
            if (s.charAt(i) == ',') {
                i++;
                continue;
            }
            expect('}');
            return;
        }
    }

    private void array() {
        expect('[');
        space();
        if (s.charAt(i) == ']') {
            i++;
            return;
        }
        while (true) {
            space();
            value();
            space();
            if (s.charAt(i) == ',') {
                i++;
                continue;
            }
            expect(']');
            return;
        }
    }

    private void string() {
        expect('"');
        while (true) {
            char c = s.charAt(i++);
            if (c == '"') {
                return;
            }
            if (c < 0x20) {
                throw new IllegalStateException();
            }
            if (c == '\\') {
                char e = s.charAt(i++);
                if (e == 'u') {
                    for (int k = 0; k < 4; k++) {
                        if (Character.digit(s.charAt(i++), 16) < 0) {
                            throw new IllegalStateException();
                        }
                    }
                } else if ("\"\\/bfnrt".indexOf(e) < 0) {
                    throw new IllegalStateException();
                }
            }
        }
    }

    private void word(String w) {
        if (!s.startsWith(w, i)) {
            throw new IllegalStateException();
        }
        i += w.length();
    }

    private void number() {
        int start = i;
        if (s.charAt(i) == '-') {
            i++;
        }
        while (i < s.length() && "0123456789.eE+-".indexOf(s.charAt(i)) >= 0) {
            i++;
        }
        if (i == start) {
            throw new IllegalStateException();
        }
    }
}
