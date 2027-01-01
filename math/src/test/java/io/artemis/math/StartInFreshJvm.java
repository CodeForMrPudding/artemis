package io.artemis.math;

/** Starts the kernels as a node does, and prints what that logged and one score of l2 (TST-003 U-22). */
final class StartInFreshJvm {

    private StartInFreshJvm() {
    }

    public static void main(String[] args) {
        Kernels kernels = Kernels.start(System.nanoTime());
        float[] a = {3f, 0f};
        float[] b = {0f, 4f};
        double score = kernels.score(PreparedQuery.of(Metric.L2, a), TestData.segment(b), 0, Magnitude.of(b));
        RecordingLogs.lines().forEach(line -> System.out.println(line.level() + " " + line.message()));
        System.out.println("score " + score);
    }
}
