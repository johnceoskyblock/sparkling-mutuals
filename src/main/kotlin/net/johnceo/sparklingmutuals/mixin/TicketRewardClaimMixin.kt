package net.johnceo.sparklingmutuals.mixin

import net.johnceo.sparklingmutuals.contest.TicketRewardReminder
import net.minecraft.client.multiplayer.MultiPlayerGameMode
import net.minecraft.world.entity.player.Player
import net.minecraft.world.inventory.ContainerInput
import org.spongepowered.asm.mixin.Mixin
import org.spongepowered.asm.mixin.injection.At
import org.spongepowered.asm.mixin.injection.Inject
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo

/** Read-only observation of a player's own contest-menu click. */
@Mixin(MultiPlayerGameMode::class)
class TicketRewardClaimMixin {
 @Inject(method=["handleContainerInput"],at=[At("HEAD")])
 private fun observe(containerId:Int,slotId:Int,button:Int,input:ContainerInput,player:Player,info:CallbackInfo) {
  TicketRewardReminder.beforeContainerInput(containerId,slotId)
 }
}
