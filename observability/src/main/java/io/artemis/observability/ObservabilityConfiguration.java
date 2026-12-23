package io.artemis.observability;

import io.micronaut.context.annotation.ConfigurationProperties;
import io.micronaut.core.bind.annotation.Bindable;

/** The settings {@code artemis.observability} (UX-002), as text and checked. */
@ConfigurationProperties("artemis.observability")
public record ObservabilityConfiguration(
        @Bindable(defaultValue = "0.01") String traceSampleRate,
        @Bindable(defaultValue = "") String traceEndpoint
) {

    /**
     * @throws InvalidSettingException when the rate is not from 0 to 1, or the endpoint is neither empty
     *         nor an {@code http} or {@code https} URL; the message shows the endpoint without its secrets
     */
    public ObservabilityConfiguration {
        if (!traceSampleRate.matches("[0-9]*\\.?[0-9]+([eE]-?[0-9]+)?") || Double.parseDouble(traceSampleRate) > 1) {
            throw new InvalidSettingException("artemis.observability.trace-sample-rate", traceSampleRate,
                    "it must be a number from 0 to 1");
        }
        if (!TraceEndpoint.isValid(traceEndpoint)) {
            throw new InvalidSettingException("artemis.observability.trace-endpoint",
                    TraceEndpoint.withoutSecrets(traceEndpoint), "it must be empty, or an http or https URL "
                            + "with a valid host name, which has no '_'");
        }
    }

    double sampleRate() {
        return Double.parseDouble(traceSampleRate);
    }
}
