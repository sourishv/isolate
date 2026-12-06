package isolate

object Paths {
    /**
     * A walking route from (x, y) to [goal] through open tiles that no enemy in [alive] is aiming at, so the only
     * fight is the peek at the goal. The generator guarantees such a route; if a level ever lacked one, the route
     * would cross as few watched tiles as it can. Returns tile centres, ending at the goal.
     */
    fun route(level: Level, alive: Int, x: Double, y: Double, goal: Tile): List<Pair<Double, Double>> {
        val w = level.width
        val start = Tile(Level.floorInt(x), Level.floorInt(y))
        val watched = BooleanArray(w * level.height)
        for (ty in 0 until level.height) for (tx in 0 until w) {
            if (level.isWall(tx, ty)) continue
            watched[ty * w + tx] =
                level.enemies.any { alive and (1 shl it.id) != 0 && level.sees(it, tx + 0.5, ty + 0.5) }
        }
        val cost = IntArray(w * level.height) { Int.MAX_VALUE }
        val prev = IntArray(w * level.height) { -1 }
        val open = ArrayList<Int>()
        val s = start.y * w + start.x
        cost[s] = 0
        open.add(s)
        while (open.isNotEmpty()) {
            val i = open.indices.minBy { cost[open[it]] }
            val cur = open.removeAt(i)
            if (cur == goal.y * w + goal.x) break
            val cx = cur % w
            val cy = cur / w
            for ((dx, dy) in Generator.NEIGHBOURS) {
                val nx = cx + dx
                val ny = cy + dy
                if (level.isWall(nx, ny)) continue
                val n = ny * w + nx
                val c = cost[cur] + 1 + if (watched[n] && n != goal.y * w + goal.x) 1000 else 0
                if (c < cost[n]) {
                    cost[n] = c; prev[n] = cur; if (n !in open) open.add(n)
                }
            }
        }
        val tiles = ArrayList<Pair<Double, Double>>()
        var cur = goal.y * w + goal.x
        if (prev[cur] == -1 && cur != s) return listOf(goal.cx to goal.cy)
        while (cur != s && cur != -1) {
            tiles.add(0, (cur % w + 0.5) to (cur / w + 0.5)); cur = prev[cur]
        }
        return tiles
    }
}

/** Plays the game the way a coach would: the best plan, with human-ish reactions. Used by attract mode and tests. */
class AutoPilot(private val reactionMs: Int = 330, private val gapMs: Int = 170) {
    private var waitMs = 0.0

    fun act(game: Game, dtMs: Double) {
        waitMs -= dtMs
        if (waitMs > 0) return
        when (game.phase) {
            Phase.Idle -> {
                val plan = Solver.bestPlan(game.level, game.alive) ?: return
                game.peek(plan.first().spot)
                waitMs = 250.0
            }

            Phase.Duel -> {
                if (game.duelMs < reactionMs) return
                // The enemies aiming at you first, the one whose ring closes soonest first; free kills after.
                val target = game.duel.filter { !it.down }
                    .minWithOrNull(compareBy({ !it.threat }, { it.leftMs })) ?: return
                val e = game.level.enemies[target.enemy].tile
                game.tap(e.cx, e.cy)
                waitMs = gapMs.toDouble()
            }

            else -> Unit
        }
    }
}
