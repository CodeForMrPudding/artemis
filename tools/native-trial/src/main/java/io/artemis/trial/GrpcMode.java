package io.artemis.trial;

import io.micronaut.context.ApplicationContext;
import io.micronaut.runtime.server.EmbeddedServer;
import io.netty.buffer.PooledByteBufAllocator;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.http2.DefaultHttp2HeadersDecoder;
import io.netty.handler.codec.http2.Http2Headers;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * micronaut-grpc with a limit of 16 MiB on received messages (ADR-010, DES-010). A raw HTTP/2 client sends only the
 * 5-byte gRPC header of a message and a few of its bytes, and keeps the stream open:
 *
 * <ul>
 *   <li>a message that claims 17 MiB must be refused with grpc-status 8 (RESOURCE_EXHAUSTED) while the stream is still
 *       open, and the handler must not run. The server's memory growth is reported, not used to decide;
 *   <li>a message that claims 15 MiB must not be refused: the server waits for its body. This shows the limit is the
 *       configured 16 MiB, not the library's default of 4 MiB.
 * </ul>
 */
final class GrpcMode {

    private GrpcMode() {
    }

    static final int LIMIT = 16 * 1024 * 1024;

    static boolean run() throws Exception {
        int port;
        try (ServerSocket free = new ServerSocket(0)) {
            port = free.getLocalPort();
        }
        try (EmbeddedServer server = ApplicationContext.run(EmbeddedServer.class,
                Map.of("grpc.server.port", port, "grpc.server.max-inbound-message-size", LIMIT))) {
            usedHeap();
            System.out.println("grpc: server started on port " + port);
            long heapBefore = usedHeap();
            long directBefore = usedDirect();

            String over = claim(port, 17 * 1024 * 1024, 5_000);
            System.out.println("grpc: claim of 17 MiB answered: " + over);
            long heapGrowth = usedHeap() - heapBefore;
            long directGrowth = usedDirect() - directBefore;
            String under = claim(port, 15 * 1024 * 1024, 2_000);

            boolean overOk = "8".equals(over);
            boolean underOk = under == null;
            boolean handlerOk = TrialService.CALLS.get() == 0;
            // The proof is the status with the stream still open, and the 15 MiB claim that waits. The client sends only
            // 15 bytes of body, so memory growth is reported, not used to decide.
            System.out.printf("grpc: a claim of 17 MiB got grpc-status %s while the stream was open; a claim of 15 MiB"
                            + " got %s; handler calls %d; heap grew %,d bytes, direct memory %,d bytes%n",
                    over, under == null ? "no answer (waiting for its body)" : "status " + under,
                    TrialService.CALLS.get(), heapGrowth, directGrowth);
            System.out.println("grpc: heap growth is the whole process; direct memory is Netty's default pooled"
                    + " allocator, which grpc-netty may not use");
            return overOk && underOk && handlerOk;
        }
    }

    private static long usedHeap() {
        System.gc();
        Runtime r = Runtime.getRuntime();
        return r.totalMemory() - r.freeMemory();
    }

    private static long usedDirect() {
        return PooledByteBufAllocator.DEFAULT.metric().usedDirectMemory();
    }

    // ---- a raw HTTP/2 client (RFC 9113) with prior knowledge, as gRPC uses without TLS

    private static final int DATA = 0;
    private static final int HEADERS = 1;
    private static final int RST_STREAM = 3;
    private static final int SETTINGS = 4;
    private static final int PING = 6;
    private static final int GOAWAY = 7;

