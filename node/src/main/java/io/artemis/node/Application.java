package io.artemis.node;

import java.net.BindException;

import io.artemis.observability.InvalidSettingException;
import io.artemis.observability.Logs;
import io.artemis.observability.Meters;
import io.artemis.observability.MonitoringConfiguration;
import io.artemis.observability.NodeIdentity;
import io.artemis.observability.Readiness;
import io.artemis.observability.Spans;
import io.micronaut.context.ApplicationContext;
import io.micronaut.runtime.Micronaut;
import io.micronaut.runtime.server.EmbeddedServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Starts the node: settings, log and metrics, then the monitoring port (DES-001 Start-up, as far as it is
 * built). A start that fails writes why and ends the process with status 1. At the end the node closes
 * first, and the log is written out last (DES-011 Logs).
 */
public class Application {

    private static final Logger LOG = LoggerFactory.getLogger(Application.class);

    public static void main(String[] args) {
        ApplicationContext context = Micronaut.build(args).mainClass(Application.class).build();
        try {
            start(context);
        } catch (RuntimeException e) {
            reportFailure(e);
            context.close();
            System.exit(1);
        }
        Runtime.getRuntime().addShutdownHook(new Thread(() -> stop(context), "shutdown"));
    }

    private static void start(ApplicationContext context) {
        context.start();
        // Asking for these checks the settings of `observability` before anything opens (REQ-014 AC7).
        MonitoringConfiguration monitoring = context.getBean(MonitoringConfiguration.class);
        context.getBean(Spans.class);
        Logs.bind(context.getBean(NodeIdentity.class).id(), context.getBean(Meters.class));
        try {
            context.getBean(EmbeddedServer.class).start();
        } catch (RuntimeException e) {
            throw causeOf(e, BindException.class) == null ? e : monitoring.cannotBind();
        }
        LOG.info("The monitoring port {} is open", monitoring.portNumber());
    }

    private static void reportFailure(RuntimeException e) {
        InvalidSettingException setting = causeOf(e, InvalidSettingException.class);
        if (setting != null) {
            Logs.startFailed("Invalid setting value", setting.getMessage(), null);
        } else {
            Logs.startFailed(null, "The node could not start", e);
        }
    }

    /** One ordered sequence in one hook: hooks run side by side, and the last lines must not be lost. */
    private static void stop(ApplicationContext context) {
        try {
            context.getBean(NodeReadiness.class).publish(Readiness.Answer.notReady("shutting down"));
            context.close();
            LOG.info("The node has stopped");
        } finally {
            Logs.flush();
        }
    }

    private static <T extends Throwable> T causeOf(Throwable error, Class<T> type) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (type.isInstance(cause)) {
                return type.cast(cause);
            }
        }
        return null;
    }
}
