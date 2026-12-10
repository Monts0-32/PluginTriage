plugins {
    java
}

group = "com.plugintriage"
version = "1.0.0"
description = "Audits installed Paper plugins and flags outdated, broken, or risky ones."

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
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
    compileOnly("io.papermc.paper:paper-api:1.21.4-R0.1-SNAPSHOT")
    // Gson ships with the Paper server; compile-only so we don't shade it.
    compileOnly("com.google.code.gson:gson:2.11.0")
}

tasks.processResources {
    val props = mapOf(
        "version" to project.version.toString(),
        "apiVersion" to "1.21",
        "mainClass" to "com.plugintriage.PluginTriage",
    )
    inputs.properties(props)
    filesMatching("plugin.yml") {
        expand(props)
    }
}

tasks.withType<JavaCompile> {
    options.encoding = "UTF-8"
    options.release.set(21)
    options.compilerArgs.add("-Xlint:deprecation")
}

tasks.jar {
    archiveBaseName.set("pluginTriage")
}
