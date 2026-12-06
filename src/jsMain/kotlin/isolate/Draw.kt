package isolate

import org.w3c.dom.CanvasRenderingContext2D
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

object C {
    const val BG = "#0a1020"
    const val FLOOR = "#13203a"
    const val GRID = "rgba(120,160,220,0.07)"
    const val WALL = "#2a3c5f"
    const val WALL_TOP = "#3d5687"
    const val SKY = "#5ac8fa"
    const val WHITE = "#f2f6ff"
    const val ENEMY = "#ff5c6c"
    const val CONE = "rgba(255,92,108,0.17)"
    const val CONE_EDGE = "rgba(255,92,108,0.35)"
    const val FREE = "#ffc14d"
    const val MUTED = "#8a9bbd"
    const val PANEL = "rgba(14,22,40,0.92)"
    const val GOOD = "#5be39a"
    const val FONT = "Bahnschrift, 'DIN Alternate', 'Segoe UI', system-ui, sans-serif"
}

/** Map placement on the 1920x1080 logical screen. */
object Layout {
    const val W = 1920.0
    const val H = 1080.0
    const val TILE = 80.0
    const val MAP_X = 160.0
    const val MAP_Y = 104.0
    fun sx(tx: Double) = MAP_X + tx * TILE
    fun sy(ty: Double) = MAP_Y + ty * TILE
    fun tx(x: Double) = (x - MAP_X) / TILE
    fun ty(y: Double) = (y - MAP_Y) / TILE
}

class Button(val x: Double, val y: Double, val w: Double, val h: Double, val action: () -> Unit) {
    fun contains(px: Double, py: Double) = px >= x && px <= x + w && py >= y && py <= y + h
}

class Painter(val ctx: CanvasRenderingContext2D) {
    val buttons = ArrayList<Button>()

    fun text(
        s: String,
        x: Double,
        y: Double,
        size: Int,
        color: String = C.WHITE,
        align: String = "left",
        weight: Int = 600,
        alpha: Double = 1.0
    ) {
        ctx.save()
        ctx.globalAlpha = alpha
        ctx.font = "$weight ${size}px ${C.FONT}"
        ctx.fillStyle = color
        ctx.asDynamic().textAlign = align
        ctx.asDynamic().textBaseline = "middle"
        ctx.fillText(s, x, y)
        ctx.restore()
    }


    fun round(x: Double, y: Double, w: Double, h: Double, r: Double) {
        ctx.beginPath()
        ctx.moveTo(x + r, y)
        ctx.arcTo(x + w, y, x + w, y + h, r)
        ctx.arcTo(x + w, y + h, x, y + h, r)
        ctx.arcTo(x, y + h, x, y, r)
        ctx.arcTo(x, y, x + w, y, r)
        ctx.closePath()
    }

    fun panel(
        x: Double,
        y: Double,
        w: Double,
        h: Double,
        fill: String = C.PANEL,
        stroke: String? = "rgba(90,200,250,0.25)"
    ) {
        round(x, y, w, h, 18.0)
        ctx.fillStyle = fill
        ctx.fill()
        if (stroke != null) {
            ctx.strokeStyle = stroke; ctx.lineWidth = 2.0; ctx.stroke()
        }
    }

    /** A pill button; registers its hit area for this frame. */
    fun button(
        label: String,
        x: Double,
        y: Double,
        w: Double,
        h: Double,
        primary: Boolean = false,
        selected: Boolean = false,
        action: () -> Unit
    ) {
        round(x, y, w, h, h / 2)
        ctx.fillStyle = when {
            primary -> C.SKY; selected -> "rgba(90,200,250,0.25)"; else -> "rgba(255,255,255,0.06)"
        }
        ctx.fill()
        ctx.strokeStyle = if (primary || selected) C.SKY else "rgba(255,255,255,0.18)"
        ctx.lineWidth = 2.0
        ctx.stroke()
        text(label, x + w / 2, y + h / 2 + 1, (h * 0.42).toInt(), if (primary) C.BG else C.WHITE, "center", 700)
        buttons.add(Button(x, y, w, h, action))
    }

    fun circle(x: Double, y: Double, r: Double, fill: String?, stroke: String? = null, line: Double = 2.0) {
        ctx.beginPath()
        ctx.arc(x, y, r, 0.0, 2 * PI)
        if (fill != null) {
            ctx.fillStyle = fill; ctx.fill()
        }
        if (stroke != null) {
            ctx.strokeStyle = stroke; ctx.lineWidth = line; ctx.stroke()
        }
    }
}