    /**
     * Opens a connection, sends the header of a message that claims {@code length} bytes and 10 bytes of it, and keeps
     * the stream open. Returns the grpc-status the server answers within {@code waitMs}, "reset" for a RST_STREAM, or
     * null when the server has not answered.
     */
    private static String claim(int port, int length, long waitMs) throws Exception {
        try (Socket socket = new Socket("127.0.0.1", port)) {
            System.out.println("grpc: connected for a claim of " + length + " bytes");
            socket.setTcpNoDelay(true);
            OutputStream out = socket.getOutputStream();
            BlockingQueue<String> answers = new LinkedBlockingQueue<>();
            Thread reader = Thread.ofPlatform().daemon().start(() -> read(socket, out, answers));

            synchronized (out) {
                out.write("PRI * HTTP/2.0\r\n\r\nSM\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                frame(out, SETTINGS, 0, 0, new byte[0]);
                out.flush();
            }
            ByteArrayOutputStream block = new ByteArrayOutputStream();
            header(block, ":method", "POST");
            header(block, ":scheme", "http");
            header(block, ":path", "/trial.Trial/Echo");
            header(block, ":authority", "127.0.0.1:" + port);
            header(block, "content-type", "application/grpc");
            header(block, "te", "trailers");
            byte[] headerBlock = block.toByteArray();
            byte[] data = new byte[5 + 10];
            data[0] = 0;
            data[1] = (byte) (length >>> 24);
            data[2] = (byte) (length >>> 16);
            data[3] = (byte) (length >>> 8);
            data[4] = (byte) length;
            synchronized (out) {
                frame(out, HEADERS, 0x4, 1, headerBlock);
                frame(out, DATA, 0, 1, data);
                out.flush();
            }

            String answer = answers.poll(waitMs, TimeUnit.MILLISECONDS);
            reader.interrupt();
            return answer;
        }
    }

    /** Reads frames; answers SETTINGS and PING; reports the grpc-status or a reset of stream 1. */
    private static void read(Socket socket, OutputStream out, BlockingQueue<String> answers) {
        DefaultHttp2HeadersDecoder decoder = new DefaultHttp2HeadersDecoder(false);
        try {
            DataInputStream in = new DataInputStream(socket.getInputStream());
            while (true) {
                int length = (in.readUnsignedByte() << 16) | (in.readUnsignedByte() << 8) | in.readUnsignedByte();
                int type = in.readUnsignedByte();
                int flags = in.readUnsignedByte();
                int stream = in.readInt() & 0x7FFFFFFF;
                byte[] payload = in.readNBytes(length);
                if (type == SETTINGS && (flags & 0x1) == 0) {
                    synchronized (out) {
                        frame(out, SETTINGS, 0x1, 0, new byte[0]);
                        out.flush();
                    }
                } else if (type == PING && (flags & 0x1) == 0) {
                    synchronized (out) {
                        frame(out, PING, 0x1, 0, payload);
                        out.flush();
                    }
                } else if (type == HEADERS && stream == 1) {
                    int from = 0;
                    int to = payload.length;
                    if ((flags & 0x8) != 0) {
                        to -= payload[0] & 0xFF;
                        from = 1;
                    }
                    if ((flags & 0x20) != 0) {
                        from += 5;
                    }
                    Http2Headers headers = decoder.decodeHeaders(1, Unpooled.wrappedBuffer(payload, from, to - from));
                    CharSequence status = headers.get("grpc-status");
                    if (status != null) {
                        answers.add(status.toString());
                    }
                } else if (type == RST_STREAM && stream == 1) {
                    answers.add("reset");
                } else if (type == GOAWAY) {
                    answers.add("goaway");
                }
            }
        } catch (Exception e) {
            // The socket closed: the test is over.
        }
    }

    private static void frame(OutputStream out, int type, int flags, int stream, byte[] payload) throws IOException {
        out.write(payload.length >>> 16);
        out.write(payload.length >>> 8);
        out.write(payload.length);
        out.write(type);
        out.write(flags);
        out.write(stream >>> 24);
        out.write(stream >>> 16);
        out.write(stream >>> 8);
        out.write(stream);
        out.write(payload);
    }

    /** HPACK literal header field without indexing, new name, no Huffman coding (RFC 7541 section 6.2.2). */
    private static void header(ByteArrayOutputStream block, String name, String value) {
        byte[] n = name.getBytes(StandardCharsets.US_ASCII);
        byte[] v = value.getBytes(StandardCharsets.US_ASCII);
        block.write(0x00);
        block.write(n.length);
        block.write(n, 0, n.length);
        block.write(v.length);
        block.write(v, 0, v.length);
    }
}
