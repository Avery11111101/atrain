plugins {
    java
    id("com.gradleup.shadow") version "8.3.11"
}

group = "com.avery"
version = "3.0.0"


java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(25))
    }
}

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
    maven("https://repo.bluecolored.de/releases")
    maven("https://repo.grim.ac/snapshots")
    maven("https://jitpack.io")
}

dependencies {
    compileOnly("io.papermc.paper:paper-api:26.3.build.+")
    compileOnly("de.bluecolored:bluemap-api:2.7.3")
    compileOnly("ac.grim.grimac:GrimAPI:1.6.0.9") // Ensure API exists
    compileOnly("com.github.MilkBowl:VaultAPI:1.7.1") {
        exclude(group = "org.bukkit", module = "bukkit")
    }
    testImplementation("org.junit.jupiter:junit-jupiter:5.10.2")
    testImplementation("de.bluecolored:bluemap-api:2.7.3")
    testImplementation("io.papermc.paper:paper-api:26.3.build.+")
    testImplementation("com.github.MilkBowl:VaultAPI:1.7.1") {
        exclude(group = "org.bukkit", module = "bukkit")
    }
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
    val forceTest = project.findProperty("forceTest")?.toString()?.toBoolean() == true
    val isWindowsNonAscii = System.getProperty("os.name").lowercase().contains("win") &&
        projectDir.absolutePath.any { it.code > 127 }
    enabled = forceTest || !isWindowsNonAscii
}

tasks.processResources {
    val props = mapOf("version" to version)
    inputs.properties(props)
    filesMatching("plugin.yml") {
        expand(props)
    }
}

tasks.shadowJar {
    archiveClassifier.set("")
    archiveFileName.set("atrain-${version}.jar")
}

tasks.build {
    dependsOn(tasks.shadowJar)
}

tasks.withType<JavaCompile> {
    options.encoding = "UTF-8"
}
tasks.withType<JavaCompile> {
    options.compilerArgs.add("-Xlint:deprecation")
}
