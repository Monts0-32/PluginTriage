plugins {
    java
}

group = "com.plugintriage"
version = "1.0.0"
description = "Audits installed Paper plugins and flags outdated, broken, or risky ones."

java {
    toolchain {
        // Minecraft 26.4 requires Java 25, and the 26.4 paper-api jar is
        // built for JVM 25+. The plugin itself is still compiled to run on
        // any modern server (see options.release below).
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
    // Minecraft moved to year-based versions after 1.21.11 (26.1, 26.2, ...);
    // 26.4 is the current line. API artifacts follow "MC.build.N-channel".
    compileOnly("io.papermc.paper:paper-api:26.4.build.58-alpha")
    // Gson ships with the Paper server; compile-only so we don't shade it.
    compileOnly("com.google.code.gson:gson:2.11.0")
}

tasks.processResources {
    val props = mapOf(
        "version" to project.version.toString(),
        "apiVersion" to "26.4",
        "mainClass" to "com.plugintriage.PluginTriage",
    )
    inputs.properties(props)
    filesMatching("plugin.yml") {
        expand(props)
    }
}

tasks.withType<JavaCompile> {
    options.encoding = "UTF-8"
    // MC 26.4 requires a Java 25 runtime, and the 26.4 Paper API jar is
    // itself Java 25 bytecode - so we must compile at that level too.
    options.release.set(25)
    options.compilerArgs.add("-Xlint:deprecation")
}

tasks.jar {
    archiveBaseName.set("pluginTriage")
}
