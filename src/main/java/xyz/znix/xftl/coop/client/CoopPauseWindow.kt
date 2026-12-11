package xyz.znix.xftl.coop.client

import xyz.znix.xftl.coop.protocol.CoopMessage
import xyz.znix.xftl.game.ConfirmWindow
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.PauseWindow

/** The stock escape menu, with co-op's destructive fleet actions made explicit. */
class CoopPauseWindow(
    game: InGameState,
    close: () -> Unit,
    private val session: CoopClientSession,
    private val requestLeave: (quitAfterwards: Boolean) -> Unit,
    private val requestRestart: () -> Unit,
    private val notice: (String) -> Unit,
) : PauseWindow(game, close) {
    private val isHost: Boolean
        get() = session.lobby?.ownerSeatId == session.seatId

    override fun mainMenuClicked() {
        confirmLeave(false)
    }

    override fun hangarClicked() {
        confirmLeave(false)
    }

    override fun restartClicked() {
        if (!isHost) {
            notice("Only the host can restart the fleet")
            return
        }
        val ui = game.shipUI
        ui.showMenuWindow(ConfirmWindow(game, "Restart this fleet from the beginning for every captain?", {
            session.send(CoopMessage.RestartGame)
            requestRestart()
        }) { ui.showPauseWindow() })
    }

    override fun quitClicked() {
        confirmLeave(true)
    }

    private fun confirmLeave(quitAfterwards: Boolean) {
        val message = if (isHost)
            "Leave and save this fleet at its last stable checkpoint?"
        else
            "Leave permanently? Your ship and crew will be removed."
        val ui = game.shipUI
        ui.showMenuWindow(ConfirmWindow(game, message, {
            close()
            requestLeave(quitAfterwards)
        }) { ui.showPauseWindow() })
    }
}
