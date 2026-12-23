package io.artemis.observability;

import io.micronaut.context.event.BeanCreatedEvent;
import io.micronaut.context.event.BeanCreatedEventListener;
import io.micronaut.http.netty.channel.ChannelPipelineCustomizer;
import io.micronaut.http.server.netty.NettyServerCustomizer;
import io.micronaut.http.server.netty.configuration.NettyHttpServerConfiguration;
import io.netty.channel.Channel;
import jakarta.inject.Singleton;

/**
 * Makes Micronaut's one HTTP server the monitoring port of DES-011: on {@code artemis.monitoring.port},
 * on every interface, with the limits of {@link PortLimits}. Nothing else serves HTTP in Artemis.
 */
final class MonitoringServer {

    static final int MAX_HEADER_BYTES = 8 << 10;

    private MonitoringServer() {
    }

    /** Sets the port and the size of headers. */
    @Singleton
    static final class Settings implements BeanCreatedEventListener<NettyHttpServerConfiguration> {

        private final MonitoringConfiguration configuration;

        Settings(MonitoringConfiguration configuration) {
            this.configuration = configuration;
        }

        @Override
        public NettyHttpServerConfiguration onCreated(BeanCreatedEvent<NettyHttpServerConfiguration> event) {
            NettyHttpServerConfiguration server = event.getBean();
            server.setPort(configuration.portNumber());
            server.setHost(null);
            server.setMaxHeaderSize(MAX_HEADER_BYTES);
            return server;
        }
    }

    /** Puts the limits into the pipeline of every connection. */
    @Singleton
    static final class Limits implements BeanCreatedEventListener<NettyServerCustomizer.Registry> {

        private final PortLimits limits = new PortLimits();

        @Override
        public NettyServerCustomizer.Registry onCreated(BeanCreatedEvent<NettyServerCustomizer.Registry> event) {
            event.getBean().register(new Customizer(limits, null));
            return event.getBean();
        }
    }

    private record Customizer(PortLimits limits, Channel connection) implements NettyServerCustomizer {

        @Override
        public NettyServerCustomizer specializeForChannel(Channel channel, ChannelRole role) {
            if (role != ChannelRole.CONNECTION) {
                return this;
            }
            if (!limits.admit(channel)) {
                channel.close();
                return new Customizer(limits, null);
            }
            return new Customizer(limits, channel);
        }

        @Override
        public void onStreamPipelineBuilt() {
            if (connection != null) {
                PortLimits.guard(connection.pipeline(), ChannelPipelineCustomizer.HANDLER_HTTP_SERVER_CODEC);
            }
        }
    }
}
