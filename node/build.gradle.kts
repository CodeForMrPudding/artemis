plugins {
    id("io.micronaut.application")
    id("io.micronaut.aot")
}

dependencies {
    implementation(project(":storage"))
    implementation(project(":observability"))
    annotationProcessor("io.micronaut.serde:micronaut-serde-processor")
    implementation("io.micronaut.serde:micronaut-serde-jackson")
    runtimeOnly("org.yaml:snakeyaml")
    testImplementation("io.micronaut:micronaut-http-client")
    // DES-011 keeps Logback inside `observability`; this test reads what `node` logs.
    testImplementation("ch.qos.logback:logback-classic")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

application {
    mainClass = "io.artemis.node.Application"
    // ADR-014: distance kernels use the incubating Vector API.
    // ADR-001: production runs on the virtual machine with the Z collector, whose pauses stay under 1 ms.
    // ADR-004: Java's limit of direct memory far above any machine, so that only artemis.storage.memory-mib counts.
    applicationDefaultJvmArgs = listOf("--add-modules=jdk.incubator.vector", "-XX:+UseZGC", "-XX:MaxDirectMemorySize=64t")
}

java {
    sourceCompatibility = JavaVersion.toVersion("25")
    targetCompatibility = JavaVersion.toVersion("25")
}

micronaut {
    runtime("netty")
    testRuntime("junit5")
    processing {
        incremental(true)
        annotations("io.artemis.*")
    }
    aot {
        optimizeClassLoading = true
        optimizeNetty = true
        // Off: it would turn logback.xml into generated code, and DES-011 needs its appender and queue (CR-010).
        replaceLogbackXml = false
    }
}
