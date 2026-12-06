package xyz.znix.xftl.jmh

import org.openjdk.jmh.annotations.Benchmark
import org.openjdk.jmh.annotations.BenchmarkMode
import org.openjdk.jmh.annotations.Fork
import org.openjdk.jmh.annotations.Level
import org.openjdk.jmh.annotations.Measurement
import org.openjdk.jmh.annotations.Mode
import org.openjdk.jmh.annotations.OutputTimeUnit
import org.openjdk.jmh.annotations.Scope
import org.openjdk.jmh.annotations.Setup
import org.openjdk.jmh.annotations.State
import org.openjdk.jmh.annotations.TearDown
import org.openjdk.jmh.annotations.Warmup
import xyz.znix.xftl.coop.server.HeadlessBattleRuntime
import xyz.znix.xftl.coop.server.HeadlessGameContent
import xyz.znix.xftl.game.Difficulty
import xyz.znix.xftl.game.InGameState
import java.nio.file.Path
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@BenchmarkMode(Mode.SampleTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 2, time = 2)
@Measurement(iterations = 4, time = 5)
@Fork(1)
open class CoopFleetCombatBenchmark {
    @Benchmark
    fun sixtyTicksAndSnapshots(state: SimulationState): Long {
        if (state.runtime.snapshot(1).phase != "BATTLE")
            state.resetBattle()
        return runCombatBatch(state.runtime)
    }

    @Benchmark
    fun fourConcurrentSessions(state: FourSessionState): Long {
        state.resetFinishedBattles()
        val jobs = state.runtimes.map { runtime ->
            state.executor.submit<Long> {
                runCombatBatch(runtime)
            }
        }
        return jobs.sumOf { it.get() }
    }

    private fun runCombatBatch(runtime: HeadlessBattleRuntime): Long {
        val phase = runtime.snapshot(1).phase
        check(phase == "BATTLE") {
            "Benchmark fixture must be in active combat; got $phase with ${runtime.game.opponents.size} opponents " +
                "and ${runtime.game.opponents.count { it.hostile }} hostile"
        }
        var totalSteps = 0
        while (totalSteps < 60) {
            runtime.headlessEventState()?.second?.let { event ->
                val choice = event.choices.firstOrNull { it.enabled && it.choiceId == "continue" }
                    ?: event.choices.firstOrNull { it.enabled }
                    ?: error("Benchmark event has no legal continuation")
                check(runtime.chooseHeadlessEventOption(choice.choiceId))
            }
            val advanced = runtime.advance(1.0 / 60.0)
            totalSteps += advanced
            if (totalSteps % 4 == 0)
                runtime.snapshot(1)
        }
        check(totalSteps in 60..61) { "Expected about 60 active simulation steps, got $totalSteps" }
        return totalSteps.toLong()
    }

    @State(Scope.Thread)
    open class SimulationState {
        private lateinit var content: HeadlessGameContent
        lateinit var runtime: HeadlessBattleRuntime
            private set

        @Setup(Level.Trial)
        fun loadContent() {
            val archive = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
            content = HeadlessGameContent.load(archive, enableAdvancedEdition = true)
        }

        @Setup(Level.Iteration)
        fun resetBattle() {
            val primary = content.defaultPlayerShipBlueprintId
            val game = InGameState.forHeadlessCoopCampaign(content.content, primary, Difficulty.NORMAL)
            val enemy = game.eventManager.getShips().sortedBy { it.name }.first()
            game.startHeadlessBattle(enemy.name, 3, 0x5eed)
            val ships = linkedMapOf(1 to game.player)
            (2..3).forEach { seatId ->
                ships[seatId] = game.addHeadlessCoopAlly(seatId, primary)
            }
            runtime = HeadlessBattleRuntime(game, seatShips = ships)
            check(runtime.snapshot(1).phase == "BATTLE") {
                "Expected active 3-v-3 fixture, got ${runtime.snapshot(1).phase} with " +
                    "${game.opponents.size} opponents (${game.opponents.count { it.hostile }} hostile)"
            }
        }

        @TearDown(Level.Trial)
        fun closeContent() = content.close()
    }

    @State(Scope.Benchmark)
    open class FourSessionState {
        private lateinit var content: HeadlessGameContent
        lateinit var runtimes: List<HeadlessBattleRuntime>
            private set
        val executor = Executors.newFixedThreadPool(4) { task ->
            Thread(task, "coop-bench-session").apply { isDaemon = true }
        }

        @Setup(Level.Trial)
        fun loadContent() {
            val archive = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
            content = HeadlessGameContent.load(archive, enableAdvancedEdition = true)
        }

        @Setup(Level.Iteration)
        fun resetAllBattles() {
            runtimes = (1..4).map { index -> createBattle("session-$index") }
        }

        fun resetFinishedBattles() {
            runtimes = runtimes.mapIndexed { index, runtime ->
                if (runtime.snapshot(1).phase != "BATTLE") createBattle("session-${index + 1}") else runtime
            }
        }

        private fun createBattle(gameId: String): HeadlessBattleRuntime {
            val primary = content.defaultPlayerShipBlueprintId
            val game = InGameState.forHeadlessCoopCampaign(content.content, primary, Difficulty.NORMAL)
            val enemy = game.eventManager.getShips().sortedBy { it.name }.first()
            game.startHeadlessBattle(enemy.name, 3, gameId.hashCode())
            check(game.opponents.count { it.hostile } == 3) {
                "Expected three hostile ships after battle setup; got ${game.opponents.count { it.hostile }}"
            }
            val ships = linkedMapOf(1 to game.player)
            (2..3).forEach { seatId -> ships[seatId] = game.addHeadlessCoopAlly(seatId, primary) }
            check(game.opponents.count { it.hostile } == 3) {
                "Expected three hostile ships after fleet setup; got ${game.opponents.count { it.hostile }}"
            }
            return HeadlessBattleRuntime(game, seatShips = ships)
        }

        @TearDown(Level.Trial)
        fun close() {
            executor.shutdownNow()
            content.close()
        }
    }
}
