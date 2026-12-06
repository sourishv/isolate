package isolate

import kotlinx.browser.document
import kotlinx.browser.window
import org.w3c.dom.CanvasRenderingContext2D
import org.w3c.dom.HTMLAnchorElement
import org.w3c.dom.HTMLCanvasElement
import org.w3c.dom.events.KeyboardEvent
import org.w3c.dom.events.KeyboardEventInit
import org.w3c.dom.events.MouseEvent
import org.w3c.files.Blob
import org.w3c.files.BlobPropertyBag
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

enum class Screen { Title, Play, Results, Initials, Board }

class Floater(
    val text: String,
    val x: Double,
    val y: Double,
    val color: String,
    val size: Int,
    val lifeMs: Double = 900.0
) {
    var ageMs = 0.0
}

class Particle(var x: Double, var y: Double, val vx: Double, val vy: Double, val color: String) {
    var ageMs = 0.0
}

object App {
    lateinit var canvas: HTMLCanvasElement
    lateinit var p: Painter
    private val map = MapView()

    var screen = Screen.Title; private set
    var game: Game? = null; private set
    private var demo: Game? = null

    /** The seeds of the next game and the next attract demo. Their first sites are searched a few attempts per frame
     *  while the menus are up, so starting either never stalls a frame. */
    private var nextSeed: Int? = null
    private var demoSeed = Random.nextInt(1, 1_000_000)
    private val pilot = AutoPilot(reactionMs = 420, gapMs = 240)
    private var now = 0.0
    private var last = -1.0
    private var screenMs = 0.0
    private var idleMs = 0.0
    private var hover: Int? = null
    private val floaters = ArrayList<Floater>()
    private val particles = ArrayList<Particle>()
    private var shake = 0.0
    private var operator = false
    private var cornerTaps = ArrayList<Double>()
    private val initials = charArrayOf('A', 'A', 'A')
    private var slot = 0
    private var lastPlace = -1
    private var scale = 1.0
    private var offX = 0.0
    private var offY = 0.0

    // Built while the page loads, before the first frame is drawn.
    private val backdrop = Generator.level(424242, 3)

    /** Record mode (?record): time only moves when step() is called, and a cursor is drawn, for video capture. */
    private var recording = false
    private var cursorX = -1.0
    private var cursorY = -1.0
    private var rippleMs = 1e9
    private val soundLog = ArrayList<String>()

    /** Booth monitor (?display=board): today's board in big type with the demo beside it. Display only, no input. */
    private var display = false
    private var shown: List<Entry>? = null
    private var flash: Entry? = null
    private var flashPlace = -1
    private var flashMs = 1e9
    private var boardCheckMs = 1e9

    fun start() {
        canvas = document.getElementById("game") as HTMLCanvasElement
        p = Painter(canvas.getContext("2d") as CanvasRenderingContext2D)
        Sound.enabled = Store.sound
        resize()
        window.addEventListener("resize", { resize() })
        canvas.addEventListener(
            "pointerdown",
            { e -> e as MouseEvent; e.preventDefault(); pointer(logicalX(e), logicalY(e)) })
        canvas.addEventListener("pointermove", { e -> e as MouseEvent; move(logicalX(e), logicalY(e)) })
        window.addEventListener("keydown", { e -> key(e as KeyboardEvent) })
        display = window.location.search.contains("display=board")
        if (display) Sound.enabled = false
        recording = window.location.search.contains("record")
        if (recording) Sound.log =
            { soundLog.add("[${now.toInt()},\"$it\"]") } else window.requestAnimationFrame(::frame)
    }

    /** Record mode: advance the game by [ms] and draw one frame. */
    fun step(ms: Double) {
        now += ms
        screenMs += ms
        idleMs += ms
        rippleMs += ms
        update(ms)
        draw()
    }

    /** Record mode: move the drawn cursor; with [press], click there too. */
    fun cursor(x: Double, y: Double, press: Boolean) {
        cursorX = x
        cursorY = y
        move(x, y)
        if (press) {
            rippleMs = 0.0
            pointer(x, y)
        }
    }

    fun sounds(): String = "[" + soundLog.joinToString(",") + "]"

    private fun resize() {
        val dpr = window.devicePixelRatio
        val w = window.innerWidth.toDouble()
        val h = window.innerHeight.toDouble()
        canvas.width = (w * dpr).toInt()
        canvas.height = (h * dpr).toInt()
        canvas.style.width = "${w}px"
        canvas.style.height = "${h}px"
        scale = min(w / Layout.W, h / Layout.H)
        offX = (w - Layout.W * scale) / 2
        offY = (h - Layout.H * scale) / 2
    }

    private fun logicalX(e: MouseEvent) = (e.clientX - offX) / scale
    private fun logicalY(e: MouseEvent) = (e.clientY - offY) / scale

    // ---------------------------------------------------------------- input

