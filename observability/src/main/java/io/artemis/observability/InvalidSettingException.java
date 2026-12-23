package io.artemis.observability;

/** A setting whose value breaks its rule; the message is "Invalid setting value" of UX-002. */
public final class InvalidSettingException extends IllegalArgumentException {

    private static final long serialVersionUID = 1L;

    /** @param rule what the value must be, such as {@code it must be a number from 0 to 1} */
    public InvalidSettingException(String name, String value, String rule) {
        super("Setting '" + name + "' has invalid value '" + value + "': " + rule + ". Fix it, then restart.");
    }
}
