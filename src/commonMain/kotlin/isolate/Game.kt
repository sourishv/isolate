package isolate

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

enum class Phase { Ready, Idle, Moving, Duel, Cleared, Dead, Over }

sealed class Event {
    data class Peek(val spot: Int, val targets: Int, val threats: Int) : Event()
    data class Hit(val enemy: Int, val reactionMs: Int, val points: Int) : Event()
    data object Whiff : Event()
    data object Empty : Event()

    /** Shot by [by]; [crossfire] when two or more enemies were aiming at the spot. */
    data class Died(val by: Int, val crossfire: Boolean) : Event()
    data class Clutch(val points: Int) : Event()
    data class Cleared(val points: Int, val cleanRead: Boolean) : Event()
    data class Tick(val secondsLeft: Int) : Event()
    data object Over : Event()
}

/**
 * An enemy in sight during a peek. A [threat] is aiming at you: shoot it before [windowMs] runs out or it shoots you.
 * Any other enemy in sight is looking elsewhere: a free kill that never shoots back.
 */
class DuelTarget(val enemy: Int, val threat: Boolean, val windowMs: Int) {
    var leftMs = windowMs.toDouble()
    var down = false
}

data class RoundResult(val round: Int, val cleared: Boolean, val peeks: Int, val crossfires: Int, val ms: Int)

/**
 * One run of the game. Pure logic: the browser feeds it time and taps, and draws what it holds.
 * Coordinates are in tiles.
 */
class Game(val seed: Int, sessionMs: Int = 75_000, val timed: Boolean = true) {
    var round = 0; private set
    var level: Level = Generator.level(seed, 0); private set
    var difficulty = Difficulty.forRound(0); private set
    var alive = level.allEnemies; private set
    var phase = Phase.Ready; private set
    var phaseMs = 0.0; private set
    var clockMs = sessionMs.toDouble(); private set
    var score = 0; private set
    var streak = 0; private set
    var px = level.spawn.cx; private set
    var py = level.spawn.cy; private set
    var standingAt: Int? = null; private set
    var duel: List<DuelTarget> = emptyList(); private set
    var killedBy: Int? = null; private set

    /** True when the last death came from standing where two or more enemies were aiming. */
    var diedInCrossfire = false; private set

    /** True while the next site is still being searched after this one ended: the clock waits too. */
    var waitingForSite = false; private set

    /** Time since the current peek's fight started. */
    var duelMs = 0.0; private set

    /**
     * The very first fight of a run waits for the player's first shot, so nobody dies before learning that they have to
     * tap the enemy. After that, rings close for real.
     */
    val firstFight get() = phase == Phase.Duel && round == 0 && kills == 0

    /** The spots peeked this round, in order. */
    val peeked = ArrayList<Int>()

    /** The order a coach would have played this round, shown after it ends. */
    var coachPlan: List<Step> = emptyList(); private set
    val results = ArrayList<RoundResult>()
    val reactions = ArrayList<Int>()
    var kills = 0; private set
    var clutches = 0; private set

    private var path: List<Pair<Double, Double>> = emptyList()
    private var pathIndex = 0
    private var movingTo = -1
    private var roundMs = 0.0
    private var roundPeeks = 0
    private var roundCrossfires = 0
    private var lastTick = -1
    private val events = ArrayList<Event>()

    fun drainEvents(): List<Event> = ArrayList(events).also { events.clear() }

    val secondsLeft get() = max(0, ((clockMs + 999) / 1000).toInt())

    fun update(dtMs: Double) {
        phaseMs += dtMs
        if (phase == Phase.Over) return
        if (phase != Phase.Cleared && phase != Phase.Dead) roundMs += dtMs
        if (timed && !waitingForSite) {
            clockMs -= dtMs
            val s = secondsLeft
            if (s != lastTick && s <= 10) {
                lastTick = s; events.add(Event.Tick(s))
            }
            if (clockMs <= 0 && phase != Phase.Duel) {
                end(); return
            }
        }
        // Get the next two sites ready a little at a time while this one is played (a few milliseconds a frame).
        if (!Generator.ready(seed, round + 1)) {
            Generator.prepareFor(seed, round + 1, if (waitingForSite) WAIT_MS else PREPARE_MS)
        } else Generator.prepareFor(seed, round + 2, PREPARE_MS)
        when (phase) {
            Phase.Ready -> if (phaseMs >= READY_MS) go(Phase.Idle)
            Phase.Moving -> move(dtMs)
            Phase.Duel -> {
                duelMs += dtMs
                if (!firstFight) for (t in duel) if (!t.down && t.threat) t.leftMs -= dtMs
                duel.firstOrNull { !it.down && it.threat && it.leftMs <= 0 }?.let { die(it.enemy) }
            }

            Phase.Cleared -> if (phaseMs >= CLEARED_MS || waitingForSite) nextRound()
            Phase.Dead -> if (phaseMs >= DEAD_MS || waitingForSite) nextRound()
            else -> Unit
        }
        if (timed && clockMs <= 0 && phase != Phase.Duel) end()
    }

    /** A tap or click at (x, y) in tile units. */
    fun tap(x: Double, y: Double) {
        when (phase) {
            Phase.Idle -> spotAt(x, y)?.let { peek(it) }
            Phase.Duel -> {
                val hit = duel.filter { !it.down }.minByOrNull { dist(level.enemies[it.enemy].tile, x, y) }
                if (hit != null && dist(level.enemies[hit.enemy].tile, x, y) <= HIT_RADIUS) shoot(hit) else events.add(
                    Event.Whiff
                )
            }

            Phase.Cleared -> if (phaseMs > 400) nextRound()
            Phase.Dead -> if (phaseMs > 900) nextRound()
            else -> Unit
        }
    }

