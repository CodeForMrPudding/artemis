package io.artemis.node;

import java.net.BindException;

import io.artemis.observability.InvalidSettingException;
import io.artemis.observability.Logs;
import io.artemis.observability.Meters;
import io.artemis.observability.MonitoringConfiguration;
import io.artemis.observability.NodeIdentity;
import io.artemis.observability.Readiness;
import io.artemis.observability.Spans;
import io.artemis.storage.StorageConfiguration;
import io.micronaut.context.ApplicationContext;
import io.micronaut.runtime.Micronaut;
import io.micronaut.runtime.server.EmbeddedServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Starts the node: settings, log and metrics, then the monitoring port (DES-001 Start-up, as far as it is
 * built). A start that fails, for whatever reason, writes why and ends the process with status 1. At the
 * end the node closes first, and the log is written out last (DES-011 Logs).
 */
public class Application {

    private static final Logger LOG = LoggerFactory.getLogger(Application.class);

    private static volatile boolean started;

    public static void main(String[] args) {
        Thread.setDefaultUncaughtExceptionHandler((thread, e) ->
                LOG.error("A thread ended because nothing caught an error. This is a fault in Artemis: report it "
                        + "with this line.", e));
        ApplicationContext context = Micronaut.build(args).mainClass(Application.class).build();
        // Before the start, so a stop signal during it does not lose the lines that wait.
        Runtime.getRuntime().addShutdownHook(new Thread(() -> stop(context), "shutdown"));
        try {
            start(context);
            started = true;
        } catch (Throwable e) {
            try {
                reportFailure(e);
                close(context);
            } finally {
                // The hook writes out what the closing logged.
                System.exit(1);
            }
        }
    }

    private static void start(ApplicationContext context) {
        context.start();
        // Asking for these checks the settings of `storage` and `observability` before anything opens (REQ-014 AC7).
        context.getBean(StorageConfiguration.class);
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

    private static void reportFailure(Throwable e) {
        InvalidSettingException setting = causeOf(e, InvalidSettingException.class);
        if (setting != null) {
            Logs.startFailed("Invalid setting value", setting.getMessage(), null);
        } else {
            Logs.startFailed(null, "The node could not start. The field 'error' shows where it failed; "
                    + "fix the cause, then restart.", e);
        }
    }

    /** One ordered sequence in one hook: hooks run side by side, and the last lines must not be lost. */
    private static void stop(ApplicationContext context) {
        try {
            if (started) {
                context.getBean(NodeReadiness.class).publish(Readiness.Answer.notReady("shutting down"));
                close(context);
                LOG.info("The node has stopped");
            }
        } finally {
            Logs.flush();
        }
    }

    private static void close(ApplicationContext context) {
        try {
            context.close();
        } catch (Throwable e) {
            LOG.error("A part of the node did not close. This is a fault in Artemis: report it with this line.", e);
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
