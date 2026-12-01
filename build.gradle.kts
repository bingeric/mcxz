import java.time.Duration
import javax.inject.Inject
import org.gradle.api.DefaultTask
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations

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

// ---------------------------------------------------------------------------
// Distribution: one self-contained jar plus one native Windows launcher, both
// written to dist/ by `gradlew dist`.
//
// The jar is a "fat" jar: our classes, our resources (message bundles, CSS) and
// every runtime dependency -- including the OS-specific JavaFX artefacts -- are
// merged into a single archive. That works because JavaFX is on the plain
// classpath here (see the dependency block above), so no module path is needed;
// this is exactly why McxzLauncher is a separate class that does not extend
// Application.
//
// The exe is compiled from packaging/windows/McxzLauncher.cs with the C#
// compiler that ships with .NET Framework. It contains no Java runtime; see the
// comment at the top of that file and docs/RELEASING.md.
// ---------------------------------------------------------------------------
// Output goes to <repo>/dist, which .gitignore already excludes. A folder at the
// repository root (rather than under build/) makes the artefacts easy to find and
// easy to hand to someone: copy dist/ anywhere and it keeps working.
val distDir = layout.projectDirectory.dir("dist")

val javafxPlatforms = listOf("win", "linux", "linux-aarch64", "mac", "mac-aarch64")
val universalJavafxConfigs = javafxPlatforms.associateWith { platform ->
    configurations.create("universalJavafx_${platform.replace('-', '_')}") {
        isCanBeConsumed = false
        isCanBeResolved = true
        isTransitive = false
    }
}

universalJavafxConfigs.forEach { (platform, cfg) ->
    dependencies {
        cfg("org.openjfx:javafx-base:$javafxVersion:$platform")
        cfg("org.openjfx:javafx-graphics:$javafxVersion:$platform")
        cfg("org.openjfx:javafx-controls:$javafxVersion:$platform")
    }
}

fun Jar.configureFatJarContents() {
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE

    manifest {
        attributes(
            "Main-Class" to "io.github.mcxz.app.ui.McxzLauncher",
            "Implementation-Title" to "MCXZ",
            "Implementation-Version" to project.version.toString(),
        )
    }

    from(sourceSets.main.get().output)

    dependsOn(configurations.runtimeClasspath)
    from({
        configurations.runtimeClasspath.get().map { if (it.isDirectory) it else zipTree(it) }
    }) {
        // Signatures would break the merged archive, and a stale module descriptor
        // from a dependency must never describe the merged jar.
        exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA", "META-INF/MANIFEST.MF")
        exclude("module-info.class")
        exclude("META-INF/versions/*/module-info.class")
    }
}

val fatJar = tasks.register<Jar>("fatJar") {
    description = "Builds a single self-contained jar for the current OS with all runtime dependencies."
    group = "distribution"
    archiveFileName.set("mcxz.jar")
    destinationDirectory.set(distDir)
    configureFatJarContents()
}

val windowsEmbeddedJar = tasks.register<Jar>("windowsEmbeddedJar") {
    description = "Builds the lean Windows-only jar embedded inside MCXZ.exe."
    group = "distribution"
    archiveFileName.set("mcxz-win.jar")
    destinationDirectory.set(layout.buildDirectory.dir("dist-win"))
    configureFatJarContents()
}

val coreJar = tasks.register<Jar>("coreJar") {
    description = "Builds the platform-independent MCXZ core jar (without JavaFX) for universal packaging."
    group = "distribution"
    archiveFileName.set("mcxz-core.jar")
    destinationDirectory.set(layout.buildDirectory.dir("dist-universal"))
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE

    manifest {
        attributes(
            "Implementation-Title" to "MCXZ",
            "Implementation-Version" to project.version.toString(),
        )
    }

    from(sourceSets.main.get().output)
    dependsOn(configurations.runtimeClasspath)
    from({
        configurations.runtimeClasspath.get()
            .filter { !it.name.startsWith("javafx-") }
            .map { if (it.isDirectory) it else zipTree(it) }
    }) {
        exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA", "META-INF/MANIFEST.MF")
        exclude("module-info.class")
        exclude("META-INF/versions/*/module-info.class")
    }
}