    fun pointer(x: Double, y: Double) {
        if (display) return
        idleMs = 0.0
        Sound.unlock()
        if (x < 120 && y < 120) {
            cornerTaps.add(now)
            cornerTaps.removeAll { now - it > 3000 }
            if (cornerTaps.size >= 5) {
                cornerTaps.clear(); operator = true; return
            }
        }
        p.buttons.lastOrNull { it.contains(x, y) }?.let { Sound.click(); it.action(); return }
        if (operator) return
        when (screen) {
            Screen.Title -> newGame()
            Screen.Play -> game?.tap(Layout.tx(x), Layout.ty(y))
            else -> Unit
        }
    }

    private fun move(x: Double, y: Double) {
        hover =
            if (screen == Screen.Play && game?.phase == Phase.Idle) game?.spotAt(Layout.tx(x), Layout.ty(y)) else null
    }

    fun key(e: KeyboardEvent) {
        if (display) return
        idleMs = 0.0
        Sound.unlock()
        if (e.ctrlKey && e.shiftKey && e.key.lowercase() == "o") {
            operator = !operator; e.preventDefault(); return
        }
        if (operator) {
            if (e.key == "Escape") operator = false; return
        }
        val k = e.key
        when (screen) {
            Screen.Title -> if (k == "Enter" || k == " ") newGame()
            Screen.Play -> {
                val g = game ?: return
                if (k.length == 1 && g.phase == Phase.Idle) {
                    val id = k.uppercase()[0] - 'A'
                    if (id in g.level.spots.indices) g.peek(id)
                }
                if (k == "Escape") go(Screen.Title)
            }

            Screen.Initials -> when {
                k.length == 1 && k[0].isLetterOrDigit() -> {
                    initials[slot] = k.uppercase()[0]; slot = min(2, slot + 1)
                }

                k == "Backspace" -> slot = max(0, slot - 1)
                k == "Enter" -> saveInitials()
            }

            Screen.Results, Screen.Board -> if (k == "Enter" || k == " ") newGame()
        }
    }

    // ---------------------------------------------------------------- flow

    fun newGame(seed: Int? = null) {
        demo = null
        val fixed = Regex("seed=(-?\\d+)").find(window.location.search)?.groupValues?.get(1)?.toIntOrNull()
        val s = seed ?: fixed ?: upcomingSeed()
        nextSeed = null
        game = Game(s, Store.seconds * 1000)
        floaters.clear(); particles.clear()
        go(Screen.Play)
    }

    /** The seed the next game will use. Daily mode can change it at midnight or from the operator panel. */
    private fun upcomingSeed(): Int {
        val daily = Store.seedMode == "daily"
        val s = nextSeed?.takeIf { !daily || it == Store.dailySeed() }
            ?: if (daily) Store.dailySeed() else Random.nextInt(1, 1_000_000_000)
        nextSeed = s
        return s
    }

    private fun go(s: Screen) {
        screen = s
        screenMs = 0.0
        idleMs = 0.0
        hover = null
    }

    private fun saveInitials() {
        val g = game ?: return
        lastPlace = Store.add(Entry(initials.concatToString(), g.score))
        go(Screen.Board)
    }

    // ---------------------------------------------------------------- loop

    private fun frame(ts: Double) {
        val dt = if (last < 0) 16.0 else min(50.0, ts - last)
        last = ts
        now += dt
        screenMs += dt
        idleMs += dt
        update(dt)
        draw()
        window.requestAnimationFrame(::frame)
    }

    private fun update(dt: Double) {
        floaters.forEach { it.ageMs += dt }; floaters.removeAll { it.ageMs > it.lifeMs }
        particles.forEach { it.ageMs += dt; it.x += it.vx * dt / 1000; it.y += it.vy * dt / 1000 }; particles.removeAll { it.ageMs > 600 }
        shake = max(0.0, shake - dt * 0.06)
        if (display) {
            updateDisplay(dt); return
        }
        if (screen != Screen.Play) {
            Generator.prepareFor(upcomingSeed(), 0, Game.PREPARE_MS)
            if (demo == null) Generator.prepareFor(demoSeed, 0, Game.PREPARE_MS)
        }
        when (screen) {
            Screen.Title -> {
                if (demo == null && idleMs > 9000 && Generator.ready(demoSeed, 0)) {
                    demo = Game(demoSeed, 60_000, timed = false)
                    demoSeed = Random.nextInt(1, 1_000_000)
                }
                demo?.let { d ->
                    pilot.act(d, dt); d.update(dt); d.drainEvents()
                    if (d.round >= 3) {
                        demo = null; idleMs = 0.0
                    }
                }
            }

            Screen.Play -> {
                val g = game ?: return
                g.update(dt)
                g.drainEvents().forEach { effect(g, it) }
                if (g.phase == Phase.Over && screenMs > 0 && g.phaseMs > 1500) {
                    Store.logRun(g)
                    initials.fill('A'); slot = 0; lastPlace = -1
                    go(Screen.Results)
                }
                if (idleMs > 30_000 && g.phase != Phase.Over) go(Screen.Title)
            }

            Screen.Results, Screen.Initials -> if (idleMs > 30_000) go(Screen.Title)
            Screen.Board -> if (idleMs > 15_000) go(Screen.Title)
        }
    }

