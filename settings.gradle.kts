plugins {
    // Auto-provision the JDK toolchain (e.g. JDK 25) on machines/CI that lack it.
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "web-mcp"
