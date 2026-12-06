package isolate

/** One peek in a plan: the spot, which enemies it takes, and how many of them are aiming at you. */
data class Step(val spot: Int, val kills: Int, val threats: Int)

object Solver {
    /** Most threats a peek may face and still count as a fair fight. */
    const val SAFE_THREATS = 1

    /** What peeking [spot] does when the enemies in [alive] are still up. */
    fun step(level: Level, alive: Int, spot: Int): Step =
        Step(spot, level.targets[spot] and alive, (level.threats[spot] and alive).bits())

    /**
     * The best order of peeks that clears every enemy in [alive] without ever facing two guns at
     * once: fewest enemies aiming at you, then fewest peeks. Null when no such order exists.
     */
    fun bestPlan(level: Level, alive: Int = level.allEnemies): List<Step>? {
        val size = 1 shl level.enemies.size
        val cost = IntArray(size) { Int.MAX_VALUE }
        val prev = arrayOfNulls<Pair<Int, Step>>(size)
        val done = BooleanArray(size)
        cost[alive] = 0
        while (true) {
            var current = -1
            for (m in 0 until size) if (!done[m] && cost[m] != Int.MAX_VALUE && (current < 0 || cost[m] < cost[current])) current =
                m
            if (current < 0) return null
            if (current == 0) break
            done[current] = true
            for (s in level.spots.indices) {
                val step = step(level, current, s)
                if (step.kills == 0 || step.threats > SAFE_THREATS) continue
                val next = current and step.kills.inv()
                val c = cost[current] + step.threats * 10 + 1
                if (c < cost[next]) {
                    cost[next] = c
                    prev[next] = current to step
                }
            }
        }
        val plan = ArrayList<Step>()
        var m = 0
        while (m != alive) {
            val (from, step) = prev[m]!!
            plan.add(0, step)
            m = from
        }
        return plan
    }

    /** Spots that would put you in a crossfire right now. */
    fun traps(level: Level, alive: Int): List<Int> =
        level.spots.indices.filter { (level.threats[it] and alive).bits() > SAFE_THREATS }
}
