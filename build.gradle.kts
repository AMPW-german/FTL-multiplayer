import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

plugins {
    // Apply the java plugin to add support for Java
    java

    // Apply the application plugin to add support for building an application
    application

    id("org.jetbrains.kotlin.jvm") version "1.9.10"

    // Make JMH available for performance experiments
    id("me.champeau.jmh") version "0.7.2"
}

repositories {
    mavenCentral()
}

val lwjglNatives = listOf(
    // No 32-bit support, as nothing uses it.
    "natives-windows-arm64",
    "natives-windows",

    "natives-macos-arm64",
    "natives-macos",

    "natives-linux-arm64",
    "natives-linux",
)

dependencies {
    // We use Slipstream as a library, to patch in mods on-the-fly
    implementation(project(":slipstream"))

    implementation("org.slick2d:slick2d-core:1.0.2") {
        // We're only using a few things from Slick, like its image and audio
        // decoders, so we don't need all it's native libraries. In fact, we
        // really shouldn't: we don't want both LWJGL 2 and 3!
        isTransitive = false
    }

    // There's a few libraries that Slick uses that we do need, though.
    implementation("org.jcraft:jorbis:0.0.17")

    // JDOM is our XML parser
    implementation("org.jdom:jdom2:2.0.6.1")

    // Use JUnit test framework
    testImplementation("junit:junit:4.13.1")

    implementation("org.jetbrains.kotlin:kotlin-stdlib")

    // 3.3.4 and later have GLFW 3.4, which can create windows with some
    // Windows OpenGL drivers 3.3 can't (such as in VMs, and on ARM)
    implementation(platform("org.lwjgl:lwjgl-bom:3.3.6"))

    implementation("org.lwjgl", "lwjgl")
    implementation("org.lwjgl", "lwjgl-glfw")
    implementation("org.lwjgl", "lwjgl-openal")
    implementation("org.lwjgl", "lwjgl-opengl")
    // Native file dialogs, for picking ftl.dat
    implementation("org.lwjgl", "lwjgl-tinyfd")
    // Rendering TrueType fonts, for the ftl.dat selection screen's title
    implementation("org.lwjgl", "lwjgl-stb")

    // Include all the platform-specific libraries, so our fatJar can run
    // on any supported platform.
    for (platform in lwjglNatives) {
        runtimeOnly("org.lwjgl", "lwjgl", classifier = platform)
        runtimeOnly("org.lwjgl", "lwjgl-glfw", classifier = platform)
        runtimeOnly("org.lwjgl", "lwjgl-openal", classifier = platform)
        runtimeOnly("org.lwjgl", "lwjgl-opengl", classifier = platform)
        runtimeOnly("org.lwjgl", "lwjgl-tinyfd", classifier = platform)
        runtimeOnly("org.lwjgl", "lwjgl-stb", classifier = platform)
    }
}

// Define the main class for the application
application {
    mainClass.set("xyz.znix.xftl.App")

    // On Mac, all UI stuff must happen on the first thread, including
    // our GLFW stuff.
    // This option doesn't exist on other platforms.
    if (System.getProperty("os.name").contains("Mac OS")) {
        applicationDefaultJvmArgs = listOf("-XstartOnFirstThread")
    }
}

// OpenAL Soft logs its own errors (on macOS, one about the audio device's
// type that doesn't matter) straight to the console: keep it quiet
tasks.named<JavaExec>("run") {
    environment("ALSOFT_LOGLEVEL", "0")
}

java.sourceCompatibility = JavaVersion.VERSION_17
java.targetCompatibility = JavaVersion.VERSION_17

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

// Write the version and the build date into the jar, for the game to show
// in the corner of the screen (see BuildInfo). The date changes every time,
// so this always runs, but it's only resources that get rebuilt.
val buildInfo by tasks.registering {
    val outputDir = layout.buildDirectory.dir("generated/buildInfo")
    val version = project.property("xftlVersion").toString()
    outputs.dir(outputDir)
    outputs.upToDateWhen { false }

    doLast {
        val date = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
        val file = outputDir.get().file("xftl-build.properties").asFile
        file.parentFile.mkdirs()
        file.writeText("version=$version\ndate=$date\n")
    }
}
sourceSets.main.get().resources.srcDir(buildInfo)

val jar: Jar by tasks
val classes: Task by tasks

val fatJar by tasks.registering(Jar::class) {
    dependsOn(classes)

    // This is already properly added to runtimeClasspath, but it's not set
    // to automatically build - compileJava will run, but not the jar task.
    dependsOn(":slipstream:jar")

    manifest {
        attributes["Main-Class"] = application.mainClass.get()
    }

    archiveBaseName.set("FTL-Multiplayer")
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE

    // Use our sources first, so we can replace Slick classes
    from(sourceSets.main.get().output)

    from(configurations.runtimeClasspath.get().map { file ->
        // Exclude signature files, since if the jar is signed
        // we have to do the whole thing at once.
        zipTree(file).matching {
            exclude("META-INF/*.SF")
            exclude("META-INF/*.RSA")
        }
    })
}

tasks.test {
    // Don't let the tests' games save over the one being played (see
    // ContinueSave)
    systemProperty("xftl.tests", "true")
}

