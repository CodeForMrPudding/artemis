plugins {
    id("io.micronaut.library")
}

dependencies {
    // Other modules log through SLF4J and pass gRPC metadata to `Spans`; nothing else leaks out (DES-011).
    api("org.slf4j:slf4j-api")
    api("io.grpc:grpc-api")

    // ADR-015: only this module uses these three.
    implementation("io.micrometer:micrometer-registry-prometheus")
    // Part of Micrometer's registry; named because `MetricsText` calls its writer itself. The version is
    // the one Micrometer brings; a newer one from Micrometer wins (CR-010).
    implementation("io.prometheus:prometheus-metrics-exposition-textformats:1.4.3")
    implementation("io.opentelemetry:opentelemetry-sdk")
    implementation("io.opentelemetry:opentelemetry-exporter-otlp") {
        exclude(group = "io.opentelemetry", module = "opentelemetry-exporter-sender-okhttp")
    }
    runtimeOnly("io.opentelemetry:opentelemetry-exporter-sender-jdk")
    implementation("ch.qos.logback:logback-classic")

    // The monitoring port (DES-011).
    implementation("io.micronaut:micronaut-http-server-netty")
    // The server loads its classes even though nothing here maps JSON.
    runtimeOnly("io.micronaut:micronaut-json-core")

    testImplementation("tools.jackson.core:jackson-databind")
    testRuntimeOnly("org.yaml:snakeyaml")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

java {
    sourceCompatibility = JavaVersion.toVersion("25")
    targetCompatibility = JavaVersion.toVersion("25")
}

tasks.test {
    // ADR-001: production runs with the Z collector, whose pauses the metrics must show.
    jvmArgs("-XX:+UseZGC")
    // Three small JVMs side by side: some cases wait for real seconds (TST-011 U-9, U-12, U-16).
    maxParallelForks = 3
    maxHeapSize = "512m"
    useJUnitPlatform {
        excludeTags("performance")
    }
}

// TST-011 P-1 and P-2: the benchmarks run alone, outside `build` (CR-010).
val performanceTest by tasks.registering(Test::class) {
    description = "Runs the benchmarks of the test specifications, one at a time."
    group = "verification"
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    jvmArgs("-XX:+UseZGC")
    useJUnitPlatform {
        includeTags("performance")
    }
    maxParallelForks = 1
    forkEvery = 1
    maxHeapSize = "1g"
    outputs.upToDateWhen { false }
    testLogging {
        showStandardStreams = true
    }
}

micronaut {
    testRuntime("junit5")
    processing {
        incremental(true)
        annotations("io.artemis.observability.*")
    }
}
