package net.johnceo.sparklingmutuals.safari

class SafariLedger {
    private var pendingArrival: Long? = null
    private var summonedAt: Long? = null
    private var joinedByWarpAt: Long? = null
    var current: SafariRun? = null
        private set
    var last: SafariRun? = null
        private set
    val displayed get() = current ?: last
    internal val pbRun get() = current?.takeIf { it.entry.canTimePersonalBests }
    fun arrive(now: Long) {
        if (current == null) {
            current = SafariRun(pendingArrival ?: now).also { run ->
                run.entry.warpedIn = joinedByWarpAt?.let { now - it in 0..WARP_WINDOW } == true
            }
            joinedByWarpAt = null
        }
        pendingArrival = null
    }
    fun worldChanged(now: Long) { leave(now); joinedByWarpAt = null; pendingArrival = now }
    fun enter(now: Long) { leave(now); arrive(now) }
    // The boat is detected before the server's entry banner. Confirm that arrival without erasing it.
    fun confirmEntry(now: Long) = arrive(now)
    internal fun warpChat(line: String, player: String, now: Long) {
        if (SafariMessages.summoningLeader(line) != null) summonedAt = now
        if (!SafariMessages.joinedBy(line, player)) return
        val summon = summonedAt ?: return
        summonedAt = null
        if (now - summon !in 0..WARP_WINDOW) return
        // The Safari join notice identifies the destination of the summon, even before the area is resolved.
        val run = current
        if (run == null) joinedByWarpAt = now else run.entry.warpedIn = true
    }
    internal fun disconnect(now: Long) {
        leave(now)
        summonedAt = null
        joinedByWarpAt = null
    }
    fun update(location: SafariLocation, biome: SafariBiome?, now: Long) {
        when (location) {
            SafariLocation.INSIDE -> { arrive(now); current!!.sampleBiome(now,biome); if (biome != null) current!!.visitBiome(biome,now) }
            SafariLocation.ENTRANCE, SafariLocation.OUTSIDE -> leave(now)
            SafariLocation.UNKNOWN -> Unit
        }
    }
    fun leave(now: Long) { current?.let { it.endedAt = now; last = it }; current = null; pendingArrival = null }

    private companion object {
        const val WARP_WINDOW = 10_000L
    }
}
