import java.time.Duration

plugins {
    application
    java
}

group = "io.github.mcxz"
version = "0.1.0-SNAPSHOT"

repositories {
    mavenCentral()
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
    }
}

// ---------------------------------------------------------------------------
// JavaFX: declared directly with an OS-specific classifier instead of via a
// plugin. Fewer moving parts, and Maven Central is reliably reachable here.
// See docs/adr/0002-jdk-and-ui-stack.md
// ---------------------------------------------------------------------------
val javafxVersion = "21.0.6"

val javafxPlatform: String = run {
    val os = System.getProperty("os.name").lowercase()
    val arch = System.getProperty("os.arch").lowercase()
    val aarch64 = arch.contains("aarch64") || arch.contains("arm64")
    when {
        os.contains("win") -> "win"
        os.contains("mac") || os.contains("darwin") -> if (aarch64) "mac-aarch64" else "mac"
        os.contains("linux") -> if (aarch64) "linux-aarch64" else "linux"
        else -> throw GradleException("Unsupported operating system for JavaFX: $os")
    }
}

dependencies {
    implementation("com.fasterxml.jackson.core:jackson-databind:2.18.2")

    implementation("org.openjfx:javafx-base:$javafxVersion:$javafxPlatform")
    implementation("org.openjfx:javafx-graphics:$javafxVersion:$javafxPlatform")
    implementation("org.openjfx:javafx-controls:$javafxVersion:$javafxPlatform")

    testImplementation(platform("org.junit:junit-bom:5.11.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

application {
    // The launcher indirection keeps JavaFX usable from the classpath (unnamed
    // module) without a module-path launch. See McxzLauncher javadoc.
    mainClass.set("io.github.mcxz.app.ui.McxzLauncher")
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(21)
    options.compilerArgs.addAll(listOf("-Xlint:all", "-Xlint:-serial", "-Werror"))
}

tasks.test {
    useJUnitPlatform()
    // Unit tests must never touch the real network.
    systemProperty("mcxz.test.offline", "true")
    testLogging {
        events("passed", "skipped", "failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

// ---------------------------------------------------------------------------
// Integration tests: REAL network, REAL Minecraft downloads.
// Excluded from `check`/`build`; run explicitly with `gradlew integrationTest`.
// ---------------------------------------------------------------------------
val integrationTest = sourceSets.create("integrationTest") {
    compileClasspath += sourceSets.main.get().output + configurations.runtimeClasspath.get()
    runtimeClasspath += sourceSets.main.get().output + configurations.runtimeClasspath.get()
}

configurations["integrationTestImplementation"].extendsFrom(configurations.testImplementation.get())
configurations["integrationTestRuntimeOnly"].extendsFrom(configurations.testRuntimeOnly.get())

val integrationTestTask = tasks.register<Test>("integrationTest") {
    description = "Runs tests that hit the real Minecraft/Fabric/Forge endpoints."
    group = "verification"
    testClassesDirs = integrationTest.output.classesDirs
    classpath = integrationTest.runtimeClasspath
    useJUnitPlatform()
    // Real downloads take time; give them room.
    timeout.set(Duration.ofMinutes(45))
    maxHeapSize = "1g"
    systemProperty("mcxz.test.offline", "false")
    // Test parameters must reach the test JVM, not just the Gradle JVM. Accept both
    // -P (project property, always forwarded) and -D (system property, forwarded when
    // the build JVM happens to carry it) so a caller can point one run at a scratch
    // directory without editing this file.
    listOf("gameDir", "minecraftVersion", "loader", "loaderVersion", "includeApi").forEach { name ->
        val key = "mcxz.test.$name"
        val value = (findProperty(key) as String?) ?: System.getProperty(key)
        if (value != null) {
            systemProperty(key, value)
        }
    }
    testLogging {
        events("passed", "skipped", "failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
    outputs.upToDateWhen { false }
}

tasks.register("jpackageImage", Exec::class) {
    description = "Builds a self-contained application image with jpackage (must be run after `installDist`)."
    group = "distribution"
    dependsOn(tasks.named("installDist"))
    val outDir = layout.buildDirectory.dir("jpackage").get().asFile.absolutePath
    // installDist puts the application jar under <install root>/lib, and jpackage
    // resolves --main-jar relative to --input, so --input must be that lib
    // directory. Pointing it at the install root makes jpackage look for
    // "../mcxz-<version>.jar", which does not exist.
    val appInput = layout.buildDirectory.dir("install/mcxz/lib").get().asFile.absolutePath
    // SemVer pre-release suffixes are not valid jpackage version components.
    val jpackageVersion = project.version.toString()
        .substringBefore('-')
        .let { if (it.count { c -> c == '.' } < 2) "$it.0" else it }
    doFirst { file(outDir).mkdirs() }
    commandLine(
        "${System.getProperty("java.home")}/bin/jpackage",
        "--type", "app-image",
        "--name", "MCXZ",
        "--app-version", jpackageVersion,
        "--input", appInput,
        "--main-jar", "mcxz-${project.version}.jar",
        "--main-class", "io.github.mcxz.app.ui.McxzLauncher",
        "--dest", outDir,
    )
}
