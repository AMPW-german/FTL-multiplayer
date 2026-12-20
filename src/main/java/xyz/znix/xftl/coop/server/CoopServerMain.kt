package xyz.znix.xftl.coop.server

import java.net.InetAddress
import java.nio.file.Path
import java.util.concurrent.CountDownLatch

private const val DEFAULT_COOP_BIND_ADDRESS = "0.0.0.0"

fun main(args: Array<String>) {
    val options = parseOptions(args)
    val bind = InetAddress.getByName(options.getValue("bind"))
    val port = options.getValue("port").toIntOrNull()
        ?.takeIf { it in 1..65535 }
        ?: error("--port must be between 1 and 65535")
    val build = options.getValue("build")
    val maxConnections = positiveIntOption(options, "max-connections", DEFAULT_COOP_MAX_CONNECTIONS)
    val maxSessions = positiveIntOption(options, "max-sessions", DEFAULT_COOP_MAX_SESSIONS)
    val content = HeadlessGameContent.load(
        Path.of(options.getOrDefault("ftl-dat", "ftl.dat")),
        enableAdvancedEdition = true,
    )
    options["fingerprint"]?.let {
        require(it == content.gameplayFingerprint) {
            "--fingerprint does not match the loaded stock content"
        }
    }

    val server = CoopServer(
        bind,
        port,
        build,
        content.gameplayFingerprint,
        runtimeFactory = content.coopRuntimeFactory(finalRun = options.containsKey("final")),
        maxConnections = maxConnections,
        maxSessions = maxSessions,
        availableHullIds = content.playerShipBlueprintIds,
        defaultHullId = content.defaultPlayerShipBlueprintId,
        checkpointDirectory = Path.of(options.getOrDefault("checkpoint-dir", "coop-checkpoints")),
    )
    server.start()
    println("Co-op server listening on ${bind.hostAddress}:${server.localPort}")

    val stopped = CountDownLatch(1)
    Runtime.getRuntime().addShutdownHook(Thread {
        server.close()
        content.close()
        stopped.countDown()
    })
    stopped.await()
}

internal fun parseOptions(args: Array<String>): Map<String, String> {
    val valueOptions = setOf(
        "--bind", "--port", "--build", "--fingerprint", "--ftl-dat", "--checkpoint-dir",
        "--max-sessions", "--max-connections",
    )
    val options = mutableMapOf<String, String>()
    var index = 0
    while (index < args.size) {
        val key = args[index]
        if (key == "--final") {
            require(options.put("final", "true") == null) { "Option $key was specified more than once" }
            index++
            continue
        }
        require(key in valueOptions) {
            "Unknown option: $key"
        }
        require(index + 1 < args.size) { "Missing value for $key" }
        require(options.put(key.removePrefix("--"), args[index + 1]) == null) {
            "Option $key was specified more than once"
        }
        index += 2
    }
    options.putIfAbsent("bind", DEFAULT_COOP_BIND_ADDRESS)
    val required = listOf("port", "build")
    require(required.all(options::containsKey)) {
        "Usage: --port <port> --build <version> [--bind <address>] [--ftl-dat <path>] " +
                "[--fingerprint <sha256>] [--checkpoint-dir <path>] " +
                "[--max-sessions <positive-int>] [--max-connections <positive-int>] [--final]"
    }
    return options
}

internal fun positiveIntOption(options: Map<String, String>, name: String, default: Int): Int {
    val raw = options[name] ?: return default
    val parsed = raw.toIntOrNull()
    require(parsed != null && parsed > 0) { "--$name must be a positive integer" }
    return parsed
}
