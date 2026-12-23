package io.artemis.observability;

import io.micronaut.context.annotation.ConfigurationProperties;
import io.micronaut.core.bind.annotation.Bindable;

/**
 * The settings {@code artemis.monitoring} (UX-002).
 *
 * @param port text, so that a value that is no number gets the message of UX-002 too
 */
@ConfigurationProperties("artemis.monitoring")
public record MonitoringConfiguration(@Bindable(defaultValue = "9090") String port) {

    static final String PORT = "artemis.monitoring.port";

    /** @throws InvalidSettingException when the port is not from 1 to 65,535 */
    public MonitoringConfiguration {
        if (!port.matches("[0-9]{1,5}") || Integer.parseInt(port) < 1 || Integer.parseInt(port) > 65_535) {
            throw new InvalidSettingException(PORT, port, "it must be a port from 1 to 65535");
        }
    }

    /** The port as a number. */
    public int portNumber() {
        return Integer.parseInt(port);
    }

    /** What stops the start when the port cannot be bound (DES-001). */
    public InvalidSettingException cannotBind() {
        return new InvalidSettingException(PORT, port,
                "this port cannot be opened, because another program uses it or this account may not open it");
    }
}
