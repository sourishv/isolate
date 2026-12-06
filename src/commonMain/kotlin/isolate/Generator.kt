package isolate

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max
import kotlin.time.TimeSource

/** How hard a round is. Grows with the round number. */
data class Difficulty(
    val enemies: Int,
    val spots: Int,
    val needsTrap: Boolean,
    /** Time to shoot an enemy that is aiming at you, in milliseconds. Enemies looking elsewhere never shoot. */
    val threatWindowMs: Int,
) {
    companion object {
        fun forRound(round: Int): Difficulty = when (round) {
            0 -> Difficulty(2, 3, needsTrap = false, threatWindowMs = 1500)
            1 -> Difficulty(2, 3, needsTrap = true, threatWindowMs = 1400)
            2, 3 -> Difficulty(3, 4, needsTrap = true, threatWindowMs = 1300 - 60 * (round - 2))
            4, 5 -> Difficulty(4, 5, needsTrap = true, threatWindowMs = 1150 - 50 * (round - 4))
            else -> Difficulty(4, 5 + (round % 2), needsTrap = true, threatWindowMs = max(700, 1050 - 40 * (round - 6)))
        }
    }
}

object Generator {
    const val WIDTH = 20
    const val HEIGHT = 12

    /** Attempts made so far (for tuning). */
    var attempts = 0

    /** Levels built recently. At a booth everyone plays the same sites each day, so only the day's first game builds them. */
    private val cache = LinkedHashMap<Long, Level>()
    private const val CACHE_SIZE = 32

    /** Searches in progress: the next round is searched a few attempts per frame while the current one is played. */
    private class Search(seed: Int, round: Int) {
        val rng = Rng(seed * 31 + round * 7919 + 17)
        val difficulty = Difficulty.forRound(round)
        var tries = 0
    }

    private val searches = LinkedHashMap<Long, Search>()

    private fun key(seed: Int, round: Int) = seed.toLong() shl 32 or (round.toLong() and 0xFFFFFFFFL)

    /** The level for [round] of the run started from [seed]. Everyone with the same seed plays the same levels. */
    fun level(seed: Int, round: Int): Level {
        cache[key(seed, round)]?.let { return it }
        return advance(seed, round, Int.MAX_VALUE) ?: error("no level for seed $seed round $round")
    }

    /**
     * Makes up to [attempts] more attempts at the level for [round], keeping the search's place, so a level can be
     * prepared a little at a time without a long frame. Same result as building it in one go.
     */
    fun prepare(seed: Int, round: Int, attempts: Int) {
        if (cache[key(seed, round)] == null) advance(seed, round, attempts)
    }

    /**
     * Searches for the level for [round] for about [budgetMs] milliseconds (at least one attempt), keeping the search's
     * place. An attempt's cost varies, so a time budget keeps every frame smooth on fast and slow machines alike.
     */
    fun prepareFor(seed: Int, round: Int, budgetMs: Double) {
        if (ready(seed, round)) return
        val start = TimeSource.Monotonic.markNow()
        do {
            if (advance(seed, round, 1) != null) return
            if (searches[key(seed, round)] == null) return
        } while (start.elapsedNow().inWholeMicroseconds < budgetMs * 1000)
    }

    /** Drops a built or half-searched level, as if it had never been asked for (for tests). */
    internal fun forget(seed: Int, round: Int) {
        cache.remove(key(seed, round)); searches.remove(key(seed, round))
    }

    /** True once the level for [round] is built. */
    fun ready(seed: Int, round: Int) = cache[key(seed, round)] != null

    private fun advance(seed: Int, round: Int, attempts: Int): Level? {
        val k = key(seed, round)
        val search = searches.getOrPut(k) {
            if (searches.size >= 8) searches.remove(searches.keys.first())
            Search(seed, round)
        }
        var made = 0
        while (made < attempts && search.tries < MAX_TRIES) {
            made++; search.tries++; this.attempts++
            val level = attempt(search.rng, search.difficulty) ?: continue
            searches.remove(k)
            if (cache.size >= CACHE_SIZE) cache.remove(cache.keys.first())
            cache[k] = level
            return level
        }
        if (search.tries >= MAX_TRIES) searches.remove(k)
        return null
    }

    /** Builds the level from scratch, ignoring the cache (for tests). */
    fun build(seed: Int, round: Int): Level {
        val difficulty = Difficulty.forRound(round)
        val rng = Rng(seed * 31 + round * 7919 + 17)
        repeat(MAX_TRIES) {
            attempts++
            attempt(rng, difficulty)?.let { return it }
        }
        error("no level for seed $seed round $round")
    }

    private const val MAX_TRIES = 20000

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

