package io.artemis.observability;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.ChannelPipeline;
import io.netty.handler.codec.http.DefaultFullHttpResponse;
import io.netty.handler.codec.http.FullHttpResponse;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpHeaderValues;
import io.netty.handler.codec.http.HttpRequest;
import io.netty.handler.codec.http.HttpResponseStatus;
import io.netty.handler.codec.http.HttpUtil;
import io.netty.handler.codec.http.HttpVersion;
import io.netty.handler.codec.http.LastHttpContent;
import io.netty.handler.codec.http.TooLongHttpHeaderException;
import io.netty.handler.timeout.IdleStateEvent;
import io.netty.handler.timeout.IdleStateHandler;
import io.netty.util.ReferenceCountUtil;
import io.netty.util.concurrent.ScheduledFuture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The limits of the monitoring port, which has no credential (DES-011): 64 connections at a time and 8
 * from one address, no body, a request that arrives within 2 s of its first byte, and a connection that
 * closes after 2 s without a byte in or out.
 */
final class PortLimits {

    private static final Logger LOG = LoggerFactory.getLogger(PortLimits.class);

    static final int MAX_CONNECTIONS = 64;
    static final int MAX_FROM_ONE_ADDRESS = 8;
    static final long REQUEST_MILLIS = 2_000;
    static final long IDLE_MILLIS = 2_000;

    // Guarded by this. Held only to count, never across I/O.
    private final Map<InetAddress, Integer> byAddress = new HashMap<>();
    private int connections;

    /** Counts the connection until it closes, or gives false when it is one too many. */
    boolean admit(Channel channel) {
        InetAddress address = address(channel.remoteAddress());
        if (address == null || !take(address)) {
            return false;
        }
        channel.closeFuture().addListener(closed -> release(address));
        return true;
    }

    /** The address, or null when the peer has closed the connection already. */
    private static InetAddress address(SocketAddress remote) {
        return remote instanceof InetSocketAddress inet ? inet.getAddress() : null;
    }

    private synchronized boolean take(InetAddress address) {
        int here = byAddress.getOrDefault(address, 0);
        if (connections >= MAX_CONNECTIONS || here >= MAX_FROM_ONE_ADDRESS) {
            return false;
        }
        connections++;
        byAddress.put(address, here + 1);
        return true;
    }

    private synchronized void release(InetAddress address) {
        connections--;
        byAddress.computeIfPresent(address, (key, count) -> count == 1 ? null : count - 1);
    }

    synchronized int connections() {
        return connections;
    }

    /** Adds the limits of one connection around the handler named {@code codec}, which decodes HTTP. */
    static void guard(ChannelPipeline pipeline, String codec) {
        Arrival arrival = new Arrival();
        // Bytes that go out count as activity, so a large answer to a slow reader is not cut.
        pipeline.addFirst(new IdleStateHandler(true, 0, 0, IDLE_MILLIS, TimeUnit.MILLISECONDS), arrival);
        pipeline.addAfter(codec, null, new Requests(arrival));
    }

    /**
     * Sees the raw bytes: closes the connection when a request does not end in time, or nothing moves.
     * When a client sends the start of a request together with the end of the one before, its time runs
     * from its next bytes. The limit of a quiet connection then keeps it under 4 s in all.
     */
    private static final class Arrival extends ChannelInboundHandlerAdapter {

        /** Closes the connection when the request now arriving takes too long; null between requests. */
        private ScheduledFuture<?> limit;

        @Override
        public void channelRead(ChannelHandlerContext context, Object bytes) {
            if (limit == null) {
                limit = context.executor().schedule(() -> {
                    context.close();
                }, REQUEST_MILLIS, TimeUnit.MILLISECONDS);
            }
            context.fireChannelRead(bytes);
        }

        /** Takes the limit off again, so many quick requests leave no timers behind. */
        void complete() {
            if (limit != null) {
                limit.cancel(false);
                limit = null;
            }
        }

        @Override
        public void channelInactive(ChannelHandlerContext context) {
            complete();
            context.fireChannelInactive();
        }

        /**
         * A connection that breaks is nothing to report. Without this, Micronaut logs an error with a
         * stack for each, and any host that reaches the port could flood the log.
         */
        @Override
        public void exceptionCaught(ChannelHandlerContext context, Throwable cause) {
            LOG.debug("A connection to the monitoring port failed", cause);
            context.close();
        }

        @Override
        public void userEventTriggered(ChannelHandlerContext context, Object event) {
            if (event instanceof IdleStateEvent) {
                context.close();
            } else {
                context.fireUserEventTriggered(event);
            }
        }
    }

    /** Sees the decoded requests: refuses those with a body, and those the decoder refused. */
    private static final class Requests extends ChannelInboundHandlerAdapter {

        private final Arrival arrival;
        private boolean refused;

        Requests(Arrival arrival) {
            this.arrival = arrival;
        }

        @Override
        public void channelRead(ChannelHandlerContext context, Object message) {
            if (refused) {
                ReferenceCountUtil.release(message);
                return;
            }
            if (message instanceof HttpRequest request) {
                HttpResponseStatus refusal = refusal(request);
                if (refusal != null) {
                    refused = true;
                    ReferenceCountUtil.release(message);
                    refuse(context, refusal);
                    return;
                }
                // Each path has one format (UX-002). Micronaut would answer 406 to a client that names another.
                request.headers().remove(HttpHeaderNames.ACCEPT);
            }
            if (message instanceof LastHttpContent) {
                arrival.complete();
            }
            context.fireChannelRead(message);
        }

        private static HttpResponseStatus refusal(HttpRequest request) {
            if (request.decoderResult().isFailure()) {
                return request.decoderResult().cause() instanceof TooLongHttpHeaderException
                        ? HttpResponseStatus.REQUEST_HEADER_FIELDS_TOO_LARGE : HttpResponseStatus.BAD_REQUEST;
            }
            boolean body = HttpUtil.isTransferEncodingChunked(request)
                    || request.headers().contains(HttpHeaderNames.CONTENT_LENGTH)
                            && !"0".equals(request.headers().get(HttpHeaderNames.CONTENT_LENGTH));
            return body ? HttpResponseStatus.REQUEST_ENTITY_TOO_LARGE : null;
        }

        private static void refuse(ChannelHandlerContext context, HttpResponseStatus status) {
            FullHttpResponse response =
                    new DefaultFullHttpResponse(HttpVersion.HTTP_1_1, status, Unpooled.EMPTY_BUFFER);
            response.headers().set(HttpHeaderNames.CONTENT_LENGTH, 0)
                    .set(HttpHeaderNames.CONNECTION, HttpHeaderValues.CLOSE);
            context.writeAndFlush(response).addListener(ChannelFutureListener.CLOSE);
        }
    }
}