    private fun effect(g: Game, e: Event) {
        val px = Layout.sx(g.px)
        val py = Layout.sy(g.py)
        when (e) {
            is Event.Peek -> {
                Sound.peek()
                when {
                    e.threats >= 2 -> {
                        Sound.crossfire(); floaters.add(
                            Floater(
                                "CROSSFIRE 1v${e.threats}",
                                px,
                                py - 60,
                                C.ENEMY,
                                40,
                                1200.0
                            )
                        )
                    }

                    e.threats == 1 -> floaters.add(Floater("1v1", px, py - 60, C.WHITE, 36))
                    e.targets != 0 -> floaters.add(Floater("FREE KILL", px, py - 60, C.FREE, 34))
                    else -> floaters.add(Floater("nothing in sight", px, py - 60, C.MUTED, 28))
                }
            }

            is Event.Hit -> {
                Sound.hit()
                val t = g.level.enemies[e.enemy].tile
                val x = Layout.sx(t.cx)
                val y = Layout.sy(t.cy)
                floaters.add(Floater("+${e.points}", x, y - 50, C.WHITE, 34))
                floaters.add(Floater("${e.reactionMs} ms", x, y + 52, C.MUTED, 22))
                repeat(14) { i ->
                    val a = i * PI * 2 / 14
                    particles.add(Particle(x, y, cos(a) * 260, sin(a) * 260, if (i % 2 == 0) C.ENEMY else C.WHITE))
                }
            }

            Event.Whiff -> Sound.whiff()
            Event.Empty -> Unit
            is Event.Died -> {
                Sound.died(); shake = 18.0
            }

            is Event.Clutch -> {
                // The clutch replaces the crossfire warning it answers, so the two don't overlap.
                floaters.removeAll { it.text.startsWith("CROSSFIRE") }
                Sound.clutch(); floaters.add(Floater("CLUTCH +${e.points}", px, py - 100, C.FREE, 44, 1400.0))
            }

            is Event.Cleared -> Sound.cleared()
            is Event.Tick -> if (e.secondsLeft in 1..10) Sound.tick(e.secondsLeft <= 3)
            Event.Over -> Sound.over()
        }
    }

    // ---------------------------------------------------------------- drawing

    private fun draw() {
        val ctx = p.ctx
        val dpr = window.devicePixelRatio
        ctx.setTransform(1.0, 0.0, 0.0, 1.0, 0.0, 0.0)
        ctx.fillStyle = C.BG
        ctx.fillRect(0.0, 0.0, canvas.width.toDouble(), canvas.height.toDouble())
        val sx = if (shake > 0) (Random.nextDouble() - 0.5) * shake else 0.0
        val sy = if (shake > 0) (Random.nextDouble() - 0.5) * shake else 0.0
        ctx.setTransform(scale * dpr, 0.0, 0.0, scale * dpr, (offX + sx * scale) * dpr, (offY + sy * scale) * dpr)
        p.buttons.clear()
        if (display) {
            drawDisplay(); return
        }
        when (screen) {
            Screen.Title -> drawTitle()
            Screen.Play -> drawPlay()
            Screen.Results -> drawResults()
            Screen.Initials -> drawInitials()
            Screen.Board -> drawBoard()
        }
        if (operator) {
            p.buttons.clear(); drawOperator()
        }
        if (cursorX >= 0) drawCursor()
    }

