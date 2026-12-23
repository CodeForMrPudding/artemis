rootProject.name = "artemis"

dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}

include("storage")
include("observability")
include("math")
include("node")

// A trial program for the native-image proofs of PLAN-001 step 0; it traces to CR-003, not to a requirement.
include("native-trial")
project(":native-trial").projectDir = file("tools/native-trial")
