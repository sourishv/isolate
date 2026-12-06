package isolate

import kotlinx.browser.localStorage
import kotlin.js.Date

data class Entry(val name: String, val score: Int)

/** Booth settings and the leaderboard, kept in the browser's local storage. Nothing leaves the machine. */
object Store {
    private const val PREFIX = "isolate."

    var seconds: Int
        get() = localStorage.getItem(PREFIX + "seconds")?.toIntOrNull() ?: 75
        set(v) = localStorage.setItem(PREFIX + "seconds", v.toString())

    var sound: Boolean
        get() = localStorage.getItem(PREFIX + "sound") != "off"
        set(v) = localStorage.setItem(PREFIX + "sound", if (v) "on" else "off")

    /** "daily": everyone gets the same sites today, so scores compare. "random": new sites every run. */
    var seedMode: String
        get() = localStorage.getItem(PREFIX + "seedMode") ?: "daily"
        set(v) = localStorage.setItem(PREFIX + "seedMode", v)

    fun today(): String = day(Date())

    /** A date as yyyy-mm-dd in the machine's local time. */
    private fun day(d: Date): String =
        "${d.getFullYear()}-${(d.getMonth() + 1).toString().padStart(2, '0')}-${
            d.getDate().toString().padStart(2, '0')
        }"

    /** Runs finished today on this machine (the run log stores UTC timestamps). */
    fun runsToday(): Int {
        val t = today()
        return (localStorage.getItem(PREFIX + "runs") ?: "").lines()
            .count { it.isNotBlank() && day(Date(it.substringBefore(","))) == t }
    }

    fun dailySeed(): Int = today().replace("-", "").toInt()

    private fun boardKey() = PREFIX + "board." + today()

    fun board(): List<Entry> {
        val raw = localStorage.getItem(boardKey()) ?: return emptyList()
        return raw.split(";").mapNotNull {
            val parts = it.split(":")
            if (parts.size == 2) parts[1].toIntOrNull()?.let { s -> Entry(parts[0], s) } else null
        }.sortedByDescending { it.score }
    }

    fun qualifies(score: Int): Boolean = score > 0 && (board().size < 10 || score > board().last().score)

    /** Adds the entry and returns its place (0 = first). */
    fun add(entry: Entry): Int {
        val list = (board() + entry).sortedByDescending { it.score }.take(10)
        localStorage.setItem(boardKey(), list.joinToString(";") { "${it.name}:${it.score}" })
        return list.indexOf(entry)
    }

    fun clearBoard() = localStorage.removeItem(boardKey())

    /** One line per finished run, for the booth team: when, score, rounds, clean reads, deaths. */
    fun logRun(game: Game) {
        val line = listOf(
            Date().toISOString(), game.score, game.results.size, game.results.count { it.cleared },
            game.results.count { it.cleared && it.crossfires == 0 }, game.results.count { !it.cleared },
            if (game.reactions.isEmpty()) 0 else game.reactions.average().toInt(),
        ).joinToString(",")
        val old = localStorage.getItem(PREFIX + "runs") ?: ""
        localStorage.setItem(PREFIX + "runs", if (old.isEmpty()) line else "$old\n$line")
    }

    fun runsCsv(): String =
        "time,score,rounds,cleared,clean_reads,deaths,avg_reaction_ms\n" + (localStorage.getItem(PREFIX + "runs") ?: "")

    fun runCount(): Int = (localStorage.getItem(PREFIX + "runs") ?: "").lines().count { it.isNotBlank() }
}