    private fun drawTitle() {
        val d = demo
        if (d != null) {
            drawGame(d, demoMode = true)
            p.panel(560.0, 120.0, 800.0, 64.0, "rgba(10,16,32,0.85)")
            p.text("DEMO  ·  the coach takes every fight one at a time", 960.0, 153.0, 28, C.SKY, "center", 700)
            val a = 0.6 + 0.4 * sin(now / 300)
            p.panel(660.0, 990.0, 600.0, 64.0, "rgba(10,16,32,0.85)")
            p.text("TAP ANYWHERE TO PLAY", 960.0, 1023.0, 32, C.WHITE, "center", 700, a)
            return
        }
        p.ctx.globalAlpha = 0.5
        map.draw(p, backdrop, backdrop.allEnemies, null, null, now)
        p.ctx.globalAlpha = 1.0
        val fade = p.ctx.createLinearGradient(0.0, 0.0, Layout.W, 0.0)
        fade.addColorStop(0.0, "rgba(10,16,32,1)")
        fade.addColorStop(0.55, "rgba(10,16,32,0.97)")
        fade.addColorStop(1.0, "rgba(10,16,32,0.6)")
        p.ctx.fillStyle = fade
        p.ctx.fillRect(0.0, 0.0, Layout.W, Layout.H)

        p.text("ISOLATE", 160.0, 250.0, 168, C.WHITE, "left", 800)
        p.text("Win the clutch. Take every fight one at a time.", 166.0, 370.0, 40, C.SKY, "left", 600)
        val how = listOf(
            "Tap a letter to move there and peek.",
            "Tap the enemy to shoot it before its red ring closes.",
            "Red cones show where enemies aim. Letters say the odds.",
            "FREE or 1v1 is a fair fight. 1v2 is a crossfire: avoid it.",
        )
        how.forEachIndexed { i, s ->
            val y = 462.0 + i * 64
            p.circle(186.0, y, 24.0, null, C.SKY, 3.0)
            p.text("${i + 1}", 186.0, y + 1, 26, C.SKY, "center", 700)
            p.text(s, 232.0, y, 32, C.WHITE, "left", 500)
        }
        val pulse = 1 + 0.03 * sin(now / 260)
        val bw = 420 * pulse
        p.button("TAP TO PLAY", 160.0 + (420 - bw) / 2, 730.0, bw, 96.0 * pulse, primary = true) { newGame() }
        p.text(
            "${Store.seconds} seconds  ·  same sites for everyone today  ·  no sign-up",
            166.0,
            880.0,
            26,
            C.MUTED,
            "left",
            500
        )
        if (Store.seedMode != "daily") p.text(
            "New sites every run (operator setting)",
            166.0,
            920.0,
            24,
            C.MUTED,
            "left",
            500
        )
        drawBoardPanel(1180.0, 160.0, -1)
    }

    private fun drawCursor() {
        val ctx = p.ctx
        if (rippleMs < 450) {
            val k = rippleMs / 450
            p.circle(cursorX, cursorY, 14 + 40 * k, null, "rgba(255,255,255,${0.9 * (1 - k)})", 4.0)
        }
        ctx.save()
        ctx.translate(cursorX, cursorY)
        ctx.beginPath()
        ctx.moveTo(0.0, 0.0); ctx.lineTo(0.0, 34.0); ctx.lineTo(9.0, 26.0); ctx.lineTo(15.0, 40.0)
        ctx.lineTo(21.0, 37.0); ctx.lineTo(15.0, 24.0); ctx.lineTo(26.0, 24.0); ctx.closePath()
        ctx.fillStyle = "#ffffff"
        ctx.fill()
        ctx.strokeStyle = "#0a1020"
        ctx.lineWidth = 2.5
        ctx.stroke()
        ctx.restore()
    }

    private fun drawBoardPanel(x: Double, y: Double, highlight: Int) {
        val board = Store.board()
        p.panel(x, y, 580.0, 760.0)
        p.text("TODAY'S TOP 10", x + 290, y + 56, 34, C.SKY, "center", 700)
        if (board.isEmpty()) p.text("Be the first on the board", x + 290, y + 360, 30, C.MUTED, "center", 500)
        board.forEachIndexed { i, e ->
            val ry = y + 120 + i * 62
            if (i == highlight) {
                p.round(x + 24, ry - 26, 532.0, 52.0, 12.0); p.ctx.fillStyle = "rgba(90,200,250,0.22)"; p.ctx.fill()
            }
            p.text("${i + 1}", x + 70, ry, 30, if (i < 3) C.FREE else C.MUTED, "center", 700)
            p.text(e.name, x + 130, ry, 34, C.WHITE, "left", 700)
            p.text(fmt(e.score), x + 530, ry, 34, C.WHITE, "right", 600)
        }
    }

    private fun drawHud(g: Game) {
        p.text("ISOLATE", 160.0, 52.0, 34, C.WHITE, "left", 800)
        p.round(330.0, 32.0, 150.0, 40.0, 20.0); p.ctx.fillStyle = "rgba(90,200,250,0.15)"; p.ctx.fill()
        p.text("ROUND ${g.round + 1}", 405.0, 53.0, 22, C.SKY, "center", 700)
        if (g.timed) {
            val s = g.secondsLeft
            val low = s <= 10
            val a = if (low) 0.7 + 0.3 * sin(now / 120) else 1.0
            p.text(
                "${s / 60}:${(s % 60).toString().padStart(2, '0')}",
                960.0,
                52.0,
                60,
                if (low) C.ENEMY else C.WHITE,
                "center",
                700,
                a
            )
        }
        p.text(fmt(g.score), 1760.0, 46.0, 46, C.WHITE, "right", 700)
        if (g.streak >= 2) p.text("STREAK ×${g.streak}", 1760.0, 84.0, 22, C.FREE, "right", 700)
    }

