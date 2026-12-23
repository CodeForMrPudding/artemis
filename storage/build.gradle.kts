plugins {
    id("io.micronaut.library")
}

dependencies {
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

java {
    sourceCompatibility = JavaVersion.toVersion("25")
    targetCompatibility = JavaVersion.toVersion("25")
}

// TST-013 P-1 to P-4: the benchmarks run alone, outside `build` (CR-007).
tasks.test {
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
