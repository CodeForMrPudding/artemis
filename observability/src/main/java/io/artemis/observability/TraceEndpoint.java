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

    /** The endpoint as the exporter takes it, which knows the scheme in lower case only. */
    static String withLowerCaseScheme(String value) {
        int end = value.indexOf(':');
        return value.substring(0, end).toLowerCase(Locale.ROOT) + value.substring(end);
    }

    /**
     * The endpoint for a log line: without user name, password, query and fragment, also when it is not
     * valid. An {@code @} after a {@code ?} or {@code #} may end a password that holds one, so then
     * nothing after the scheme is shown.
     */
    static String withoutSecrets(String value) {
        int scheme = value.indexOf("://");
        String start = scheme >= 0 && value.substring(0, scheme).matches("[A-Za-z][A-Za-z0-9+.-]*")
                ? value.substring(0, scheme + 3) : "";
        String rest = value.substring(start.length());
        int end = 0;
        while (end < rest.length() && rest.charAt(end) != '?' && rest.charAt(end) != '#') {
            end++;
        }
        if (rest.indexOf('@', end) >= 0) {
            return start + "…";
        }
        return start + rest.substring(rest.lastIndexOf('@') + 1, end);
    }
}