/** Draws a level: floor, walls, vision cones, peek spots and enemies. */
class MapView {
    private var cached: Level? = null
    private var cones: List<List<Pair<Double, Double>>> = emptyList()

    private fun conesFor(level: Level): List<List<Pair<Double, Double>>> {
        if (cached !== level) {
            cached = level
            cones = level.enemies.map { e ->
                val pts = ArrayList<Pair<Double, Double>>()
                pts.add(e.tile.cx to e.tile.cy)
                val n = 48
                for (i in 0..n) {
                    val a = e.facing - e.halfAngle + 2 * e.halfAngle * i / n
                    val d = level.rayLength(e.tile.cx, e.tile.cy, a)
                    pts.add(e.tile.cx + cos(a) * d to e.tile.cy + sin(a) * d)
                }
                pts
            }
        }
        return cones
    }

    fun draw(p: Painter, level: Level, alive: Int, standingAt: Int?, hover: Int?, nowMs: Double) {
        val ctx = p.ctx
        val t = Layout.TILE
        ctx.fillStyle = C.FLOOR
        ctx.fillRect(Layout.MAP_X, Layout.MAP_Y, level.width * t, level.height * t)
        ctx.strokeStyle = C.GRID
        ctx.lineWidth = 1.0
        ctx.beginPath()
        for (x in 0..level.width) {
            ctx.moveTo(Layout.sx(x.toDouble()), Layout.MAP_Y); ctx.lineTo(
                Layout.sx(x.toDouble()),
                Layout.sy(level.height.toDouble())
            )
        }
        for (y in 0..level.height) {
            ctx.moveTo(Layout.MAP_X, Layout.sy(y.toDouble())); ctx.lineTo(
                Layout.sx(level.width.toDouble()),
                Layout.sy(y.toDouble())
            )
        }
        ctx.stroke()

        // Vision cones under the walls, so walls visibly cut them.
        conesFor(level).forEachIndexed { i, poly ->
            if (alive and (1 shl i) == 0) return@forEachIndexed
            ctx.beginPath()
            poly.forEachIndexed { k, (x, y) ->
                if (k == 0) ctx.moveTo(
                    Layout.sx(x),
                    Layout.sy(y)
                ) else ctx.lineTo(Layout.sx(x), Layout.sy(y))
            }
            ctx.closePath()
            ctx.fillStyle = C.CONE
            ctx.fill()
            ctx.strokeStyle = C.CONE_EDGE
            ctx.lineWidth = 1.5
            ctx.stroke()
        }

        for (y in 0 until level.height) for (x in 0 until level.width) {
            if (!level.isWall(x, y)) continue
            val px = Layout.sx(x.toDouble())
            val py = Layout.sy(y.toDouble())
            ctx.fillStyle = C.WALL
            ctx.fillRect(px, py, t + 0.5, t + 0.5)
            if (!level.isWall(x, y - 1) && y > 0) {
                ctx.fillStyle = C.WALL_TOP; ctx.fillRect(px, py, t + 0.5, 8.0)
            }
        }

        // Spawn
        p.circle(Layout.sx(level.spawn.cx), Layout.sy(level.spawn.cy), 26.0, null, "rgba(90,200,250,0.35)", 2.0)

        // Hovering a letter shows who it can see: red for enemies aiming at it, yellow for enemies looking away.
        if (hover != null) {
            val s = level.spots[hover].tile
            for (e in level.enemies) {
                if (alive and level.targets[hover] and (1 shl e.id) == 0) continue
                val aiming = level.threats[hover] and (1 shl e.id) != 0
                ctx.save()
                ctx.strokeStyle = if (aiming) C.ENEMY else C.FREE
                ctx.lineWidth = 3.0
                if (!aiming) ctx.setLineDash(arrayOf(10.0, 8.0))
                ctx.beginPath()
                ctx.moveTo(Layout.sx(s.cx), Layout.sy(s.cy)); ctx.lineTo(Layout.sx(e.tile.cx), Layout.sy(e.tile.cy))
                ctx.stroke()
                ctx.restore()
            }
        }

        for (s in level.spots) {
            val cx = Layout.sx(s.tile.cx)
            val cy = Layout.sy(s.tile.cy)
            val on = standingAt == s.id
            val hot = hover == s.id
            val guns = (level.threats[s.id] and alive).bits()
            val useful = level.targets[s.id] and alive != 0
            ctx.save()
            if (!useful && !on) ctx.globalAlpha = 0.35
            p.round(cx - 30, cy - 30, 60.0, 60.0, 14.0)
            ctx.fillStyle =
                if (on) "rgba(90,200,250,0.35)" else if (hot) "rgba(90,200,250,0.24)" else "rgba(90,200,250,0.12)"
            ctx.fill()
            ctx.strokeStyle = if (useful && guns >= 2) C.ENEMY else C.SKY
            ctx.lineWidth = if (hot) 4.0 else 3.0
            ctx.stroke()
            p.text(s.label, cx, cy + 2, 34, C.WHITE, "center", 700)
            ctx.restore()
            // What you'll face from here: nobody aiming (a free kill), one gun (a fair 1v1) or a crossfire.
            if (useful) {
                val (tag, color) = when (guns) {
                    0 -> "FREE" to C.FREE
                    1 -> "1v1" to C.WHITE
                    else -> "1v$guns" to C.ENEMY
                }
                // To the right of the letter: spots are at least two tiles apart, so it never covers another one.
                p.round(cx + 36, cy - 14, 64.0, 28.0, 14.0)
                ctx.fillStyle = "rgba(10,16,32,0.9)"
                ctx.fill()
                ctx.strokeStyle = color
                ctx.lineWidth = 2.0
                ctx.stroke()
                p.text(tag, cx + 68, cy + 1, 19, color, "center", 800)
            }
        }

        for (e in level.enemies) {
            val cx = Layout.sx(e.tile.cx)
            val cy = Layout.sy(e.tile.cy)
            if (alive and (1 shl e.id) == 0) {
                ctx.strokeStyle = "rgba(138,155,189,0.6)"
                ctx.lineWidth = 5.0
                ctx.beginPath()
                ctx.moveTo(cx - 14, cy - 14); ctx.lineTo(cx + 14, cy + 14)
                ctx.moveTo(cx + 14, cy - 14); ctx.lineTo(cx - 14, cy + 14)
                ctx.stroke()
                continue
            }
            // Facing notch
            ctx.beginPath()
            ctx.moveTo(cx + cos(e.facing) * 36, cy + sin(e.facing) * 36)
            ctx.lineTo(cx + cos(e.facing + 0.5) * 22, cy + sin(e.facing + 0.5) * 22)
            ctx.lineTo(cx + cos(e.facing - 0.5) * 22, cy + sin(e.facing - 0.5) * 22)
            ctx.closePath()
            ctx.fillStyle = C.ENEMY
            ctx.fill()
            p.circle(cx, cy, 22.0, C.ENEMY, "#ffd0d5", 2.0)
        }
    }

