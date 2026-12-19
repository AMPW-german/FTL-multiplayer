package xyz.znix.xftl.coop.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.znix.xftl.coop.protocol.COOP_PROTOCOL_VERSION
import xyz.znix.xftl.coop.protocol.CoopFrameCodec
import xyz.znix.xftl.coop.protocol.CoopGameOutcome
import xyz.znix.xftl.coop.protocol.CoopMessage
import xyz.znix.xftl.game.GameOverWindow
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.testkit.InGameTest
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.Socket
import java.net.SocketTimeoutException

class CoopGameFinishedTest {
    @Test
    fun perHullScoreInputsSurviveSaveGameState() {
        val kit = InGameTest(extraBlueprints = listOf(TEST_SHIP_BLUEPRINT), playerShip = TEST_SHIP)
        val ally = kit.state.addHeadlessCoopAlly(2, TEST_SHIP)
        HeadlessBattleRuntime(kit.state, seatShips = mapOf(1 to kit.player, 2 to ally))
        kit.player.coopScrapCollected = 300
        kit.player.coopCrewLost = 1
        ally.coopScrapCollected = 150
        ally.coopCrewLost = 2

        val loaded = InGameState(null, kit.state.content, kit.state.saveGameState())

        assertEquals(300, loaded.player.coopScrapCollected)
        assertEquals(1, loaded.player.coopCrewLost)
        val loadedAlly = loaded.opponents.single { it.coopSeatId == 2 }.ship
        assertEquals(150, loadedAlly.coopScrapCollected)
        assertEquals(2, loadedAlly.coopCrewLost)
    }

    @Test
    fun serverBroadcastsFinishedScoresAndReplaysThemToReconnectingCaptains() {
        val factory = object : CoopRuntimeFactory {
            override fun create(gameId: String, seatCount: Int): HeadlessBattleRuntime =
                throw UnsupportedOperationException("This test uses per-seat hulls")

            override fun createFleet(gameId: String, seats: List<CoopSeatLoadout>): HeadlessBattleRuntime {
                require(seats.map { it.seatId } == listOf(1, 2))
                val kit = InGameTest(extraBlueprints = listOf(TEST_SHIP_BLUEPRINT), playerShip = TEST_SHIP)
                val ally = kit.state.addHeadlessCoopAlly(2, TEST_SHIP)
                val runtime = HeadlessBattleRuntime(
                    kit.state,
                    seatShips = mapOf(1 to kit.player, 2 to ally),
                )
                kit.player.coopScrapCollected = 300
                kit.player.coopCrewLost = 1
                ally.coopScrapCollected = 150
                kit.state.stats.beaconsExplored = 0
                kit.state.stats.shipsDestroyed = 0
                kit.state.stats.shipsCrewKilled = 0
                kit.state.gameOver(GameOverWindow.Outcome.WIN)
                check(kit.state.isFinished)
                check(kit.state.finishedOutcome == GameOverWindow.Outcome.WIN)
                return runtime
            }
        }

        CoopServer(
            InetAddress.getLoopbackAddress(),
            0,
            "test-build",
            "test-fingerprint",
            runtimeFactory = factory,
            availableHullIds = setOf(TEST_SHIP),
            defaultHullId = TEST_SHIP,
        ).use { server ->
            server.start()
            TestPeer(server.localPort).use { hostPeer ->
                TestPeer(server.localPort).use { guestPeer ->
                    hostPeer.send(CoopMessage.Hello(COOP_PROTOCOL_VERSION, "test-build", "test-fingerprint"))
                    guestPeer.send(CoopMessage.Hello(COOP_PROTOCOL_VERSION, "test-build", "test-fingerprint"))
                    hostPeer.receiveSkipping<CoopMessage.HelloAccepted>()
                    guestPeer.receiveSkipping<CoopMessage.HelloAccepted>()
                    hostPeer.send(CoopMessage.CreateLobby("host"))
                    val lobby = hostPeer.receiveSkipping<CoopMessage.LobbyCreated>()
                    guestPeer.send(CoopMessage.JoinLobby(lobby.inviteCode, "guest"))
                    val joined = guestPeer.receiveSkipping<CoopMessage.LobbyJoined>()
                    guestPeer.send(CoopMessage.SetReady(true))
                    var guestReady = false
                    while (!guestReady) {
                        val lobbyState = hostPeer.receiveSkipping<CoopMessage.LobbyState>()
                        guestReady = lobbyState.seats.find { it.seatId == 2 }?.ready == true
                    }
                    hostPeer.send(CoopMessage.StartLobby)
                    hostPeer.receiveSkipping<CoopMessage.GameStarted>()
                    guestPeer.receiveSkipping<CoopMessage.GameStarted>()

                    val hostFinished = hostPeer.receiveSkipping<CoopMessage.GameFinished>()
                    val guestFinished = guestPeer.receiveSkipping<CoopMessage.GameFinished>()
                    assertEquals(hostFinished, guestFinished)
                    assertEquals(CoopGameOutcome.VICTORY, hostFinished.outcome)
                    assertEquals(listOf(1, 2), hostFinished.scores.map { it.seatId })
                    assertEquals(listOf("host", "guest"), hostFinished.scores.map { it.playerName })
                    assertEquals(listOf(300, 150), hostFinished.scores.map { it.scrapCollected })
                    assertEquals(listOf(1, 0), hostFinished.scores.map { it.crewLost })
                    assertTrue(hostFinished.scores[0].score > hostFinished.scores[1].score)

                    guestPeer.close()
                    hostPeer.receiveSkipping<CoopMessage.SeatReserved>()

                    TestPeer(server.localPort).use { returningPeer ->
                        returningPeer.send(CoopMessage.Hello(COOP_PROTOCOL_VERSION, "test-build", "test-fingerprint"))
                        returningPeer.receiveSkipping<CoopMessage.HelloAccepted>()
                        returningPeer.send(CoopMessage.Reconnect(lobby.gameId, joined.seatId, joined.reconnectCredential))
                        returningPeer.receiveSkipping<CoopMessage.SeatReclaimed>()
                        assertEquals(hostFinished, returningPeer.receiveSkipping<CoopMessage.GameFinished>())
                    }
                }
            }
        }
    }

