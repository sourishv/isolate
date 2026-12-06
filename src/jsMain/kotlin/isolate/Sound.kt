package isolate

import kotlinx.browser.window

/** Sound effects synthesised with Web Audio: no audio files, nothing licensed. */
object Sound {
    var enabled = true
    private var ctx: dynamic = null

    /** Browsers only allow audio after a user gesture; call this from one. */
    fun unlock() {
        if (ctx != null) return
        if (window.asDynamic().AudioContext == null && window.asDynamic().webkitAudioContext == null) return
        ctx = js("new (window.AudioContext || window.webkitAudioContext)()")
    }

    private fun tone(
        freq: Double,
        ms: Int,
        type: String = "sine",
        gain: Double = 0.18,
        slideTo: Double? = null,
        delayMs: Int = 0
    ) {
        val c = ctx ?: return
        if (!enabled) return
        val t0 = (c.currentTime as Double) + delayMs / 1000.0
        val osc = c.createOscillator()
        val g = c.createGain()
        osc.type = type
        osc.frequency.setValueAtTime(freq, t0)
        if (slideTo != null) osc.frequency.exponentialRampToValueAtTime(slideTo, t0 + ms / 1000.0)
        g.gain.setValueAtTime(gain, t0)
        g.gain.exponentialRampToValueAtTime(0.0001, t0 + ms / 1000.0)
        osc.connect(g)
        g.connect(c.destination)
        osc.start(t0)
        osc.stop(t0 + ms / 1000.0 + 0.02)
    }

    fun peek() = tone(320.0, 120, "triangle", 0.10, slideTo = 520.0)
    fun hit() {
        tone(880.0, 70, "square", 0.07); tone(1320.0, 90, "sine", 0.08, delayMs = 30)
    }

    fun whiff() = tone(180.0, 60, "sine", 0.05)
    fun crossfire() {
        tone(700.0, 160, "sawtooth", 0.06); tone(740.0, 160, "sawtooth", 0.06, delayMs = 90)
    }

    fun died() = tone(300.0, 500, "sawtooth", 0.12, slideTo = 60.0)
    fun clutch() {
        listOf(660.0, 880.0, 1320.0).forEachIndexed { i, f -> tone(f, 140, "square", 0.06, delayMs = i * 70) }
    }

    fun cleared() {
        listOf(523.0, 659.0, 784.0, 1047.0).forEachIndexed { i, f -> tone(f, 180, "triangle", 0.12, delayMs = i * 80) }
    }

    fun tick(last: Boolean) = tone(if (last) 1200.0 else 900.0, 60, "sine", 0.08)
    fun over() {
        listOf(784.0, 659.0, 523.0).forEachIndexed { i, f -> tone(f, 260, "triangle", 0.12, delayMs = i * 140) }
    }

    fun click() = tone(600.0, 40, "sine", 0.06)
}
