package net.johnceo.sparklingmutuals.contest

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements
import net.johnceo.sparklingmutuals.JoinWelcomeState
import net.johnceo.sparklingmutuals.SparklingMutuals
import net.johnceo.sparklingmutuals.compat.*
import net.johnceo.sparklingmutuals.config.AppearanceConfig
import net.johnceo.sparklingmutuals.hud.*
import net.johnceo.sparklingmutuals.skyblock.market.SaleProfileEvidence
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.core.component.DataComponents
import net.minecraft.world.entity.player.Inventory
import kotlin.math.min

/** Passive menu observer shared by all editions. Never opens a menu or claims rewards. */
object TicketRewardReminder {
    private val state = TicketRewardCapacity()
    private var account: String? = null
    private var connection: Any? = null
    private var profile: String? = null
    private var nearUntil = 0L
    private var nextPoll = 0L
    private fun now() = System.nanoTime() / 1_000_000

    fun register() {
        ClientTickEvents.END_CLIENT_TICK.register(::tick)
        ClientReceiveMessageEvents.GAME.register { message, overlay ->
            val client = Minecraft.getInstance()
            if (!overlay && context(client)) {
                syncIdentity(client)
                if (SaleProfileEvidence.changing(message.string)) reset()
                SaleProfileEvidence.profile(message)?.let { selected ->
                    if (profile != null && profile != selected) reset()
                    profile = selected
                }
            }
        }
        HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT, SparklingMutuals.id("ticket_rewards")) { graphics, _ -> render(graphics) }
    }

    private fun context(client: Minecraft) = client.player != null && client.connection != null &&
        JoinWelcomeState.hypixel(client.currentServer?.ip) && SkyblockSidebar.inSkyblock(client)

    private fun reset() { state.reset(); nearUntil = 0; nextPoll = 0; profile = null }
    private fun syncIdentity(client: Minecraft) {
        val selected = client.player?.uuid?.toString()
        if (connection !== client.connection || account != selected) {
            reset(); account = selected; connection = client.connection
        }
    }

    private fun tick(client: Minecraft) {
        syncIdentity(client)
        if (!context(client)) { reset(); return }
        val time = now()
        if (time < nextPoll) return
        nextPoll = time + 500
        val screen = client.smScreen as? AbstractContainerScreen<*> ?: return
        // The strongly identified summary item is authoritative; blank/loading reward slots are not.
        val counts = screen.menu.slots.asSequence().filter { it.container !is Inventory && it.index in 0..53 }
            .mapNotNull { slot -> TicketRewardCapacity.count(slot.item.hoverName.string,
                slot.item.get(DataComponents.LORE)?.lines().orEmpty().map { it.string }) }.toList()
        val notice = state.observe(counts.singleOrNull()) ?: return
        nearUntil = if (notice == TicketRewardCapacity.Level.NEAR) time + 5000 else 0
        val text = if (notice == TicketRewardCapacity.Level.FULL) "§cTicket rewards full—claim your tickets!"
            else "§eTicket rewards nearly full (${state.count}/28)—claim your tickets!"
        client.player?.sendSystemMessage(net.johnceo.sparklingmutuals.LocalChat.component("§6[SM] $text"))
    }

    private fun render(graphics: GuiGraphicsExtractor) {
        val client = Minecraft.getInstance()
        if (!context(client) || connection !== client.connection || account != client.player?.uuid?.toString() ||
            client.options.smHideGui || client.smScreen is ContestGui) return
        val full = state.level == TicketRewardCapacity.Level.FULL
        if (!full && (state.level != TicketRewardCapacity.Level.NEAR || now() >= nearUntil)) return
        val panel = HudPanel(if (full) "Ticket rewards full—claim your tickets!" else "Ticket rewards nearly full",
            if (full) 0xFFFF5555.toInt() else 0xFFFFFF55.toInt(),
            listOf(HudRow("Unclaimed rewards", "${state.count}/28", icon = null)), titleIcon = null)
        val style = AppearanceConfig.panels.getValue("miria")
        val width = panel.width(HudFonts.font::width, style)
        val scale = min(1f, (client.window.guiScaledWidth - 12).coerceAtLeast(1).toFloat() / width)
        panel.draw(graphics, ((client.window.guiScaledWidth - width * scale) / 2).toInt(), 30, scale, style)
    }
}
