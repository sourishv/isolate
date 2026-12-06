package isolate

/** Small seeded generator (mulberry32). Same sequence on the JVM and in the browser. */
class Rng(seed: Int) {
    private var state = seed

    fun nextInt(): Int {
        state += 0x6D2B79F5
        var t = state
        t = (t xor (t ushr 15)) * (t or 1)
        t = t xor (t + (t xor (t ushr 7)) * (t or 61))
        return t xor (t ushr 14)
    }

    /** Uniform in [0, 1). */
    fun nextDouble(): Double = (nextInt().toLong() and 0xFFFFFFFFL).toDouble() / 4294967296.0

    /** Uniform in [0, n). */
    fun below(n: Int): Int = (nextDouble() * n).toInt()

    fun range(from: Int, toInclusive: Int): Int = from + below(toInclusive - from + 1)

    fun <T> pick(items: List<T>): T = items[below(items.size)]
}
