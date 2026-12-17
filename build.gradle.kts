plugins {
    kotlin("jvm") version "2.3.20"
    kotlin("plugin.serialization") version "2.3.20"
    application
}

group = "ai.anekdot"
version = "0.1.0"

application {
    mainClass.set("ai.anekdot.MainKt")
}

repositories {
    mavenCentral()
}

dependencies {
    // Kotlin MCP SDK (server-side)
    implementation("io.modelcontextprotocol:kotlin-sdk-server-jvm:0.15.0")

    // Kotlin MCP SDK (client-side, needed for testing)
    testImplementation("io.modelcontextprotocol:kotlin-sdk-client-jvm:0.15.0")

    // Ktor Client
    implementation("io.ktor:ktor-client-core:3.2.1")
    implementation("io.ktor:ktor-client-cio:3.2.1")
    implementation("io.ktor:ktor-client-content-negotiation:3.2.1")
    implementation("io.ktor:ktor-serialization-kotlinx-json:3.2.1")
    implementation("io.ktor:ktor-client-logging:3.2.1")

    // Logging
    implementation("org.slf4j:slf4j-api:2.0.17")
    runtimeOnly("ch.qos.logback:logback-classic:1.5.18")
    implementation("io.github.oshai:kotlin-logging-jvm:7.0.12")

    // Tests
    testImplementation("org.junit.jupiter:junit-jupiter:5.12.2")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testImplementation("io.ktor:ktor-client-mock:3.2.1")
    testImplementation(kotlin("test"))
    testImplementation("io.modelcontextprotocol:kotlin-sdk-testing-jvm:0.15.0")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
}

kotlin {
    jvmToolchain(25)
}

tasks.test {
    useJUnitPlatform()
}
