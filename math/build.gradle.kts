plugins {
    id("io.micronaut.library")
}

dependencies {
    // DES-011: modules log through SLF4J, and only `observability` uses Logback. Tests capture logs
    // with a recording provider of their own (TST-003 S-3).
    implementation("org.slf4j:slf4j-api")
    // DES-011: the kernel in use and the fallbacks are metrics; `Kernels.publish` takes `Meters`.
    api(project(":observability"))
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

java {
    sourceCompatibility = JavaVersion.toVersion("25")
    targetCompatibility = JavaVersion.toVersion("25")
}

// ADR-014: the kernels use the incubating Vector API. Only `math` uses it.
tasks.withType<JavaCompile>().configureEach {
    options.compilerArgs.addAll(listOf("--add-modules", "jdk.incubator.vector"))
}

// `observability` brings Logback, but the cases of TST-003 read the log through RecordingLogs (CR-010).
// Gradle's own SLF4J in the worker sees the property too and prints that it cannot load the class; the tests can.
tasks.withType<Test>().configureEach {
    systemProperty("slf4j.provider", "io.artemis.math.RecordingLogs")
}

tasks.test {
    jvmArgs("--add-modules=jdk.incubator.vector")
    useJUnitPlatform {
        excludeTags("performance", "no-vector-api")
    }
}

// TST-003 U-16: without the Vector API, `math` still loads and uses the plain version (CR-008).
val testWithoutVectorApi by tasks.registering(Test::class) {
    description = "Runs the cases that need a virtual machine without jdk.incubator.vector."
    group = "verification"
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    useJUnitPlatform {
        includeTags("no-vector-api")
    }
}
tasks.check { dependsOn(testWithoutVectorApi) }

// TST-003 P-1 to P-4: the benchmarks run alone, outside `build` (CR-008).
val performanceTest by tasks.registering(Test::class) {
    description = "Runs the benchmarks of the test specifications, one at a time."
    group = "verification"
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    jvmArgs("--add-modules=jdk.incubator.vector")
    useJUnitPlatform {
        includeTags("performance")
    }
    maxParallelForks = 1
    // Each benchmark class in a fresh JVM, as a node runs one kernel: no other kernel shares its call sites.
    forkEvery = 1
    maxHeapSize = "1g"
    jvmArgs("-XX:MaxDirectMemorySize=2g")
    outputs.upToDateWhen { false }
    testLogging {
        showStandardStreams = true
    }
}

// DES-003: the known answers that the build stores, written by the plain version (CR-008).
val writeKnownAnswers by tasks.registering(JavaExec::class) {
    description = "Writes known-answers.txt from the plain version; run after changing the pairs."
    group = "build"
    classpath = sourceSets["test"].runtimeClasspath
    mainClass = "io.artemis.math.KnownAnswersWriter"
    args(layout.projectDirectory.file("src/main/resources/io/artemis/math/known-answers.txt").asFile.path)
}

micronaut {
    testRuntime("junit5")
    processing {
        incremental(true)
        annotations("io.artemis.math.*")
    }
}
