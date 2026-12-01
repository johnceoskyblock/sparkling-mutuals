package net.johnceo.sparklingmutuals.contest

/** Confirmed unclaimed rewards, never the balance of already-owned Safari Tickets. */
class TicketRewardCapacity {
    enum class Level { NONE, NEAR, FULL }
    var level = Level.NONE
        private set
    var count: Int? = null
        private set
    private var warnedNear = false
    var lastContest: Long = -1
        private set

    fun observe(value: Int?): Level? {
        if (value == null || value < 0) return null
        val previous = level
        count = value
        level = when { value >= 28 -> Level.FULL; value >= 26 -> Level.NEAR; else -> Level.NONE }
        if (level == Level.NONE) warnedNear = false
        if (level == Level.FULL) {
            warnedNear = true
            return Level.FULL.takeIf { previous != Level.FULL }
        }
        if (level == Level.NEAR && !warnedNear) {
            warnedNear = true
            return Level.NEAR
        }
        return null
    }

    fun finishContest(window: Long, score: Int): Level? {
        if (window < 0 || window <= lastContest || score < 0) return null
        lastContest = window
        val current = count ?: return null
        return if (score >= 50) observe((current + 1).coerceAtMost(28)) else null
    }
    fun restore(value: Int, last: Long) {
        if (value !in 0..28 || last < -1) return
        observe(value); lastContest = last
    }
    fun reset() { count = null; level = Level.NONE; warnedNear = false; lastContest = -1 }

    companion object {
        private val formatting = Regex("§[0-9a-fk-or]", RegexOption.IGNORE_CASE)
        private fun clean(text: String) = text.replace(formatting, "").trim()
        private val awards = Regex("You have ([0-9]+) unclaimed awards?!")
        fun count(name: String, lore: List<String>): Int? {
            if (clean(name) != "Claim your rewards!") return null
            val lines = lore.map(::clean)
            if ("Previous contests" !in lines || lines.none { it.startsWith("Daily Bonus claimed:") }) return null
            val evidence = lines.mapNotNull { awards.matchEntire(it)?.groupValues?.get(1) }
            val empty=lines.count { it == "You don't have any rewards to claim!" }
            if(empty==1 && evidence.isEmpty())return 0
            if(empty!=0)return null
            return evidence.singleOrNull()?.toIntOrNull()
        }
    }
}
