plugins {
    java
}

group = "com.plugintriage"
version = "1.0.0"
description = "Audits installed Paper plugins and flags outdated, broken, or risky ones."

java {
    toolchain {
        // The entire year-based Minecraft line (26.1+) requires Java 25,
        // and the 26.1 paper-api jar is built for JVM 25+.
        languageVersion.set(JavaLanguageVersion.of(25))
    }
}

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/") {
        name = "papermc"
    }
}

dependencies {
    // Paper API is provided by the server at runtime; compile only.
    // Minecraft moved to year-based versions after 1.21.11. We compile
    // against the OLDEST supported 26.x line (26.1) so every API touched
    // exists on all later 26.x servers; api-version 26.1 loads everywhere
    // from 26.1 up. API artifacts follow "MC.build.N-channel".
    compileOnly("io.papermc.paper:paper-api:26.1.2.build.74-stable")
    // Gson ships with the Paper server; compile-only so we don't shade it.
    compileOnly("com.google.code.gson:gson:2.11.0")
    // Test-only: JUnit for unit tests of the new scoring and conflict logic.
    testImplementation("org.junit.jupiter:junit-jupiter:5.10.2")
}

tasks.processResources {
    val props = mapOf(
        "version" to project.version.toString(),
        "apiVersion" to "26.1",
        "mainClass" to "com.plugintriage.PluginTriage",
    )
    inputs.properties(props)
    filesMatching("plugin.yml") {
        expand(props)
    }
}

tasks.withType<JavaCompile> {
    options.encoding = "UTF-8"
    // The 26.1 Paper API jar is itself Java 25 bytecode, so compilation
    // must target 25; every 26.x server runs a Java 25+ runtime.
    options.release.set(25)
    options.compilerArgs.add("-Xlint:deprecation")
}

tasks.jar {
    archiveBaseName.set("pluginTriage")
}

tasks.test {
    useJUnitPlatform()
}
