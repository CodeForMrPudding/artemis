// The native-image proofs of PLAN-001 step 0 (CR-003). Not product code.
plugins {
    id("io.micronaut.application")
}

dependencies {
    // grpc mode: micronaut-grpc with a raw, protobuf-free service (ADR-010, DES-010).
    implementation("io.micronaut.grpc:micronaut-grpc-server-runtime")
    implementation("io.micronaut:micronaut-runtime")
    // The raw HTTP/2 client of the grpc mode decodes the server's headers with Netty's HPACK decoder.
    implementation("io.netty:netty-codec-http2")
    // observability mode (ADR-015).
    implementation("io.micrometer:micrometer-registry-prometheus")
    implementation("io.opentelemetry:opentelemetry-sdk")
    implementation("io.opentelemetry:opentelemetry-exporter-otlp") {
        exclude(group = "io.opentelemetry", module = "opentelemetry-exporter-sender-okhttp")
    }
    implementation("io.opentelemetry:opentelemetry-exporter-sender-jdk")
    implementation("ch.qos.logback:logback-classic")
    runtimeOnly("org.yaml:snakeyaml")
}

application {
    mainClass = "io.artemis.trial.NativeTrial"
    applicationDefaultJvmArgs = listOf("--add-modules=jdk.incubator.vector", "-Xmx1g")
}

java {
    sourceCompatibility = JavaVersion.toVersion("25")
    targetCompatibility = JavaVersion.toVersion("25")
}

tasks.withType<JavaCompile>().configureEach {
    options.compilerArgs.add("--add-modules=jdk.incubator.vector")
}

graalvmNative.toolchainDetection = false
graalvmNative {
    binaries {
        named("main") {
            imageName = "native-trial"
            // As in node/build.gradle.kts: no shared arenas (ADR-004), the Vector API on (ADR-014),
            // and the limits smari set for a native build (CR-003), overridable as in node.
            buildArgs.add("-H:-SharedArenaSupport")
            buildArgs.add("-H:+VectorAPISupport")
            buildArgs.add("--add-modules=jdk.incubator.vector")
            buildArgs.add("-J-Xmx" + (project.findProperty("nativeBuildMemory") ?: "4g"))
            buildArgs.add("--parallelism=" + (project.findProperty("nativeBuildThreads") ?: "6"))
            // CR-003 tried -march=haswell for CRC32C; it made no difference. -PtrialMarch=<target> repeats that.
            project.findProperty("trialMarch")?.let { buildArgs.add("-march=$it") }
        }
    }
}

micronaut {
    processing {
        incremental(true)
        annotations("io.artemis.trial.*")
    }
}
