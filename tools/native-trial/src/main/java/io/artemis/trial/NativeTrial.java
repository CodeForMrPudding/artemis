package io.artemis.trial;

/**
 * The native-image proofs of PLAN-001 step 0 (CR-003). It is not the code of Artemis.
 *
 * <p>Each mode prints what it measured and exits with 0 only when its checks pass. Run one mode at a time, on the
 * virtual machine with {@code -Xmx1g --add-modules=jdk.incubator.vector}, and as the native image with
 * {@code -Xmx1g}:
 *
 * <ul>
 *   <li>{@code vector}: the distance kernels of ADR-014, every width against the plain version, and their speed;
 *   <li>{@code crc}: CRC32C of 64 KiB blocks, and a block cache of the DES-005 form (ADR-020);
 *   <li>{@code observability}: Micrometer with Prometheus, OpenTelemetry over OTLP, and Logback as JSON (ADR-015);
 *   <li>{@code grpc}: micronaut-grpc refuses an oversized message from its length (ADR-010, DES-010).
 * </ul>
 */
public final class NativeTrial {

    private NativeTrial() {
    }

    public static void main(String[] args) throws Exception {
        String mode = args.length == 0 ? "" : args[0];
        boolean passed = switch (mode) {
            case "vector" -> VectorMode.run();
            case "crc" -> CrcMode.run();
            case "observability" -> ObservabilityMode.run();
            case "grpc" -> GrpcMode.run();
            default -> {
                System.out.println("usage: native-trial <vector|crc|observability|grpc>");
                yield false;
            }
        };
        System.out.println(mode + ": " + (passed ? "PASS" : "FAIL"));
        System.exit(passed ? 0 : 1);
    }

    /** Runs {@code body} {@code count} times after a warm-up and returns nanoseconds per run. */
    static double timeNs(long count, LongBody body) {
        long sink = 0;
        for (long i = 0; i < count / 4; i++) {
            sink += body.run(i);
        }
        long start = System.nanoTime();
        for (long i = 0; i < count; i++) {
            sink += body.run(i);
        }
        long ns = System.nanoTime() - start;
        if (sink == 42) {
            System.out.print("");
        }
        return (double) ns / count;
    }

    @FunctionalInterface
    interface LongBody {
        long run(long i);
    }
}