    fun peek(spot: Int) {
        if (phase != Phase.Idle) return
        movingTo = spot
        path = Paths.route(level, alive, px, py, level.spots[spot].tile)
        pathIndex = 0
        standingAt = null
        go(Phase.Moving)
    }

    fun spotAt(x: Double, y: Double): Int? =
        level.spots.minByOrNull { dist(it.tile, x, y) }?.takeIf { dist(it.tile, x, y) <= SPOT_RADIUS }?.id

    private fun move(dtMs: Double) {
        var budget = SPEED * dtMs / 1000
        while (budget > 0 && pathIndex < path.size) {
            val (tx, ty) = path[pathIndex]
            val d = hypot(tx - px, ty - py)
            if (d <= budget) {
                px = tx; py = ty; budget -= d; pathIndex++
            } else {
                px += (tx - px) / d * budget; py += (ty - py) / d * budget; budget = 0.0
            }
        }
        if (pathIndex >= path.size) arrive(movingTo)
    }

    private fun arrive(spot: Int) {
        standingAt = spot
        roundPeeks++
        peeked.add(spot)
        val step = Solver.step(level, alive, spot)
        events.add(Event.Peek(spot, step.kills, step.threats))
        if (step.kills == 0) {
            events.add(Event.Empty); go(Phase.Idle); return
        }
        if (step.threats > Solver.SAFE_THREATS) roundCrossfires++
        val squeeze = if (step.threats > Solver.SAFE_THREATS) 0.6 else 1.0
        duel = level.enemies.filter { step.kills and (1 shl it.id) != 0 }.map {
            val threat = level.threats[spot] and (1 shl it.id) != 0
            DuelTarget(it.id, threat, if (threat) (difficulty.threatWindowMs * squeeze).toInt() else 0)
        }
        duelMs = 0.0
        go(Phase.Duel)
    }

    private fun shoot(t: DuelTarget) {
        t.down = true
        val reaction = duelMs.toInt()
        if (t.threat) reactions.add(reaction)
        kills++
        val points = if (t.threat) 100 + (t.leftMs / 10).toInt() else 50 + max(0, (1500 - reaction) / 30)
        score += points
        events.add(Event.Hit(t.enemy, reaction, points))
        if (duel.all { it.down }) {
            val threats = duel.count { it.threat }
            if (threats > Solver.SAFE_THREATS) {
                clutches++; score += CLUTCH_BONUS; events.add(Event.Clutch(CLUTCH_BONUS))
            }
            duel.forEach { alive = alive and (1 shl it.enemy).inv() }
            duel = emptyList()
            if (alive == 0) clear() else go(Phase.Idle)
        }
    }

    private fun clear() {
        streak++
        val clean = roundCrossfires == 0
        val base = 300 + (if (clean) 200 else 0)
        val points = base * (4 + min(streak - 1, 4)) / 4
        score += points
        events.add(Event.Cleared(points, clean))
        record(true)
        coachPlan = Solver.bestPlan(level) ?: emptyList()
        go(Phase.Cleared)
    }

    private fun die(by: Int) {
        killedBy = by
        diedInCrossfire = duel.count { it.threat } > Solver.SAFE_THREATS
        streak = 0
        duel = emptyList()
        events.add(Event.Died(by, diedInCrossfire))
        record(false)
        coachPlan = Solver.bestPlan(level) ?: emptyList()
        go(Phase.Dead)
    }

    private fun record(cleared: Boolean) {
        results.add(RoundResult(round, cleared, roundPeeks, roundCrossfires, roundMs.toInt()))
    }

    private fun nextRound() {
        if (timed && clockMs <= 0) {
            end(); return
        }
        // A site that is hard to find may not be ready yet: hold the banner, with the clock stopped, until it is.
        waitingForSite = !Generator.ready(seed, round + 1)
        if (waitingForSite) return
        round++
        difficulty = Difficulty.forRound(round)
        level = Generator.level(seed, round)
        alive = level.allEnemies
        px = level.spawn.cx; py = level.spawn.cy
        standingAt = null
        killedBy = null
        diedInCrossfire = false
        peeked.clear()
        roundMs = 0.0; roundPeeks = 0; roundCrossfires = 0
        go(Phase.Ready)
    }

    private fun end() {
        if (phase == Phase.Over) return
        duel = emptyList()
        go(Phase.Over)
        events.add(Event.Over)
    }

    private fun go(p: Phase) {
        phase = p; phaseMs = 0.0
    }

    private fun dist(t: Tile, x: Double, y: Double) = hypot(t.cx - x, t.cy - y)

    companion object {
        const val READY_MS = 900.0
        const val CLEARED_MS = 1600.0
        const val DEAD_MS = 3200.0
        const val SPEED = 16.0
        const val HIT_RADIUS = 0.95
        const val SPOT_RADIUS = 0.9
        const val CLUTCH_BONUS = 250

        /** Milliseconds per frame spent searching for the next sites while one is played. */
        const val PREPARE_MS = 4.0

        /** Milliseconds per frame spent searching while the player waits for the next site. */
        const val WAIT_MS = 12.0
    }
}