        // Enemies hold angles towards the side the player comes from.
        val posts = ArrayList<Tile>()
        repeat(200) {
            if (posts.size == d.enemies) return@repeat
            val t = Tile(rng.range(10, WIDTH - 2), rng.range(1, HEIGHT - 2))
            if (free(t) && posts.all { far(it, t, 2) }) posts.add(t)
        }
        if (posts.size < d.enemies) return null
        val view = Level(WIDTH, HEIGHT, walls, spawn, emptyList(), emptyList())
        val half = DoubleArray(d.enemies) { 0.34 + rng.nextDouble() * 0.12 }
        val facing = DoubleArray(d.enemies)
        val fixed = BooleanArray(d.enemies)
        fun aim(i: Int, x: Double, y: Double, slack: Double) {
            facing[i] = atan2(y - posts[i].cy, x - posts[i].cx) + (rng.nextDouble() * 2 - 1) * slack
        }
        if (d.needsTrap) {
            // Two enemies cover one shared tile, so the site has a crossfire to avoid.
            repeat(40) {
                if (fixed.any { it }) return@repeat
                val t = Tile(rng.range(3, 11), rng.range(1, HEIGHT - 2))
                if (!free(t) || !far(t, spawn, 2)) return@repeat
                val seers = posts.indices.filter {
                    far(posts[it], t, 3) && view.lineOfSight(
                        posts[it].cx,
                        posts[it].cy,
                        t.cx,
                        t.cy
                    )
                }
                if (seers.size < 2) return@repeat
                val a = rng.pick(seers)
                val b = rng.pick(seers - a)
                for (i in listOf(a, b)) {
                    aim(i, t.cx, t.cy, half[i] - 0.3); fixed[i] = true
                }
            }
            if (fixed.none { it }) return null
        }
        for (i in posts.indices) if (!fixed[i]) aim(i, rng.range(2, 11) + 0.5, rng.range(1, HEIGHT - 2) + 0.5, 0.0)
        // Nobody covers the spawn: re-aim the free enemies, give up on the layout if a crossfire pair does.
        fun seesSpawn(i: Int) = view.sees(Enemy(i, posts[i], facing[i], half[i]), spawn.cx, spawn.cy)
        for (i in posts.indices) {
            var tries = 0
            while (seesSpawn(i)) {
                if (fixed[i] || ++tries > 12) return null
                aim(i, rng.range(2, 11) + 0.5, rng.range(1, HEIGHT - 2) + 0.5, 0.0)
            }
        }
        val enemies = posts.indices.map { Enemy(it, posts[it], facing[it], half[it]) }
        val probe = Level(WIDTH, HEIGHT, walls, spawn, enemies, emptyList())

        // You start out of sight, and can sneak to every spot without crossing a cone: the only fights are the peeks.
        fun watched(x: Int, y: Int) = enemies.any { probe.sees(it, x + 0.5, y + 0.5) }
        val hidden = BooleanArray(WIDTH * HEIGHT)
        val sneak = ArrayDeque(listOf(spawn))
        hidden[spawn.y * WIDTH + spawn.x] = true
        while (sneak.isNotEmpty()) {
            val t = sneak.removeFirst()
            for ((dx, dy) in NEIGHBOURS) {
                val nx = t.x + dx
                val ny = t.y + dy
                if (!wall(nx, ny) && !hidden[ny * WIDTH + nx] && !watched(nx, ny)) {
                    hidden[ny * WIDTH + nx] = true; sneak.add(Tile(nx, ny))
                }
            }
        }
        fun reachable(t: Tile) = hidden[t.y * WIDTH + t.x] ||
                NEIGHBOURS.any { (dx, dy) -> !wall(t.x + dx, t.y + dy) && hidden[(t.y + dy) * WIDTH + t.x + dx] }

        // Tiles a spot could go on, with who sees them. Tiles on the edge of a sightline are left out.
        class Candidate(val tile: Tile, val targets: Int, val threats: Int)

        val candidates = ArrayList<Candidate>()
        for (y in 1 until HEIGHT - 1) for (x in 2..12) {
            val t = Tile(x, y)
            if (!free(t) || !far(t, spawn, 2) || enemies.any { !far(it.tile, t, 3) } || !reachable(t)) continue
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
        val traps = candidates.filter { it.threats.bits() > Solver.SAFE_THREATS }
        if (d.needsTrap && traps.isEmpty()) return null
        repeat(60) {
            val chosen = ArrayList<Candidate>()
            val gap = if (d.spots >= 5) 2 else 3
            // A crossfire first when the round promises one, then the rest.
            if (d.needsTrap) traps.takeIf { it.isNotEmpty() }?.let { chosen.add(rng.pick(it)) }
            repeat(80) {
                if (chosen.size == d.spots) return@repeat
                val c = rng.pick(candidates)
                if (chosen.all { far(it.tile, c.tile, gap) }) chosen.add(c)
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
