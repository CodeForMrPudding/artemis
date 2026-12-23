package io.artemis.observability;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;

/** The rules of {@code artemis.observability.trace-endpoint}, and its form without secrets (DES-011). */
final class TraceEndpoint {

    private TraceEndpoint() {
    }

    /** Whether {@code value} is empty, or an {@code http} or {@code https} URL with a host. */
    static boolean isValid(String value) {
        if (value.isEmpty()) {
            return true;
        }
        try {
            URI uri = new URI(value);
            String scheme = uri.getScheme();
            return scheme != null && uri.getHost() != null && uri.getPort() <= 65_535 && uri.getPort() != 0
                    && (scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"));
        } catch (URISyntaxException e) {
            return false;
        }
    }

    static boolean isEncrypted(String value) {
        return value.toLowerCase(Locale.ROOT).startsWith("https:");
    }

    /** The endpoint for a log line: without user name, password, query and fragment, also when it is not valid. */
    static String withoutSecrets(String value) {
        String shown = value.replaceFirst("[?#].*$", "");
        int at = shown.lastIndexOf('@');
        if (at < 0) {
            return shown;
        }
        int scheme = shown.indexOf("://");
        return (scheme >= 0 && scheme < at ? shown.substring(0, scheme + 3) : "") + shown.substring(at + 1);
    }
}
