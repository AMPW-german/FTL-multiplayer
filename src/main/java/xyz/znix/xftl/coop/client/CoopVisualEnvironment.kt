package xyz.znix.xftl.coop.client

import xyz.znix.xftl.coop.protocol.SnapshotEnvironment
import xyz.znix.xftl.environment.AbstractEnvironment
import xyz.znix.xftl.environment.AsteroidEnvironment
import xyz.znix.xftl.environment.EnvironmentBackdropShipVisual
import xyz.znix.xftl.environment.NebulaEnvironment
import xyz.znix.xftl.environment.NebulaCloudVisualState
import xyz.znix.xftl.environment.PulsarEnvironment
import xyz.znix.xftl.environment.SunEnvironment
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.sector.Beacon
import xyz.znix.xftl.sys.GameContainer

/**
 * Presentation-only copy of the server's current beacon environment. Its parts
 * are the stock environment classes so the existing renderer and hazard warning
 * UI recognise them, but their gameplay update methods are never run locally.
 */
class CoopVisualEnvironment(
    game: InGameState,
    beacon: Beacon,
    initialState: SnapshotEnvironment,
) : AbstractEnvironment(game, beacon) {
    private var typeSignature: List<String> = emptyList()
    private var visualParts: List<AbstractEnvironment> = emptyList()
    private var columnBackdropPath: String? = null

    override val type: Beacon.EnvironmentType
        get() = visualParts.firstOrNull()?.type ?: Beacon.EnvironmentType.NORMAL

    override val parts: List<AbstractEnvironment>
        get() = visualParts

    init {
        sync(initialState)
    }

    fun sync(state: SnapshotEnvironment) {
        val signature = state.types.map { it.name }
        if (signature != typeSignature) {
            typeSignature = signature
            visualParts = state.types.map { type ->
                Beacon.EnvironmentType.valueOf(type.name).create(game, beacon)
            }
        }

        val fleetShips = state.fleetShips.map {
            EnvironmentBackdropShipVisual(it.imagePath, it.gridX, it.gridY, it.offsetX, it.offsetY)
        }
        for (part in visualParts) {
            part.applyVisualBackdrop(state.backgroundPath, state.planetPath, fleetShips)
            when (part) {
                is AsteroidEnvironment -> state.asteroid?.let {
                    part.applyCoopVisualState(it.animationTime)
                }
                is SunEnvironment -> state.sun?.let {
                    part.applyCoopVisualState(it.time, it.nextFlareTime, it.lastFlareTime)
                }
                is PulsarEnvironment -> state.pulsar?.let {
                    part.applyCoopVisualState(it.animationTime, it.timeToPulse, it.pulseTimer)
                }
                is NebulaEnvironment -> part.applyCoopVisualState(
                    state.nebulaClouds.map {
                        NebulaCloudVisualState(
                            it.x,
                            it.y,
                            it.alpha,
                            it.scale,
                            it.fadingIn,
                            it.replaced,
                            it.nextLightning,
                            it.lightningTimer,
                            it.lightningRotation,
                            it.replaceThreshold,
                        )
                    },
                )
            }
        }
        columnBackdropPath = state.columnBackdropPath
    }

    fun advanceVisualTime(dt: Float) {
        for (part in visualParts) {
            when (part) {
                is AsteroidEnvironment -> part.advanceCoopVisualTime(dt)
                is SunEnvironment -> part.advanceCoopVisualTime(dt)
                is PulsarEnvironment -> part.advanceCoopVisualTime(dt)
                is NebulaEnvironment -> part.advanceCoopVisualTime(dt)
            }
        }
    }

    override fun renderBackground(gc: GameContainer, g: Graphics) {
        renderBackdrop(gc, g)
        columnBackdropPath?.let {
            drawCoveringScreen(gc, game.getImg(it), pauseShade(game))
        }
        renderScenery(gc, g)
    }

    override fun renderBackdrop(gc: GameContainer, g: Graphics) {
        val ordered = drawOrder()
        val withPicture = ordered.firstOrNull { !it.type.isNebula } ?: visualParts.firstOrNull() ?: return
        withPicture.renderBackdrop(gc, g)
    }

    override fun renderScenery(gc: GameContainer, g: Graphics) {
        for (part in drawOrder()) {
            part.renderScenery(gc, g)
        }
    }

    override fun renderOverlay(gc: GameContainer, g: Graphics) {
        for (part in drawOrder()) {
            part.renderOverlay(gc, g)
        }
    }

    override fun update(dt: Float) {
        advanceVisualTime(dt)
    }

    private fun drawOrder(): List<AbstractEnvironment> =
        visualParts.sortedBy {
            when (it.type) {
                Beacon.EnvironmentType.ASTEROID -> 2
                Beacon.EnvironmentType.SUN, Beacon.EnvironmentType.PULSAR -> 1
                else -> 0
            }
        }
}
