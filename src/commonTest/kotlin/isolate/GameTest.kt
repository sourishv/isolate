package isolate

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class GameTest {
    private val seeds = (1..40).toList()

    @Test
    fun levelsAreDeterministic() {
        for (seed in seeds.take(5)) for (round in 0..6) {
            assertEquals(Generator.build(seed, round).fingerprint(), Generator.build(seed, round).fingerprint())
        }
    }

    @Test
    fun cachedLevelsAreTheBuiltOnes() {
        for (round in 0..9) {
            val first = Generator.level(99, round)
            assertEquals(Generator.build(99, round).fingerprint(), first.fingerprint())
            assertTrue(Generator.level(99, round) === first, "round $round is built once")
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
    fun preparingALevelBitByBitGivesTheSameLevel() {
        for (round in 3..6) {
            var calls = 0
            while (!Generator.ready(4242, round)) {
                Generator.prepare(4242, round, 3); calls++
            }
            assertTrue(calls > 1, "round $round was built in one call")
            assertEquals(Generator.build(4242, round).fingerprint(), Generator.level(4242, round).fingerprint())
        }
    }

    @Test
    fun youStartUnseenAndReachEverySpotWithoutCrossingACone() {
        for (seed in seeds) for (round in 0..9) {
            val level = Generator.level(seed, round)
            fun watched(x: Double, y: Double) = level.enemies.any { level.sees(it, x, y) }
            assertTrue(!watched(level.spawn.cx, level.spawn.cy), "seed $seed round $round: spawn is in a cone")
            for (spot in level.spots) {
                val route = Paths.route(level, level.allEnemies, level.spawn.cx, level.spawn.cy, spot.tile)
                assertEquals(spot.tile.cx to spot.tile.cy, route.last())
                for ((x, y) in route.dropLast(1)) assertTrue(
                    !watched(x, y),
                    "seed $seed round $round: route to ${spot.label}"
                )
            }
        }
    }

    @Test
    fun anEnemyLookingAwayNeverShootsYou() {
        var checked = 0
        for (seed in seeds) {
            val level = Generator.level(seed, 2)
            val free = level.spots.indices.firstOrNull { level.threats[it] == 0 && level.targets[it] != 0 } ?: continue
            val game = Game(seed, timed = false)
            while (game.round < 2) {
                AutoPilot().act(game, 0.0); game.update(16.0)
                if (game.phase == Phase.Duel) for (t in game.duel) game.level.enemies[t.enemy].tile.let {
                    game.tap(
                        it.cx,
                        it.cy
                    )
                }
            }
            while (game.phase != Phase.Idle) game.update(16.0)
            game.peek(free)
            while (game.phase == Phase.Moving) game.update(16.0)
            assertEquals(Phase.Duel, game.phase)
            assertTrue(game.duel.none { it.threat })
            repeat(600) { game.update(16.0) } // ten seconds of doing nothing
            assertEquals(Phase.Duel, game.phase, "seed $seed: a free kill shot back")
            for (t in game.duel) game.level.enemies[t.enemy].tile.let { game.tap(it.cx, it.cy) }
            assertTrue(game.phase == Phase.Idle || game.phase == Phase.Cleared)
            checked++
        }
        assertTrue(checked >= 5, "only $checked levels had a free spot")
    }

    @Test
    fun theFirstFightWaitsForTheFirstShot() {
        var checked = 0
        for (seed in seeds) {
            val game = Game(seed)
            while (game.phase != Phase.Idle) game.update(16.0)
            val spot = game.level.spots.indices.firstOrNull { (game.level.threats[it]).bits() == 1 } ?: continue
            game.peek(spot)
            while (game.phase == Phase.Moving) game.update(16.0)
            repeat(400) { game.update(16.0) }
            assertEquals(Phase.Duel, game.phase, "seed $seed")
            val t = game.duel.first { it.threat }
            game.level.enemies[t.enemy].tile.let { game.tap(it.cx, it.cy) }
            checked++
        }
        assertTrue(checked >= 5)
    }

    @Test
    fun aSiteThatIsNotReadyYetHoldsTheBannerAndStopsTheClock() {
        val seed = 77
        val game = Game(seed)
        val pilot = AutoPilot()
        while (game.phase != Phase.Cleared && game.phase != Phase.Dead) {
            pilot.act(game, 16.0); game.update(16.0)
        }
        repeat(70) { game.update(16.0) }
        // The player taps on before the search for the next site has finished.
        Generator.forget(seed, 1)
        game.tap(0.0, 0.0)
        assertTrue(game.waitingForSite)
        assertEquals(0, game.round)
        val clock = game.clockMs
        var frames = 0
        while (game.round == 0) {
            game.update(16.0); frames++
            assertTrue(frames < 10_000, "the next site never arrived")
        }
        assertFalse(game.waitingForSite)
        assertEquals(Phase.Ready, game.phase)
        assertEquals(clock, game.clockMs, "the clock ran while the player waited for the site")
        assertEquals(Generator.build(seed, 1).fingerprint(), game.level.fingerprint())
    }

    @Test
    fun aCrossfireDeathSaysSo() {
        val game = Game(3)
        while (game.round < 1) {
            AutoPilot().act(game, 0.0); game.update(16.0)
            if (game.phase == Phase.Duel) for (t in game.duel) game.level.enemies[t.enemy].tile.let {
                game.tap(
                    it.cx,
                    it.cy
                )
            }
        }
        while (game.phase != Phase.Idle) game.update(16.0)
        game.peek(Solver.traps(game.level, game.alive).first())
        while (game.phase != Phase.Dead) game.update(16.0)
        assertTrue(game.diedInCrossfire)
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
            for (seed in 1..40) Generator.build(seed, round)
            println("ATTEMPTS round $round: ${Generator.attempts / 40} per level")
        }
    }
}
