package net.johnceo.sparklingmutuals.safari.automation

import net.johnceo.sparklingmutuals.compat.smScreen
import net.johnceo.sparklingmutuals.config.ConfigManager
import net.johnceo.sparklingmutuals.safari.SafariAssist
import net.johnceo.sparklingmutuals.safari.SafariBiome
import net.johnceo.sparklingmutuals.safari.esp.SafariEspRules
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.InBedChatScreen

internal object GazerAutoLeave {
    private var handled: InBedChatScreen? = null

    fun tick(client: Minecraft) {
        val screen = client.smScreen as? InBedChatScreen
        if (screen == null) {
            handled = null
            return
        }
        if (handled === screen || !ConfigManager.autoLeaveGazerBed || !SafariAssist.visualsActive(client)) return
        val player = client.player?.takeIf { it.isSleeping } ?: return
        val bed = player.sleepingPos.orElse(null) ?: return
        if (SafariEspRules.biomeAt(bed.x.toDouble(), bed.z.toDouble()) != SafariBiome.HAUNTED) return
        handled = screen
        screen.onClose()
    }
}
