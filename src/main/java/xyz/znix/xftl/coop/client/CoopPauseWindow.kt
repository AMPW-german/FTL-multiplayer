package xyz.znix.xftl.coop.client

import xyz.znix.xftl.coop.protocol.CoopMessage
import xyz.znix.xftl.f
import xyz.znix.xftl.game.ConfirmWindow
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.PauseWindow
import xyz.znix.xftl.rendering.Colour
import xyz.znix.xftl.rendering.Graphics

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
    private val smallFont = game.getFont("c&c")

    override fun draw(g: Graphics) {
        super.draw(g)
        val gameId = session.gameId ?: return
        g.pushTransform()
        g.translate(position.x.f, position.y.f)
        smallFont.drawString(200f, (size.y - 32).f, "ROOM / SAVE ID", Colour.lightGray)
        smallFont.drawString(200f, (size.y - 17).f, gameId, Colour.white)
        g.popTransform()
    }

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
            "Leave and save this fleet at its last stable checkpoint?\nEvery other captain will be disconnected."
        else
            "Leave permanently? Your ship and crew will be removed."
        val ui = game.shipUI
        ui.showMenuWindow(ConfirmWindow(game, message, {
            close()
            requestLeave(quitAfterwards)
        }) { ui.showPauseWindow() })
    }
}
