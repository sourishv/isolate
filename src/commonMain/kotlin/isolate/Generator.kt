package isolate

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max

/** How hard a round is. Grows with the round number. */
data class Difficulty(
    val enemies: Int,
    val spots: Int,
    val needsTrap: Boolean,
    /** Time to shoot an enemy that is aiming at you, in milliseconds. */
    val threatWindowMs: Int,
    /** Time to shoot an enemy that is looking elsewhere, in milliseconds. */
    val freeWindowMs: Int = 1700,
) {
    companion object {
        fun forRound(round: Int): Difficulty = when (round) {
            0 -> Difficulty(2, 3, needsTrap = false, threatWindowMs = 1100)
            1 -> Difficulty(2, 3, needsTrap = true, threatWindowMs = 1000)
            2, 3 -> Difficulty(3, 4, needsTrap = true, threatWindowMs = 950 - 40 * (round - 2))
            4, 5 -> Difficulty(4, 5, needsTrap = true, threatWindowMs = 860 - 40 * (round - 4))
            else -> Difficulty(4, 5 + (round % 2), needsTrap = true, threatWindowMs = max(540, 780 - 30 * (round - 6)))
        }
    }
}

object Generator {
    const val WIDTH = 20
    const val HEIGHT = 12

    /** Attempts made so far (for tuning). */
    var attempts = 0

    /** The level for [round] of the run started from [seed]. Everyone with the same seed plays the same levels. */
    fun level(seed: Int, round: Int): Level {
        val difficulty = Difficulty.forRound(round)
        val rng = Rng(seed * 31 + round * 7919 + 17)
        repeat(20000) {
            attempts++
            attempt(rng, difficulty)?.let { return it }
        }
        error("no level for seed $seed round $round")
    }

