package xyz.znix.xftl.coop.client

import xyz.znix.xftl.coop.protocol.CoopMessage
import xyz.znix.xftl.game.SaveProfile

internal fun isNewerBattleSnapshot(
    current: CoopMessage.BattleSnapshot?,
    incoming: CoopMessage.BattleSnapshot,
): Boolean =
    current == null ||
        incoming.encounterId > current.encounterId ||
        incoming.encounterId == current.encounterId && (
            incoming.tick > current.tick ||
                incoming.tick == current.tick && incoming.revision > current.revision
            )

/** The authoritative co-op state most recently received by the client. */
class CoopClientSession(val client: CoopClient) {
    var gameId: String? = null
    var seatId: Int = 0
    var inviteCode: String? = null
    var reconnectCredential: String? = null
    var lobby: CoopMessage.LobbyState? = null
    var gameStarted = false
    var snapshot: CoopMessage.BattleSnapshot? = null
    var ballot: CoopMessage.CampaignBallotState? = null
    var event: CoopMessage.CampaignEventState? = null
    var store: CoopMessage.StoreInventoryState? = null
    var resources: CoopMessage.FleetResourcesState? = null
    var pause: CoopMessage.PauseState? = null
    var reconnectVote: CoopMessage.ReconnectVoteState? = null
    var checkpointNotice: CoopMessage.CheckpointNotice? = null
    var leaveResult: CoopMessage.LeaveGameResult? = null
    var sessionEnded: CoopMessage.SessionEnded? = null
    var gameFinished: CoopMessage.GameFinished? = null
    var gameRestarted: CoopMessage.GameRestarted? = null
    val departureNotices = ArrayDeque<CoopMessage.SeatDeparted>()
    val shipsJumpedAway = ArrayDeque<CoopMessage.ShipJumpedAway>()
    val pings = ArrayDeque<CoopMessage.PlayerPing>()
    val seatPingColours = mutableMapOf<Int, Int>()
    var lastError: CoopMessage.Error? = null
    val commandResults = ArrayDeque<CoopMessage.CommandResult>()
    val storeResults = ArrayDeque<CoopMessage.StoreTransactionResult>()
    val voteResults = ArrayDeque<CoopMessage.CampaignVoteResult>()
    var seatReserved: CoopMessage.SeatReserved? = null
    private var snapshotEncounterFloor = Long.MIN_VALUE

    fun update() {
        client.drainMessages(::handleMessage)
    }

    internal fun handleMessage(message: CoopMessage) {
        when (message) {
            is CoopMessage.LobbyCreated -> {
                gameId = message.gameId
                seatId = message.seatId
                inviteCode = message.inviteCode
                reconnectCredential = message.reconnectCredential
            }
            is CoopMessage.LobbyJoined -> {
                gameId = message.gameId
                seatId = message.seatId
                reconnectCredential = message.reconnectCredential
            }
            is CoopMessage.LobbyState -> {
                if ((lobby?.revision ?: -1) < message.revision) {
                    lobby = message
                    seatPingColours.clear()
                    message.seats.forEach { seatPingColours[it.seatId] = it.colourRgb }
                }
                inviteCode?.let { }
            }
            is CoopMessage.GameStarted -> gameStarted = true
            is CoopMessage.BattleSnapshot -> {
                if (message.encounterId >= snapshotEncounterFloor && isNewerBattleSnapshot(snapshot, message))
                    snapshot = message
            }
            is CoopMessage.CampaignBallotState -> ballot = message
            is CoopMessage.CampaignEventState -> event = message
            is CoopMessage.StoreInventoryState -> store = message
            is CoopMessage.FleetResourcesState -> resources = message
            is CoopMessage.PauseState -> pause = message
            is CoopMessage.ReconnectVoteState -> reconnectVote = message
            is CoopMessage.CheckpointNotice -> checkpointNotice = message
            is CoopMessage.SeatReserved -> seatReserved = message
            is CoopMessage.SeatReclaimed -> {
                gameId = message.gameId
                seatId = message.seatId
                reconnectCredential = message.reconnectCredential
            }
            is CoopMessage.LeaveGameResult -> leaveResult = message
            is CoopMessage.SessionEnded -> sessionEnded = message
            is CoopMessage.GameFinished -> gameFinished = message
            is CoopMessage.GameRestarted -> restart(message)
            is CoopMessage.SeatDeparted -> departureNotices.addLast(message)
            is CoopMessage.ShipJumpedAway -> shipsJumpedAway.addLast(message)
            is CoopMessage.PlayerPing -> pings.addLast(message)
            is CoopMessage.PlayerColour -> seatPingColours[message.seatId] = message.colourRgb
            is CoopMessage.CommandResult -> commandResults.addLast(message)
            is CoopMessage.StoreTransactionResult -> storeResults.addLast(message)
            is CoopMessage.CampaignVoteResult -> voteResults.addLast(message)
            is CoopMessage.Error -> lastError = message
            else -> Unit
        }
    }

    private fun restart(message: CoopMessage.GameRestarted) {
        gameRestarted = message
        snapshotEncounterFloor = message.encounterId
        snapshot = null
        ballot = null
        event = null
        store = null
        resources = null
        pause = null
        reconnectVote = null
        checkpointNotice = null
        seatReserved = null
        gameFinished = null
        departureNotices.clear()
        shipsJumpedAway.clear()
        pings.clear()
        commandResults.clear()
        storeResults.clear()
        voteResults.clear()
    }

    fun send(message: CoopMessage) = client.send(message)

    fun rememberReconnect(profile: SaveProfile) {
        if (profile.coopReconnectGameId != gameId)
            profile.coopReconnectGameId = gameId
        if (profile.coopReconnectSeatId != seatId)
            profile.coopReconnectSeatId = seatId
        if (profile.coopReconnectCredential != reconnectCredential)
            profile.coopReconnectCredential = reconnectCredential
    }

    fun clearReconnect(profile: SaveProfile) {
        if (profile.coopReconnectGameId != null)
            profile.coopReconnectGameId = null
        if (profile.coopReconnectSeatId != 0)
            profile.coopReconnectSeatId = 0
        if (profile.coopReconnectCredential != null)
            profile.coopReconnectCredential = null
    }
}
