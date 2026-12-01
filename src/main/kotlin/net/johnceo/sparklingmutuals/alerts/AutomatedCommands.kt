package net.johnceo.sparklingmutuals.alerts

import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientPacketListener
import net.johnceo.sparklingmutuals.safari.SafariTracking

/** One shared interval, rather than separate per-feature throttles. */
class CommandSpacing<T> {
    private val pending=ArrayDeque<T>()
    private var last: Long?=null
    fun add(value: T) { pending.addLast(value) }
    fun next(now: Long): T? {
        if (pending.isEmpty() || !reserve(now)) return null
        return pending.removeFirst()
    }
    fun reserveIfEmpty(now: Long) = pending.isEmpty() && reserve(now)
    private fun reserve(now: Long): Boolean {
        if (last?.let { now - it < 500 } == true) return false
        last = now
        return true
    }
    fun clear() { pending.clear();last=null }
}

object AutomatedCommands {
    private data class Pending(val connection: ClientPacketListener,val command: String,val expires: Long,val run: Any?,val finder: Boolean=false,val guarded: Boolean=false,val guard: ()->Boolean={true},val sent: ()->Unit={},val dropped: ()->Unit={})
    private val queue=CommandSpacing<Pending>()
    fun send(connection: ClientPacketListener,command: String) {
        queue.add(Pending(connection,command,System.nanoTime()/1_000_000+5000,SafariTracking.ledger.current))
        tick(Minecraft.getInstance())
    }
    // Retain the warp on the run timer until it can actually send, so travel can still postpone it.
    internal fun tryWarp(connection: ClientPacketListener, ready: () -> Boolean): Boolean {
        if (!queue.reserveIfEmpty(System.nanoTime() / 1_000_000) || !ready()) return false
        connection.sendCommand("p warp")
        return true
    }
    /** Narrow opt-in exception: only active finder requests may invite or accept. */
    fun sendFinder(connection: ClientPacketListener, command: String, guard: ()->Boolean, dropped: ()->Unit={}, sent: ()->Unit) {
        require(Regex("p (?:invite|accept) [A-Za-z0-9_]{1,16}").matches(command))
        queue.add(Pending(connection,command,System.nanoTime()/1_000_000+5000,SafariTracking.ledger.current,finder=true,guard=guard,sent=sent,dropped=dropped))
    }
    /** A party notice is acknowledged only after the queued command is actually sent. */
    fun sendGuardedParty(connection:ClientPacketListener,message:String,guard:()->Boolean,sent:()->Unit,dropped:()->Unit) {
        queue.add(Pending(connection,"pc $message",System.nanoTime()/1_000_000+5000,SafariTracking.ledger.current,
            guarded=true,guard=guard,sent=sent,dropped=dropped))
        tick(Minecraft.getInstance())
    }
    fun tick(client: Minecraft) {
        if(client.connection==null) { reset();return }
        val now=System.nanoTime()/1_000_000
        val pending=queue.next(now) ?: return
        val allowed=when {
            pending.finder || pending.guarded -> client.player!=null && pending.guard()
            pending.command=="p warp" || pending.command=="p disband" || pending.command.startsWith("p kick ") ->
                net.johnceo.sparklingmutuals.config.ConfigManager.warpAlertsEnabled && !net.johnceo.sparklingmutuals.config.ConfigManager.leechMode
            pending.command.startsWith("p accept ") || pending.command=="p leave" -> net.johnceo.sparklingmutuals.config.ConfigManager.leechMode
            pending.command.startsWith("p ") && pending.command!="p list" ->
                net.johnceo.sparklingmutuals.config.ConfigManager.warpAlertsEnabled && !net.johnceo.sparklingmutuals.config.ConfigManager.leechMode
            else -> true
        }
        if(allowed && client.connection===pending.connection && now<=pending.expires && SafariTracking.ledger.current===pending.run)
            { pending.connection.sendCommand(pending.command);pending.sent() }
        else pending.dropped()
    }
    fun reset()=queue.clear()
}