val universalJar = tasks.register<Jar>("universalJar") {
    description = "Builds a single cross-platform dist/mcxz.jar that runs on Windows, Linux (x64/ARM64), and macOS (Intel/Apple Silicon)."
    group = "distribution"
    archiveFileName.set("mcxz.jar")
    destinationDirectory.set(distDir)
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE

    manifest {
        attributes(
            "Main-Class" to "io.github.mcxz.app.ui.McxzLauncher",
            "Implementation-Title" to "MCXZ",
            "Implementation-Version" to project.version.toString(),
        )
    }

    dependsOn(tasks.named("compileJava"), coreJar)
    from(sourceSets.main.get().output.classesDirs) {
        include("io/github/mcxz/app/ui/McxzLauncher*.class")
    }
    from(coreJar.map { it.archiveFile }) {
        into("META-INF/app")
    }
    universalJavafxConfigs.forEach { (platform, cfg) ->
        dependsOn(cfg)
        from(cfg) {
            into("META-INF/javafx/$platform")
        }
    }
}

/** Locates the in-box C# compiler so `dist` does not need a Visual Studio install. */
fun findCSharpCompiler(): File? {
    val windows = System.getenv("WINDIR") ?: "C:\\Windows"
    val candidates = listOf(
        "$windows\\Microsoft.NET\\Framework64\\v4.0.30319\\csc.exe",
        "$windows\\Microsoft.NET\\Framework\\v4.0.30319\\csc.exe",
    )
    return candidates.map(::File).firstOrNull { it.isFile }
}

/** Compiles MCXZ.exe from packaging/windows/McxzLauncher.cs with the in-box C# compiler. */
abstract class CompileWindowsLauncher : DefaultTask() {
    @get:InputFile
    abstract val source: RegularFileProperty

    /** Embedded into MCXZ.exe as a managed resource so the exe also works alone. */
    @get:InputFile
    abstract val jar: RegularFileProperty

    @get:OutputFile
    abstract val output: RegularFileProperty

    @get:Inject
    abstract val execOperations: ExecOperations

    @TaskAction
    fun compile() {
        val windows = System.getenv("WINDIR") ?: "C:\\Windows"
        val compiler = listOf(
            "$windows\\Microsoft.NET\\Framework64\\v4.0.30319\\csc.exe",
            "$windows\\Microsoft.NET\\Framework\\v4.0.30319\\csc.exe",
        ).map(::File).firstOrNull { it.isFile }
            ?: throw GradleException(
                "No C# compiler found. MCXZ.exe is built with the compiler bundled in " +
                    "the .NET Framework (csc.exe); install it, or build the jar only with `gradlew fatJar`.",
            )
        val target = output.get().asFile
        target.parentFile.mkdirs()
        val result = execOperations.exec {
            commandLine(
                compiler.absolutePath,
                "/nologo",
                "/target:winexe",
                "/platform:anycpu",
                "/optimize+",
                "/reference:System.dll",
                "/reference:System.Windows.Forms.dll",
                // "mcxz.jar" is both the resource name the launcher looks for and the
                // name it extracts to, so the two cannot drift apart.
                "/resource:${jar.get().asFile.absolutePath},mcxz.jar",
                "/out:${target.absolutePath}",
                source.get().asFile.absolutePath,
            )
        }
        if (result.exitValue != 0) {
            throw GradleException("Compiling MCXZ.exe failed with exit code ${result.exitValue}")
        }
    }
}

val windowsLauncher = tasks.register<CompileWindowsLauncher>("windowsLauncher") {
    description = "Compiles MCXZ.exe, the native Windows launcher, with the lean Windows jar embedded."
    group = "distribution"
    dependsOn(windowsEmbeddedJar)
    source.set(layout.projectDirectory.file("packaging/windows/McxzLauncher.cs"))
    jar.set(windowsEmbeddedJar.flatMap { it.archiveFile })
    output.set(layout.projectDirectory.file("dist/MCXZ.exe"))
}

tasks.register("dist") {
    description = "Builds dist/mcxz.jar (single self-contained jar) and dist/MCXZ.exe (native launcher)."
    group = "distribution"
    dependsOn(fatJar)
    if (System.getProperty("os.name").lowercase().contains("win")) {
        dependsOn(windowsLauncher)
    } else {
        doLast {
            logger.lifecycle(
                "Skipped MCXZ.exe: the native launcher is Windows-only. " +
                    "Run the jar with: java -jar dist/mcxz.jar",
            )
        }
    }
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
