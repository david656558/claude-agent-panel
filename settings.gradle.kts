plugins {
    // Downloads JDK 21 for the build when it is not installed. The oldest supported IDEs run on Java 21.
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "claude-agent-panel"