    private fun drawGame(g: Game, demoMode: Boolean = false) {
        val playing =
            g.phase == Phase.Idle || g.phase == Phase.Moving || g.phase == Phase.Duel || g.phase == Phase.Ready
        map.draw(p, g.level, g.alive, g.standingAt, hover, now)
        if (g.phase == Phase.Dead || g.phase == Phase.Cleared) {
            p.ctx.fillStyle = "rgba(10,16,32,0.35)"
            p.ctx.fillRect(Layout.MAP_X, Layout.MAP_Y, 1600.0, 960.0)
            if ((g.phase == Phase.Dead && g.diedInCrossfire) || (g.phase == Phase.Cleared && missedRead(g)))
                map.coach(p, g.level, g.coachPlan)
        }
        // Tracers and reaction rings
        for (t in g.duel) {
            if (t.down) continue
            val e = g.level.enemies[t.enemy].tile
            val ex = Layout.sx(e.cx)
            val ey = Layout.sy(e.cy)
            val color = if (t.threat) C.ENEMY else C.FREE
            p.ctx.save()
            if (!t.threat) p.ctx.setLineDash(arrayOf(6.0, 8.0))
            p.ctx.strokeStyle = color
            p.ctx.globalAlpha = 0.35
            p.ctx.lineWidth = 2.0
            p.ctx.setLineDash(arrayOf(6.0, 8.0))
            p.ctx.beginPath(); p.ctx.moveTo(Layout.sx(g.px), Layout.sy(g.py)); p.ctx.lineTo(ex, ey); p.ctx.stroke()
            p.ctx.restore()
            if (t.threat) {
                // The ring is the enemy's aim closing in: when it runs out, it shoots.
                val frac = max(0.0, t.leftMs / t.windowMs)
                p.circle(ex, ey, 46.0, null, "rgba(255,255,255,0.12)", 8.0)
                p.ctx.beginPath()
                p.ctx.arc(ex, ey, 46.0, -PI / 2, -PI / 2 + 2 * PI * frac)
                p.ctx.strokeStyle = color
                p.ctx.lineWidth = 8.0
                p.ctx.stroke()
            } else {
                // Looking away: no ring, it never shoots. A free kill.
                p.circle(ex, ey, 46.0 + 3 * sin(now / 180), null, color, 4.0)
                // Below the enemy, unless the prompt bar at the bottom would cover it: then beside it.
                if (ey + 70 < Layout.H - 110) p.text("FREE", ex, ey + 70, 22, color, "center", 800)
                else p.text("FREE", ex + 60, ey + 8, 22, color, "left", 800)
            }
            if (!demoMode && g.firstFight) {
                val bob = 8 * sin(now / 150)
                p.text("TAP!", ex, ey - 82 + bob, 40, C.WHITE, "center", 800)
                p.text("▼", ex, ey - 56 + bob, 26, C.WHITE, "center", 800)
            }
        }
        if (g.phase != Phase.Dead) map.player(p, g.px, g.py, now)
        else {
            val x = Layout.sx(g.px)
            val y = Layout.sy(g.py)
            p.circle(x, y, 20.0, "rgba(242,246,255,0.35)", C.ENEMY, 4.0)
        }
        for (pt in particles) p.circle(pt.x, pt.y, 5.0 * (1 - pt.ageMs / 600), pt.color)
        for (f in floaters) {
            val k = f.ageMs / f.lifeMs
            p.text(f.text, f.x, f.y - 40 * k, f.size, f.color, "center", 800, 1 - k * k)
        }
        if (demoMode) return
        if (playing) hint(g)
        if (g.phase == Phase.Duel) shootPrompt(g)
        when (g.phase) {
            Phase.Ready -> {
                val a = min(1.0, (Game.READY_MS - g.phaseMs) / 250)
                p.panel(610.0, 116.0, 700.0, 70.0, "rgba(10,16,32,0.88)")
                p.text(
                    "ROUND ${g.round + 1}  ·  ${g.level.enemies.size} ENEMIES",
                    960.0,
                    152.0,
                    36,
                    C.WHITE,
                    "center",
                    800,
                    a
                )
            }

            Phase.Cleared -> {
                val r = g.results.last()
                p.panel(560.0, 112.0, 800.0, 76.0, "rgba(10,16,32,0.9)", C.GOOD)
                val clean = if (r.crossfires == 0) "  ·  CLEAN READ" else ""
                p.text("SITE CLEAR$clean", 960.0, 151.0, 40, C.GOOD, "center", 800)
                if (missedRead(g)) {
                    p.panel(560.0, 992.0, 800.0, 64.0, "rgba(10,16,32,0.9)")
                    p.text("Coach's read: ${plan(g)}", 960.0, 1025.0, 30, C.GOOD, "center", 600)
                }
            }

            Phase.Dead -> {
                p.panel(460.0, 112.0, 1000.0, 76.0, "rgba(10,16,32,0.92)", C.ENEMY)
                if (g.diedInCrossfire) {
                    val at = g.standingAt?.let { " AT ${g.level.spots[it].label}" } ?: ""
                    p.text("CAUGHT IN A CROSSFIRE$at", 960.0, 151.0, 42, C.ENEMY, "center", 800)
                    p.panel(360.0, 992.0, 1200.0, 64.0, "rgba(10,16,32,0.92)")
                    p.text("Coach's read: ${plan(g)}  ·  one fight at a time", 960.0, 1025.0, 30, C.GOOD, "center", 600)
                } else {
                    p.text("TOO SLOW: THE ENEMY SHOT FIRST", 960.0, 151.0, 42, C.ENEMY, "center", 800)
                    p.panel(360.0, 992.0, 1200.0, 64.0, "rgba(10,16,32,0.92)")
                    p.text(
                        "Right letter. Now tap the enemy to shoot it before its red ring closes.",
                        960.0,
                        1025.0,
                        30,
                        C.WHITE,
                        "center",
                        600
                    )
                }
            }

            Phase.Over -> {
                p.ctx.fillStyle = "rgba(10,16,32,0.6)"
                p.ctx.fillRect(0.0, 0.0, Layout.W, Layout.H)
                p.text("TIME", 960.0, 540.0, 200, C.WHITE, "center", 800)
            }

            else -> Unit
        }
    }

