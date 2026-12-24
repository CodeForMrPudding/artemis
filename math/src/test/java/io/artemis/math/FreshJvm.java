package io.artemis.math;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Runs a main class of the tests in a virtual machine of its own, since what a compiler makes of a
 * kernel depends on everything that ran before it (TST-003 U-19, U-20 and P-4). It gets 512 MB, and
 * is stopped after 180 s, which fails the test: U-20 took 47 s alone when Windows chose slow cores.
 *
 * <p>It always gets 6 processors, as in the trials of CR-011: their number sets how many threads
 * compile, and so what the compilers see. With all 20 of the reference machine, the kernels of
 * CR-008 became slow less often, and U-20 missed it for 256 bits.
 */
final class FreshJvm {

    private static final long LIMIT_SECONDS = 180;

    private FreshJvm() {
    }

    /** The lines that {@code main} printed. */
    static List<String> run(List<String> options, Class<?> main, String... arguments)
            throws IOException, InterruptedException {
        List<String> command = new ArrayList<>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        command.add("-Xmx512m");
        command.add("-XX:ActiveProcessorCount=6");
        command.add("--add-modules=jdk.incubator.vector");
        command.add("-Dslf4j.provider=" + RecordingLogs.class.getName());
        command.addAll(options);
        command.add(main.getName());
        command.addAll(List.of(arguments));
        Path output = Files.createTempFile("artemis-fresh-jvm", ".txt");
        try {
            ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true)
                    .redirectOutput(output.toFile());
            builder.environment().put("CLASSPATH", System.getProperty("java.class.path"));
            Process process = builder.start();
            boolean ended = false;
            try {
                ended = process.waitFor(LIMIT_SECONDS, TimeUnit.SECONDS);
            } finally {
                if (!ended) {
                    process.destroyForcibly().waitFor();
                }
            }
            String text = Files.readString(output);
            assertEquals(true, ended, () -> main.getSimpleName() + " ran over " + LIMIT_SECONDS + " s: " + end(text));
            assertEquals(0, process.exitValue(), () -> main.getSimpleName() + " failed: " + end(text));
            return text.lines().toList();
        } finally {
            Files.deleteIfExists(output);
        }
    }

    private static String end(String text) {
        return text.substring(Math.max(0, text.length() - 2_000));
    }
}
