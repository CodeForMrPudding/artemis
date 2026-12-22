plugins {
    id("io.micronaut.application")
    id("io.micronaut.aot")
}

dependencies {
    implementation(project(":storage"))
    annotationProcessor("io.micronaut.serde:micronaut-serde-processor")
    implementation("io.micronaut.serde:micronaut-serde-jackson")
    runtimeOnly("ch.qos.logback:logback-classic")
    runtimeOnly("org.yaml:snakeyaml")
    testImplementation("io.micronaut:micronaut-http-client")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

application {
    mainClass = "io.artemis.node.Application"
    // ADR-014: distance kernels use the incubating Vector API.
    applicationDefaultJvmArgs = listOf("--add-modules=jdk.incubator.vector")
}

java {
    sourceCompatibility = JavaVersion.toVersion("25")
    targetCompatibility = JavaVersion.toVersion("25")
}

graalvmNative.toolchainDetection = false
graalvmNative {
    binaries {
        all {
            // ADR-004: no shared arenas, because GraalVM 25 cannot combine them with the Vector API.
            // The Micronaut GraalVM plugin turns them on by itself; a later option on the command line wins.
            buildArgs.add("-H:-SharedArenaSupport")
            // ADR-014: the Vector API in the native image.
            buildArgs.add("-H:+VectorAPISupport")
            buildArgs.add("--add-modules=jdk.incubator.vector")
            // Defaults for a development machine, which smari set in CR-003: at most 6 GB and 6 cores in all.
            // CI may override them with -PnativeBuildMemory=<size> and -PnativeBuildThreads=<n>.
            buildArgs.add("-J-Xmx" + (project.findProperty("nativeBuildMemory") ?: "4g"))
            buildArgs.add("--parallelism=" + (project.findProperty("nativeBuildThreads") ?: "6"))
        }
    }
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
        replaceLogbackXml = true
    }
}