tasks.register<JavaExec>("runCoopServer") {
    group = "application"
    description = "Runs the standalone headless co-op connection server."
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("xyz.znix.xftl.coop.server.CoopServerMainKt")
    args = providers.gradleProperty("coopServerArgs").orNull
        ?.split(Regex("\\s+"))
        ?.filter(String::isNotBlank)
        ?: emptyList()
}

tasks.register("runMultiplayerDev") {
    group = "application"
    description = "Compiles the game, then runs a local co-op server and named game instances. Pass -Pfinal to start beside the last stand."
    dependsOn(classes)
    dependsOn(":slipstream:jar")

    doLast {
        val javaExecutableName = if (System.getProperty("os.name").startsWith("Windows")) "java.exe" else "java"
        val javaExecutable = file("${System.getProperty("java.home")}/bin/$javaExecutableName").absolutePath
        val classpath = sourceSets.main.get().runtimeClasspath.asPath
        val workingDirectory = layout.projectDirectory.asFile
        val devDirectory = layout.buildDirectory.dir("multiplayer-dev").get().asFile
        val instanceCount = providers.gradleProperty("multiplayerInstances").orNull?.let { value ->
            value.toIntOrNull()?.takeIf { it > 0 } ?: error("-PmultiplayerInstances must be a positive integer")
        } ?: 2
        val processes = mutableListOf<Pair<String, Process>>()

        fun launch(
            label: String,
            mainClass: String,
            arguments: List<String>,
            environment: Map<String, String> = emptyMap(),
            jvmArguments: List<String> = emptyList(),
        ) {
            val command = listOf(javaExecutable) + jvmArguments + listOf("-cp", classpath, mainClass) + arguments
            val builder = ProcessBuilder(command)
            builder.directory(workingDirectory)
            builder.redirectErrorStream(true)
            builder.environment().putAll(environment)
            val process = builder.start()
            processes.add(label to process)
            Thread {
                try {
                    process.inputStream.bufferedReader().forEachLine { println("[$label] $it") }
                } catch (_: Exception) {
                }
            }.apply {
                isDaemon = true
                name = "runMultiplayerDev-$label-output"
                start()
            }
            println("[runMultiplayerDev] Started $label (pid ${process.pid()})")
        }

        fun stopChildren() {
            processes.forEach { (_, process) ->
                if (process.isAlive) process.destroy()
            }
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            for ((_, process) in processes) {
                while (process.isAlive) {
                    val remaining = deadline - System.nanoTime()
                    if (remaining <= 0) break
                    try {
                        process.waitFor(remaining, TimeUnit.NANOSECONDS)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        break
                    }
                }
            }
            processes.forEach { (_, process) ->
                if (process.isAlive) process.destroyForcibly()
            }
        }

        val shutdownHook = Thread { stopChildren() }
        Runtime.getRuntime().addShutdownHook(shutdownHook)
        try {
            val finalRun = providers.gradleProperty("final").isPresent
            val serverArguments = mutableListOf(
                "--bind", "127.0.0.1",
                "--port", "3035",
                "--build", project.property("xftlVersion").toString(),
                "--ftl-dat", workingDirectory.resolve("ftl.dat").absolutePath,
                "--checkpoint-dir", devDirectory.resolve("coop-checkpoints").absolutePath,
            )
            if (finalRun)
                serverArguments += "--final"
            launch(
                "coop-server",
                "xyz.znix.xftl.coop.server.CoopServerMainKt",
                serverArguments,
            )

            val clientJvmArgs = application.applicationDefaultJvmArgs.toList()
            val devPingColours = listOf("FF59BF", "35C7FF", "FFB703", "8CE99A", "C77DFF", "FF6B6B")
            repeat(instanceCount) { index ->
                val playerNumber = index + 1
                val environment = mutableMapOf(
                    "ALSOFT_LOGLEVEL" to "0",
                    "XFTL_SAVE_PATH" to devDirectory.resolve("player-$playerNumber").absolutePath,
                    "XFTL_COOP_PLAYER_NAME" to "Player $playerNumber",
                )
                environment["XFTL_COOP_PING_COLOUR"] =
                    devPingColours[(playerNumber - 1) % devPingColours.size]
                launch(
                    "player-$playerNumber",
                    application.mainClass.get(),
                    emptyList(),
                    environment,
                    clientJvmArgs,
                )
            }

            println("[runMultiplayerDev] Server and $instanceCount game instance(s) are running; stop this task to close them.")
            while (true) {
                val exited = processes.firstOrNull { (_, process) -> !process.isAlive }
                if (exited != null) {
                    println("[runMultiplayerDev] ${exited.first} exited with status ${exited.second.exitValue()}; stopping the rest.")
                    break
                }
                Thread.sleep(250)
            }
        } catch (ex: InterruptedException) {
            println("[runMultiplayerDev] Interrupted; stopping child processes.")
            throw ex
        } finally {
            stopChildren()
            try {
                Runtime.getRuntime().removeShutdownHook(shutdownHook)
            } catch (_: IllegalStateException) {
            }
        }
    }
}