    private fun plan(g: Game) = g.coachPlan.joinToString("  →  ") {
        g.level.spots[it.spot].label + if (it.threats == 0) " (free)" else " (1v1)"
    }

    /** True when the player took a crossfire or more peeks than the coach needed this round. */
    private fun missedRead(g: Game) =
        g.results.lastOrNull()?.let { it.peeks > g.coachPlan.size || it.crossfires > 0 } == true

    private fun shootPrompt(g: Game) {
        val threats = g.duel.count { !it.down && it.threat }
        val text = when {
            g.firstFight && threats > 0 -> "SHOOT: tap the red enemy. Its ring is its aim closing in."
            g.firstFight -> "SHOOT: tap the enemy. It's looking away, so it can't shoot back."
            threats > 0 -> "SHOOT: tap the enemy before its red ring closes"
            else -> "FREE KILL: it's looking away and can't shoot back. Tap it."
        }
        val a = if (g.firstFight) 0.75 + 0.25 * sin(now / 160) else 1.0
        p.panel(360.0, 992.0, 1200.0, 64.0, "rgba(10,16,32,0.92)", if (threats > 0) C.ENEMY else C.FREE)
        p.text(text, 960.0, 1025.0, 32, C.WHITE, "center", 700, a)
    }

    private fun hint(g: Game) {
        val text = when (g.round) {
            0 -> "Tap a letter to move there and peek. Then tap the enemy to shoot it."
            1 -> "1v2 means two guns on that letter. Take one of them out from another letter first."
            2 -> "Yellow means looking away: a free kill that can't shoot back."
            else -> return
        }
        if (g.phase == Phase.Duel) return
        p.panel(260.0, 992.0, 1400.0, 64.0, "rgba(10,16,32,0.9)")
        p.text(text, 960.0, 1025.0, 30, C.WHITE, "center", 500)
    }

    private fun drawPlay() {
        val g = game ?: return
        drawHud(g)
        drawGame(g)
    }

    private fun drawResults() {
        val g = game ?: return
        val cleared = g.results.count { it.cleared }
        val clean = g.results.count { it.cleared && it.crossfires == 0 }
        val avg = if (g.reactions.isEmpty()) 0 else g.reactions.average().toInt()
        p.text("YOUR SCORE", 960.0, 170.0, 40, C.SKY, "center", 700)
        p.text(fmt(g.score), 960.0, 300.0, 180, C.WHITE, "center", 800)
        val stats = listOf(
            "$cleared / ${g.results.size}" to "sites cleared",
            "$clean" to "clean reads",
            (if (avg > 0) "$avg ms" else "-") to "avg reaction",
            "${g.clutches}" to "clutches won",
        )
        stats.forEachIndexed { i, (v, label) ->
            val x = 360.0 + i * 400
            p.panel(x - 170, 430.0, 340.0, 170.0)
            p.text(v, x, 495.0, 60, C.WHITE, "center", 800)
            p.text(label, x, 560.0, 28, C.MUTED, "center", 500)
        }
        p.text(
            "What the pros know: never take two fights at once. Isolate them.",
            960.0,
            680.0,
            32,
            C.SKY,
            "center",
            600
        )
        if (Store.qualifies(g.score)) {
            p.text("You made today's top 10!", 960.0, 760.0, 36, C.FREE, "center", 700)
            p.button("ENTER YOUR INITIALS", 660.0, 820.0, 600.0, 96.0, primary = true) { go(Screen.Initials) }
        } else {
            p.button("PLAY AGAIN", 560.0, 820.0, 380.0, 96.0, primary = true) { newGame() }
            p.button("LEADERBOARD", 980.0, 820.0, 380.0, 96.0) { lastPlace = -1; go(Screen.Board) }
        }
    }