    private class TestPeer(port: Int) : AutoCloseable {
        private val socket = Socket(InetAddress.getLoopbackAddress(), port).apply { soTimeout = 15_000 }
        private val input = DataInputStream(socket.getInputStream())
        private val output = DataOutputStream(socket.getOutputStream())

        fun send(message: CoopMessage) = CoopFrameCodec.write(output, message)

        inline fun <reified T : CoopMessage> receiveSkipping(): T {
            while (true) {
                val message = try {
                    CoopFrameCodec.read(input) ?: error("Connection closed")
                } catch (timeout: SocketTimeoutException) {
                    val wrapped = SocketTimeoutException("Timed out waiting for ${T::class.simpleName}")
                    wrapped.initCause(timeout)
                    throw wrapped
                }
                if (message is CoopMessage.Error)
                    throw AssertionError("Server rejected the test flow: ${message.code}: ${message.detail}")
                if (message is T)
                    return message
            }
        }

        override fun close() = socket.close()
    }

    private companion object {
        const val TEST_SHIP = "PLAYER_SHIP_COOP_FINISHED_TEST"
        const val TEST_SHIP_BLUEPRINT = """<FTL>
    <shipBlueprint name="PLAYER_SHIP_COOP_FINISHED_TEST" layout="test_ship" img="test_ship">
        <health amount="30"/>
        <maxPower amount="30"/>
        <systemList>
            <oxygen power="1" max="1" room="0"/>
            <pilot power="1" max="1" room="1"/>
            <engines power="1" max="1" room="2"/>
            <weapons power="1" max="1" room="3"/>
        </systemList>
    </shipBlueprint>
</FTL>"""
    }
}
