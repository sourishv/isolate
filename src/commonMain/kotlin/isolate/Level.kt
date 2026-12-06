package isolate

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** A tile position. Its centre is (x + 0.5, y + 0.5) in tile units. */
data class Tile(val x: Int, val y: Int) {
    val cx get() = x + 0.5
    val cy get() = y + 0.5
}

/** An enemy holding an angle: it sees inside a cone of [halfAngle] radians around [facing]. */
data class Enemy(val id: Int, val tile: Tile, val facing: Double, val halfAngle: Double)

/** A place the player can peek from, labelled A, B, C... */
data class Spot(val id: Int, val tile: Tile) {
    val label get() = ('A' + id).toString()
}

class Level(
    val width: Int,
    val height: Int,
    private val walls: BooleanArray,
    val spawn: Tile,
    val enemies: List<Enemy>,
    val spots: List<Spot>,
) {
    fun isWall(x: Int, y: Int): Boolean = x < 0 || y < 0 || x >= width || y >= height || walls[y * width + x]

    /** Bit mask of enemies that can see (and be seen from) each spot. */
    val targets: IntArray = IntArray(spots.size) { s ->
        enemies.fold(0) { mask, e ->
            if (lineOfSight(
                    e.tile.cx,
                    e.tile.cy,
                    spots[s].tile.cx,
                    spots[s].tile.cy
                )
            ) mask or (1 shl e.id) else mask
        }
    }

    /** Bit mask of enemies that are aiming at each spot: in sight and inside their cone. */
    val threats: IntArray = IntArray(spots.size) { s ->
        enemies.fold(0) { mask, e -> if (sees(e, spots[s].tile.cx, spots[s].tile.cy)) mask or (1 shl e.id) else mask }
    }

    val allEnemies: Int get() = (1 shl enemies.size) - 1

    fun sees(e: Enemy, x: Double, y: Double): Boolean =
        inCone(e, x, y) && lineOfSight(e.tile.cx, e.tile.cy, x, y)

    fun inCone(e: Enemy, x: Double, y: Double): Boolean =
        abs(angleDiff(atan2(y - e.tile.cy, x - e.tile.cx), e.facing)) <= e.halfAngle

    /**
     * True when the straight line between two points crosses no wall tile. Symmetric. It walks the tiles the line
     * passes through, one boundary at a time, so it is exact and costs about two checks per tile of distance. A line
     * through the exact corner of two diagonal walls is blocked; grazing the corner of a single wall is not.
     */
    fun lineOfSight(ax: Double, ay: Double, bx: Double, by: Double): Boolean {
        val swap = ax > bx || (ax == bx && ay > by)
        val x0 = if (swap) bx else ax
        val y0 = if (swap) by else ay
        val x1 = if (swap) ax else bx
        val y1 = if (swap) ay else by
        var tx = floorInt(x0)
        var ty = floorInt(y0)
        val ex = floorInt(x1)
        val ey = floorInt(y1)
        if (isWall(tx, ty) || isWall(ex, ey)) return false
        val dx = x1 - x0
        val dy = y1 - y0
        val stepY = if (dy > 0) 1 else -1
        val inf = Double.POSITIVE_INFINITY
        // Distance along the line, as a fraction of it, to the next vertical and horizontal tile boundary.
        var nextX = if (dx > 0) (tx + 1 - x0) / dx else inf
        var nextY = if (dy > 0) (ty + 1 - y0) / dy else if (dy < 0) (y0 - ty) / -dy else inf
        val stepX = if (dx > 0) 1 / dx else inf
        val stepYt = if (dy != 0.0) 1 / abs(dy) else inf
        var guard = abs(ex - tx) + abs(ey - ty) + 2
        while ((tx != ex || ty != ey) && guard-- > 0) {
            if (nextX < nextY) {
                if (nextX > 1) break
                tx++; nextX += stepX
            } else if (nextY < nextX) {
                if (nextY > 1) break
                ty += stepY; nextY += stepYt
            } else {
                if (nextX > 1) break
                if (isWall(tx + 1, ty) && isWall(tx, ty + stepY)) return false
                tx++; ty += stepY; nextX += stepX; nextY += stepYt
            }
            if (isWall(tx, ty)) return false
        }
        return true
    }

    /** Distance a ray travels from (x, y) at [angle] before it hits a wall. */
    fun rayLength(x: Double, y: Double, angle: Double, max: Double = 40.0): Double {
        val dx = cos(angle)
        val dy = sin(angle)
        var d = 0.0
        while (d < max) {
            if (isWall(floorInt(x + dx * d), floorInt(y + dy * d))) return d
            d += 0.04
        }
        return max
    }

    /** A short text that is identical for identical levels (for cross-platform checks). */
    fun fingerprint(): String = buildString {
        append(spawn.x).append(',').append(spawn.y).append('|')
        for (y in 0 until height) for (x in 0 until width) append(if (isWall(x, y)) '#' else '.')
        enemies.forEach {
            append("|e").append(it.tile.x).append(',').append(it.tile.y).append(',').append((it.facing * 100).toInt())
        }
        spots.forEach { append("|s").append(it.tile.x).append(',').append(it.tile.y) }
    }

    companion object {
        fun floorInt(v: Double): Int = if (v >= 0) v.toInt() else v.toInt() - 1
    }
}

/** Signed difference a - b, wrapped to (-PI, PI]. */
fun angleDiff(a: Double, b: Double): Double {
    var d = (a - b) % (2 * PI)
    if (d > PI) d -= 2 * PI
    if (d <= -PI) d += 2 * PI
    return d
}

fun Int.bits(): Int = countOneBits()