    fun player(p: Painter, x: Double, y: Double, nowMs: Double) {
        val cx = Layout.sx(x)
        val cy = Layout.sy(y)
        val pulse = 4 * sin(nowMs / 220)
        p.circle(cx, cy, 30.0 + pulse, "rgba(90,200,250,0.18)")
        p.circle(cx, cy, 20.0, C.WHITE, C.SKY, 4.0)
    }

    /** The coach's order: the walking route from spawn through the spots, out of every cone, numbered. */
    fun coach(p: Painter, level: Level, plan: List<Step>) {
        val ctx = p.ctx
        var fx = level.spawn.cx
        var fy = level.spawn.cy
        var alive = level.allEnemies
        ctx.save()
        ctx.strokeStyle = C.GOOD
        ctx.lineWidth = 5.0
        ctx.setLineDash(arrayOf(14.0, 10.0))
        ctx.beginPath()
        ctx.moveTo(Layout.sx(fx), Layout.sy(fy))
        for (step in plan) {
            for ((x, y) in Paths.route(level, alive, fx, fy, level.spots[step.spot].tile)) {
                ctx.lineTo(Layout.sx(x), Layout.sy(y)); fx = x; fy = y
            }
            alive = alive and step.kills.inv()
        }
        ctx.stroke()
        ctx.restore()
        // Step numbers on the letters' left, below the letter on the top row (the banner covers the space above).
        plan.forEachIndexed { i, step ->
            val s = level.spots[step.spot].tile
            val cx = Layout.sx(s.cx) - 38
            val cy = Layout.sy(s.cy) + if (s.y <= 1) 38 else -38
            p.circle(cx, cy, 20.0, C.GOOD)
            p.text("${i + 1}", cx, cy + 1, 24, C.BG, "center", 700)
        }
    }
}