    private fun drawInitials() {
        p.text("ENTER YOUR INITIALS", 960.0, 200.0, 56, C.WHITE, "center", 800)
        p.text("Type them, or use the arrows", 960.0, 270.0, 30, C.MUTED, "center", 500)
        for (i in 0..2) {
            val x = 660.0 + i * 220
            p.button("▲", x + 40, 330.0, 120.0, 72.0) { initials[i] = cycle(initials[i], 1); slot = i }
            p.panel(
                x,
                420.0,
                200.0,
                220.0,
                if (i == slot) "rgba(90,200,250,0.18)" else C.PANEL,
                if (i == slot) C.SKY else "rgba(255,255,255,0.15)"
            )
            p.text(initials[i].toString(), x + 100, 532.0, 150, C.WHITE, "center", 800)
            p.buttons.add(Button(x, 420.0, 200.0, 220.0) { slot = i })
            p.button("▼", x + 40, 660.0, 120.0, 72.0) { initials[i] = cycle(initials[i], -1); slot = i }
        }
        p.button("SAVE", 760.0, 800.0, 400.0, 96.0, primary = true) { saveInitials() }
        p.text("Saved on this machine only, on today's board.", 960.0, 950.0, 26, C.MUTED, "center", 500)
    }

    private fun cycle(c: Char, by: Int): Char {
        val chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
        val i = chars.indexOf(c).let { if (it < 0) 0 else it }
        return chars[(i + by + chars.length) % chars.length]
    }

    private fun drawBoard() {
        drawBoardPanel(670.0, 90.0, lastPlace)
        p.button("PLAY", 760.0, 900.0, 400.0, 96.0, primary = true) { newGame() }
    }

    // ---------------------------------------------------------------- booth monitor

    /** Polls the board twice a second: the game in another window of the same browser writes it to local storage. */
    private fun updateDisplay(dt: Double) {
        flashMs += dt
        boardCheckMs += dt
        if (boardCheckMs >= 500) {
            boardCheckMs = 0.0
            val board = Store.board()
            val before = shown
            if (before != null && board != before) {
                val added = board.toMutableList().also { list -> before.forEach { list.remove(it) } }.firstOrNull()
                if (added != null) {
                    flash = added; flashPlace = board.indexOf(added); flashMs = 0.0
                }
            }
            shown = board
        }
        val d = demo ?: Game(Random.nextInt(1, 1_000_000), 60_000, timed = false).also { demo = it }
        pilot.act(d, dt); d.update(dt); d.drainEvents()
        if (d.round >= 3) demo = null
    }

    private fun drawDisplay() {
        p.text("ISOLATE", 110.0, 96.0, 72, C.WHITE, "left", 800)
        p.text("Win the clutch. Take every fight one at a time.", 112.0, 148.0, 30, C.SKY, "left", 500)
        val pulse = 0.55 + 0.45 * sin(now / 350)
        p.circle(1478.0, 86.0, 11.0, "rgba(255,92,108,$pulse)")
        p.text("LIVE  ·  TODAY'S BOARD", 1810.0, 96.0, 30, C.MUTED, "right", 700)
        drawBoardPanel(110.0, 200.0, if (flashMs < 15_000) flashPlace else -1)
        demo?.let { d ->
            val s = 0.62
            val ctx = p.ctx
            ctx.save()
            ctx.translate(760.0 - Layout.MAP_X * s, 200.0 - Layout.MAP_Y * s)
            ctx.scale(s, s)
            drawGame(d, demoMode = true)
            ctx.restore()
        }
        p.text("Play at the booth: 75 seconds, mouse or touch, no sign-up.", 1256.0, 868.0, 30, C.WHITE, "center", 600)
        val runs = Store.runsToday()
        p.text(if (runs == 1) "1 run today" else "${fmt(runs)} runs today", 1256.0, 916.0, 26, C.MUTED, "center", 500)
        val f = flash
        if (f != null && flashMs < 6000) {
            val a = min(1.0, min(flashMs, 6000 - flashMs) / 300)
            p.ctx.globalAlpha = a
            p.panel(560.0, 400.0, 800.0, 220.0, "rgba(10,16,32,0.94)")
            val head = if (flashPlace == 0) "NEW #1" else "NEW ON THE BOARD  ·  #${flashPlace + 1}"
            p.text(head, 960.0, 470.0, 44, if (flashPlace == 0) C.FREE else C.GOOD, "center", 800)
            p.text("${f.name}   ${fmt(f.score)}", 960.0, 560.0, 64, C.WHITE, "center", 800)
            p.ctx.globalAlpha = 1.0
        }
    }

