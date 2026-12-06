package isolate

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class GameTest {
    private val seeds = (1..40).toList()

    @Test
    fun levelsAreDeterministic() {
        for (seed in seeds.take(5)) for (round in 0..6) {
            assertEquals(Generator.level(seed, round).fingerprint(), Generator.level(seed, round).fingerprint())
        }
    }

    @Test
    fun everyLevelHasAFairPlanAndTheTrapsItPromises() {
        for (seed in seeds) for (round in 0..9) {
            val level = Generator.level(seed, round)
            val d = Difficulty.forRound(round)
            assertEquals(d.enemies, level.enemies.size)
            assertEquals(d.spots, level.spots.size)
            val plan = assertNotNull(Solver.bestPlan(level), "seed $seed round $round")
            var alive = level.allEnemies
            for (step in plan) {
                val s = Solver.step(level, alive, step.spot)
                assertTrue(s.threats <= 1 && s.kills != 0)
                alive = alive and s.kills.inv()
            }
            assertEquals(0, alive)
            assertTrue(plan.size >= 2)
            if (d.needsTrap) assertTrue(Solver.traps(level, level.allEnemies).isNotEmpty(), "seed $seed round $round")
            // Threats are always enemies you can also shoot back at.
            for (s in level.spots.indices) assertEquals(level.threats[s], level.threats[s] and level.targets[s])
        }
    }

    @Test
    fun lineOfSightIsSymmetric() {
        val level = Generator.level(7, 5)
        val rng = Rng(99)
        repeat(2000) {
            val ax = 1 + rng.nextDouble() * 18
            val ay = 1 + rng.nextDouble() * 10
            val bx = 1 + rng.nextDouble() * 18
            val by = 1 + rng.nextDouble() * 10
            assertEquals(level.lineOfSight(ax, ay, bx, by), level.lineOfSight(bx, by, ax, ay))
        }
    }

    @Test
    fun aCoachWithDecentReactionsNeverDies() {
        for (seed in seeds.take(20)) {
            val game = Game(seed)
            val pilot = AutoPilot()
            while (game.phase != Phase.Over) {
                pilot.act(game, 16.0); game.update(16.0)
            }
            assertTrue(game.results.all { it.cleared }, "seed $seed: ${game.results}")
            assertTrue(game.results.count { it.cleared } >= 5, "seed $seed cleared ${game.results.size}")
            assertTrue(game.results.all { it.crossfires == 0 })
        }
    }

    @Test
    fun walkingIntoACrossfireAndFreezingKillsYou() {
        val seed = 3
        val game = Game(seed)
        repeat(100) { game.update(16.0) }
        // Round 1 promises a trap.
        while (game.round < 1) {
            if (game.phase == Phase.Idle) game.peek(
                Solver.bestPlan(game.level, game.alive)!!.first().spot
            ); AutoPilot().act(game, 0.0); game.update(16.0)
        }
        while (game.phase != Phase.Idle) game.update(16.0)
        val trap = Solver.traps(game.level, game.alive).first()
        game.peek(trap)
        while (game.phase == Phase.Moving) game.update(16.0)
        assertEquals(Phase.Duel, game.phase)
        while (game.phase == Phase.Duel) game.update(16.0)
        assertEquals(Phase.Dead, game.phase)
        assertTrue(game.coachPlan.isNotEmpty())
    }

    @Test
    fun tappingASpotWalksThereAndStartsTheFight() {
        val game = Game(11)
        while (game.phase != Phase.Idle) game.update(16.0)
        val spot = Solver.bestPlan(game.level)!!.first().spot
        val t = game.level.spots[spot].tile
        game.tap(t.cx + 0.3, t.cy - 0.2)
        assertEquals(Phase.Moving, game.phase)
        while (game.phase == Phase.Moving) game.update(16.0)
        assertEquals(Phase.Duel, game.phase)
        assertEquals(t.cx, game.px)
        val target = game.duel.first()
        val e = game.level.enemies[target.enemy].tile
        game.tap(e.cx, e.cy)
        assertTrue(target.down)
    }

    @Test
    fun printFingerprints() {
        for (round in 0..2) println("FP $round ${Generator.level(20261206, round).fingerprint().hashCode()}")
        for (round in 0..9) {
            Generator.attempts = 0
            for (seed in 1..40) Generator.level(seed, round)
            println("ATTEMPTS round $round: ${Generator.attempts / 40} per level")
        }
    }
}