    private fun attempt(rng: Rng, d: Difficulty): Level? {
        val walls = BooleanArray(WIDTH * HEIGHT)
        fun set(x: Int, y: Int) {
            if (x in 0 until WIDTH && y in 0 until HEIGHT) walls[y * WIDTH + x] = true
        }

        fun wall(x: Int, y: Int) = x !in 0 until WIDTH || y !in 0 until HEIGHT || walls[y * WIDTH + x]
        for (x in 0 until WIDTH) {
            set(x, 0); set(x, HEIGHT - 1)
        }
        for (y in 0 until HEIGHT) {
            set(0, y); set(WIDTH - 1, y)
        }

        // One or two long walls with a doorway, so the site has lanes.
        repeat(rng.range(1, 2)) {
            if (rng.below(2) == 0) {
                val x = rng.range(6, 14)
                val gap = rng.range(2, HEIGHT - 5)
                for (y in 1 until HEIGHT - 1) if (y !in gap..gap + 2 && rng.below(10) > 0) set(x, y)
            } else {
                val y = rng.range(3, HEIGHT - 4)
                val gap = rng.range(3, WIDTH - 7)
                val from = rng.range(3, 8)
                val to = rng.range(12, WIDTH - 2)
                for (x in from..to) if (x !in gap..gap + 2) set(x, y)
            }
        }
        // Boxes and pillars.
        repeat(rng.range(6, 10)) {
            val w = rng.range(1, 2)
            val h = if (w == 1) rng.range(1, 3) else rng.range(1, 2)
            val x = rng.range(3, WIDTH - 2 - w)
            val y = rng.range(1, HEIGHT - 1 - h)
            for (dx in 0 until w) for (dy in 0 until h) set(x + dx, y + dy)
        }

        val spawnCandidates = (1 until HEIGHT - 1).map { Tile(1, it) }.filter { !wall(it.x, it.y) }
        if (spawnCandidates.isEmpty()) return null
        val spawn = rng.pick(spawnCandidates)

        // Fill pockets the player can't walk to.
        val reach = BooleanArray(WIDTH * HEIGHT)
        val queue = ArrayDeque(listOf(spawn))
        reach[spawn.y * WIDTH + spawn.x] = true
        while (queue.isNotEmpty()) {
            val t = queue.removeFirst()
            for ((dx, dy) in NEIGHBOURS) {
                val nx = t.x + dx
                val ny = t.y + dy
                if (!wall(nx, ny) && !reach[ny * WIDTH + nx]) {
                    reach[ny * WIDTH + nx] = true; queue.add(Tile(nx, ny))
                }
            }
        }
        var floor = 0
        for (i in walls.indices) if (!walls[i]) {
            if (reach[i]) floor++ else walls[i] = true
        }
        if (floor < WIDTH * HEIGHT / 2) return null

        fun free(t: Tile) = !wall(t.x, t.y)
        fun far(a: Tile, b: Tile, d: Int) = max(abs(a.x - b.x), abs(a.y - b.y)) >= d

        val enemies = ArrayList<Enemy>()
        repeat(200) {
            if (enemies.size == d.enemies) return@repeat
            val t = Tile(rng.range(10, WIDTH - 2), rng.range(1, HEIGHT - 2))
            if (free(t) && enemies.all { far(it.tile, t, 2) }) {
                // Hold an angle towards the side the player comes from.
                val aim = Tile(rng.range(2, 11), rng.range(1, HEIGHT - 2))
                val facing = atan2(aim.cy - t.cy, aim.cx - t.cx)
                enemies.add(Enemy(enemies.size, t, facing, 0.52 + rng.nextDouble() * 0.2))
            }
        }
        if (enemies.size < d.enemies) return null
        val probe = Level(WIDTH, HEIGHT, walls, spawn, enemies, emptyList())

        // Tiles a spot could go on, with who sees them. Tiles on the edge of a sightline are left out.
        class Candidate(val tile: Tile, val targets: Int, val threats: Int)

        val candidates = ArrayList<Candidate>()
        for (y in 1 until HEIGHT - 1) for (x in 3..11) {
            val t = Tile(x, y)
            if (!free(t) || !far(t, spawn, 2) || enemies.any { !far(it.tile, t, 3) }) continue
            var targets = 0
            var threats = 0
            var clear = true
            for (e in enemies) {
                when (relation(probe, e, t)) {
                    Relation.Ambiguous -> {
                        clear = false; break
                    }

                    Relation.Threat -> {
                        targets = targets or (1 shl e.id); threats = threats or (1 shl e.id)
                    }

                    Relation.Target -> targets = targets or (1 shl e.id)
                    Relation.Hidden -> Unit
                }
            }
            if (clear && targets != 0) candidates.add(Candidate(t, targets, threats))
        }
        if (candidates.size < d.spots) return null

        val all = (1 shl d.enemies) - 1
        repeat(60) {
            val chosen = ArrayList<Candidate>()
            repeat(80) {
                if (chosen.size == d.spots) return@repeat
                val c = rng.pick(candidates)
                if (chosen.all { far(it.tile, c.tile, 3) }) chosen.add(c)
            }
            if (chosen.size < d.spots) return@repeat
            if (chosen.fold(0) { a, c -> a or c.targets } != all) return@repeat
            if (chosen.any { it.targets == all && it.threats.bits() <= Solver.SAFE_THREATS }) return@repeat
            if (d.needsTrap && chosen.none { it.threats.bits() > Solver.SAFE_THREATS }) return@repeat
            chosen.sortWith(compareBy({ it.tile.y }, { it.tile.x }))
            val level = Level(WIDTH, HEIGHT, walls, spawn, enemies, chosen.mapIndexed { i, c -> Spot(i, c.tile) })
            val plan = Solver.bestPlan(level) ?: return@repeat
            if (plan.size >= 2) return level
        }
        return null
    }

    private enum class Relation { Hidden, Target, Threat, Ambiguous }

    /** How [e] relates to a spot on [t]; Ambiguous when a nudge of a few centimetres would change it. */
    private fun relation(level: Level, e: Enemy, t: Tile): Relation {
        val j = 0.22
        val nudges = listOf(j to 0.0, -j to 0.0, 0.0 to j, 0.0 to -j)
        val los = level.lineOfSight(e.tile.cx, e.tile.cy, t.cx, t.cy)
        for ((dx, dy) in nudges) {
            if (level.lineOfSight(e.tile.cx, e.tile.cy, t.cx + dx, t.cy + dy) != los) return Relation.Ambiguous
            if (level.lineOfSight(e.tile.cx + dx, e.tile.cy + dy, t.cx, t.cy) != los) return Relation.Ambiguous
        }
        if (!los) return Relation.Hidden
        val off = abs(angleDiff(atan2(t.cy - e.tile.cy, t.cx - e.tile.cx), e.facing))
        return when {
            off <= e.halfAngle - 0.2 -> Relation.Threat
            off >= e.halfAngle + 0.12 -> Relation.Target
            else -> Relation.Ambiguous
        }
    }

    val NEIGHBOURS = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)
}
