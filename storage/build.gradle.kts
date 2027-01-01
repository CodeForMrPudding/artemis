import java.time.Duration

plugins {
    id("io.micronaut.library")
}

dependencies {
    // DES-011: modules log through SLF4J, and only `observability` uses Logback.
    implementation("org.slf4j:slf4j-api")
    implementation(project(":observability"))
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

java {
    sourceCompatibility = JavaVersion.toVersion("25")
    targetCompatibility = JavaVersion.toVersion("25")
}

// TST-013 P-1 to P-4: the benchmarks run alone, outside `build` (CR-007).
tasks.test {
    systemProperty("slf4j.provider", "io.artemis.storage.RecordingLogs")
    // Memory off the heap has a limit of its own (ADR-004). With the heap of 512 MiB this stays below 2 GiB.
    jvmArgs("-XX:MaxDirectMemorySize=1400m")
    timeout = Duration.ofMinutes(8) // A test that hangs ends the build, and does not hold it.
    useJUnitPlatform {
        excludeTags("performance")
    }
}

val performanceTest by tasks.registering(Test::class) {
    description = "Runs the benchmarks of the test specifications, one at a time."
    group = "verification"
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    useJUnitPlatform {
        includeTags("performance")
    }
    maxParallelForks = 1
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
        annotations("io.artemis.storage.*")
    }
}
