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

micronaut {
    testRuntime("junit5")
    processing {
        incremental(true)
        annotations("io.artemis.storage.*")
    }
}
