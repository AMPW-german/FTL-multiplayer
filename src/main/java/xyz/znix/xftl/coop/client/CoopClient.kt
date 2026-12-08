package xyz.znix.xftl.coop.client

import xyz.znix.xftl.coop.protocol.COOP_PROTOCOL_VERSION
import xyz.znix.xftl.coop.protocol.CoopFrameCodec
import xyz.znix.xftl.coop.protocol.CoopMessage
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * A small reliable client transport. Networking and framing happen off the
 * render thread; the game state polls immutable messages once per frame.
 */
class CoopClient(
    private val host: String,
    private val port: Int,
    private val buildVersion: String,
    private val gameplayFingerprint: String,
) : AutoCloseable {
    enum class Phase { CONNECTING, CONNECTED, FAILED, CLOSED }

    @Volatile
    var phase: Phase = Phase.CONNECTING
        private set

    @Volatile
    var failure: String? = null
        private set

    private val incoming = ConcurrentLinkedQueue<CoopMessage>()
    private val outgoing = LinkedBlockingQueue<CoopMessage>()
    private val closed = AtomicBoolean(false)
    private val commandCounter = AtomicLong(System.nanoTime())

    @Volatile
    private var socket: Socket? = null
    private var reader: Thread? = null
    private var writer: Thread? = null

    fun start() {
        Thread({
            try {
                val created = Socket()
                socket = created
                created.connect(InetSocketAddress(host, port), 5000)
                created.tcpNoDelay = true
                val input = DataInputStream(created.getInputStream())
                val output = DataOutputStream(created.getOutputStream())
                CoopFrameCodec.write(
                    output,
                    CoopMessage.Hello(COOP_PROTOCOL_VERSION, buildVersion, gameplayFingerprint),
                )
                startWriter(output)
                startReader(input)
            } catch (ex: Exception) {
                fail(ex.message ?: ex.javaClass.simpleName)
            }
        }, "coop-client-connect").apply { isDaemon = true }.start()
    }

    private fun startReader(input: DataInputStream) {
        reader = Thread({
            try {
                while (!closed.get()) {
                    val message = CoopFrameCodec.read(input) ?: break
                    if (message is CoopMessage.HelloAccepted) {
                        if (message.gameplayFingerprint != gameplayFingerprint) {
                            fail("The server's game content does not match this client")
                            break
                        }
                        phase = Phase.CONNECTED
                    }
                    incoming.add(message)
                }
                if (!closed.get() && phase != Phase.FAILED)
                    fail("Connection closed")
            } catch (_: EOFException) {
                if (!closed.get()) fail("Connection closed")
            } catch (ex: Exception) {
                if (!closed.get()) fail(ex.message ?: ex.javaClass.simpleName)
            }
        }, "coop-client-read").apply { isDaemon = true }
        reader!!.start()
    }

    private fun startWriter(output: DataOutputStream) {
        writer = Thread({
            try {
                while (!closed.get()) {
                    val message = outgoing.poll(250, TimeUnit.MILLISECONDS) ?: continue
                    CoopFrameCodec.write(output, message)
                }
            } catch (ex: Exception) {
                if (!closed.get()) fail(ex.message ?: ex.javaClass.simpleName)
            }
        }, "coop-client-write").apply { isDaemon = true }
        writer!!.start()
    }

    fun send(message: CoopMessage) {
        if (phase == Phase.CONNECTED || phase == Phase.CONNECTING)
            outgoing.offer(message)
    }

    fun nextCommandId(): Long = commandCounter.incrementAndGet()

    fun poll(): CoopMessage? = incoming.poll()

    inline fun drainMessages(block: (CoopMessage) -> Unit) {
        while (true) {
            block(poll() ?: return)
        }
    }

    private fun fail(reason: String) {
        if (phase == Phase.FAILED || phase == Phase.CLOSED)
            return
        failure = reason
        phase = Phase.FAILED
        closeSocket()
    }

    private fun closeSocket() {
        try {
            socket?.close()
        } catch (_: IOException) {
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true))
            return
        phase = Phase.CLOSED
        closeSocket()
        reader?.interrupt()
        writer?.interrupt()
    }
}
