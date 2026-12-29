plugins {
    // Downloads JDK 25 for the build when it is not installed (RubyMine 2026.3 requires Java 25).
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "claude-agent-panel"