    private fun drawOperator() {
        p.ctx.fillStyle = "rgba(0,0,0,0.6)"
        p.ctx.fillRect(0.0, 0.0, Layout.W, Layout.H)
        p.panel(460.0, 110.0, 1000.0, 860.0)
        p.text("BOOTH OPERATOR", 960.0, 170.0, 44, C.WHITE, "center", 800)
        p.text("Session length", 520.0, 260.0, 30, C.MUTED)
        listOf(45, 60, 75, 90).forEachIndexed { i, s ->
            p.button("$s s", 520.0 + i * 220, 290.0, 190.0, 70.0, selected = Store.seconds == s) { Store.seconds = s }
        }
        p.text("Sound", 520.0, 410.0, 30, C.MUTED)
        p.button("On", 520.0, 440.0, 190.0, 70.0, selected = Store.sound) { Store.sound = true; Sound.enabled = true }
        p.button("Off", 740.0, 440.0, 190.0, 70.0, selected = !Store.sound) {
            Store.sound = false; Sound.enabled = false
        }
        p.text("Sites", 520.0, 560.0, 30, C.MUTED)
        p.button(
            "Same for everyone today",
            520.0,
            590.0,
            420.0,
            70.0,
            selected = Store.seedMode == "daily"
        ) { Store.seedMode = "daily" }
        p.button("New every run", 960.0, 590.0, 420.0, 70.0, selected = Store.seedMode != "daily") {
            Store.seedMode = "random"
        }
        p.button("Clear today's board", 520.0, 710.0, 420.0, 70.0) { Store.clearBoard() }
        p.button(
            "Download run log (${Store.runCount()})",
            960.0,
            710.0,
            420.0,
            70.0
        ) { download("isolate-runs-${Store.today()}.csv", Store.runsCsv()) }
        p.button("CLOSE", 760.0, 840.0, 400.0, 80.0, primary = true) { operator = false }
        p.text("Open with Ctrl+Shift+O, or tap the top-left corner 5 times", 960.0, 950.0, 22, C.MUTED, "center", 500)
    }

    private fun download(name: String, text: String) {
        val blob = Blob(arrayOf(text), BlobPropertyBag(type = "text/csv"))
        val a = document.createElement("a") as HTMLAnchorElement
        a.href = js("URL").createObjectURL(blob) as String
        a.download = name
        a.click()
    }

    private fun fmt(n: Int): String = n.toString().reversed().chunked(3).joinToString(",").reversed()

    /** JSON snapshot for automated tests. */
    fun state(): String {
        val g = game
        val parts = ArrayList<String>()
        parts.add("\"screen\":\"$screen\"")
        parts.add("\"operator\":$operator")
        if (g != null) {
            parts.add("\"phase\":\"${g.phase}\",\"round\":${g.round},\"score\":${g.score},\"seconds\":${g.secondsLeft},\"alive\":${g.alive},\"seed\":${g.seed}")
            parts.add("\"fingerprint\":${g.level.fingerprint().hashCode()}")
            parts.add("\"spots\":[" + g.level.spots.joinToString(",") { "[${Layout.sx(it.tile.cx)},${Layout.sy(it.tile.cy)}]" } + "]")
            parts.add("\"enemies\":[" + g.level.enemies.joinToString(",") { "[${Layout.sx(it.tile.cx)},${Layout.sy(it.tile.cy)}]" } + "]")
            parts.add("\"duel\":[" + g.duel.filter { !it.down }.joinToString(",") { "${it.enemy}" } + "]")
            parts.add(
                "\"plan\":[" + (Solver.bestPlan(g.level, g.alive)
                    ?: emptyList()).joinToString(",") { "${it.spot}" } + "]")
            parts.add("\"traps\":[" + Solver.traps(g.level, g.alive).joinToString(",") + "]")
            parts.add("\"results\":${g.results.size},\"cleared\":${g.results.count { it.cleared }}")
            parts.add("\"crossfireDeath\":${g.diedInCrossfire},\"firstFight\":${g.firstFight}")
        }
        parts.add("\"board\":${Store.board().size}")
        if (display) parts.add("\"display\":true,\"flash\":\"${flash?.name ?: ""}\",\"flashPlace\":$flashPlace")
        return "{" + parts.joinToString(",") + "}"
    }
}

fun main() {
    val api: dynamic = js("({})")
    api.state = { App.state() }
    api.tap = { x: Double, y: Double -> App.pointer(x, y) }
    api.start = { seed: Int -> App.newGame(seed) }
    api.step = { ms: Double -> App.step(ms) }
    api.cursor = { x: Double, y: Double, press: Boolean -> App.cursor(x, y, press) }
    api.sounds = { App.sounds() }
    api.key = { k: String, ctrl: Boolean, shift: Boolean ->
        App.key(KeyboardEvent("keydown", KeyboardEventInit(key = k, ctrlKey = ctrl, shiftKey = shift)))
    }
    api.fingerprint = { seed: Int, round: Int -> Generator.level(seed, round).fingerprint().hashCode() }
    window.asDynamic().isolate = api
    App.start()
}
