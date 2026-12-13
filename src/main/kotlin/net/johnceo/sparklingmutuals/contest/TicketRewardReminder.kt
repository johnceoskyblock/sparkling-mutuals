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

/** Passive menu observer shared by all editions. Never opens a menu or claims rewards. */
object TicketRewardReminder {
    private val ledger = TicketRewardLedger()
    private val claimMenu = RewardClaimMenu()
    private val summaryObservation = RewardSummaryObservation()
    private val store by lazy { net.johnceo.sparklingmutuals.skyblock.market.SavedHuntingBoxStore(net.johnceo.sparklingmutuals.config.ConfigStorage.directory.resolve("sparkling-mutuals-contest-rewards.json")) }
    private var loaded = false
    private var saved = ""
    private var lastBroadcast: String? = null
    private var pendingBroadcast: String? = null
    private var broadcastFull = false
    internal fun needsProfile():Boolean { load();return ledger.needsIdentity() }
    private fun load() { if(!loaded){loaded=true;saved=store.read();ledger.restore(saved)} }
    private fun save() { val raw=ledger.export();if(raw!=saved && store.write(raw))saved=raw }
    private fun notice(client:Minecraft, level:TicketRewardCapacity.Level?, time:Long) {
        if(level==null)return
        nearUntil=if(level==TicketRewardCapacity.Level.NEAR)time+5000 else 0
        val text=if(level==TicketRewardCapacity.Level.FULL) "§cTicket rewards full—claim your tickets!" else "§eTicket rewards nearly full (${ledger.count()}/28)—claim your tickets!"
        client.player?.sendSystemMessage(net.johnceo.sparklingmutuals.LocalChat.component("§6[SM] $text"))
    }
    private val partyStatus = RewardPartyStatus()
    internal fun partyReport(id: String, full: Boolean, roster: Set<String>) { partyStatus.observe(id, full, roster) }
    fun partyWaiting(client: Minecraft): List<String> {
        val self=client.player?.uuid?.toString() ?: return emptyList()
        if(!net.johnceo.sparklingmutuals.party.PartyManager.hasInfo || !net.johnceo.sparklingmutuals.party.PartyManager.isLeader(self)) return emptyList()
        val roster=net.johnceo.sparklingmutuals.party.PartyManager.withLocal(self)?.mapTo(HashSet(), net.johnceo.sparklingmutuals.safari.SafariEntryPresence::normalize) ?: return emptyList()
        val localFull=ledger.count()?.let { it>=28 }
        return partyStatus.waiting(roster,net.johnceo.sparklingmutuals.safari.SafariEntryPresence.normalize(self),localFull).toList()
    }

    private var account: String? = null
    private var connection: Any? = null
    private var profile: String? = null
    private var claimHeaderUntil = Long.MIN_VALUE
    private var nearUntil = 0L
    private var nextPoll = 0L
    private fun now() = System.nanoTime() / 1_000_000

    fun register() {
        ClientTickEvents.END_CLIENT_TICK.register(::tick)
        ClientReceiveMessageEvents.GAME.register { message, overlay ->
            val client = Minecraft.getInstance()
            if (!overlay && context(client)) {
                syncIdentity(client)
                val lines=net.johnceo.sparklingmutuals.safari.SafariRules.strip(message.string).lines().map(String::trim)
                val resultWindow=RewardResultMessage.window(java.time.LocalDateTime.now())
                val resultScore=lines.firstNotNullOfOrNull(RewardResultMessage::score)
                if(profile!=null && resultWindow!=null && resultScore!=null && resultScore>=50) {
                    ledger.observeScore(resultWindow,resultScore)
                    notice(client,ledger.finish(resultWindow),now());save();broadcast(client)
                }
                if(lines.any { it=="STARLYN CONTEST REWARDS CLAIMED" }) {
                    claimHeaderUntil=now()+3000
                    claimMenu.confirmBulk(now(),ledger.count())?.let { count ->
                        val window=ContestTracker.absoluteWindow(java.time.LocalDateTime.now())
                        notice(client,ledger.observeMenu(count,window,ContestTracker.betweenContests()),now());save();broadcast(client)
                    }
                }
                if(now()<=claimHeaderUntil && lines.any { it.matches(Regex("^» Miria Contest on .{1,80}$")) }) {
                    claimHeaderUntil=Long.MIN_VALUE
                    claimMenu.confirmSingle(now(),ledger.count())?.let { count ->
                        val window=ContestTracker.absoluteWindow(java.time.LocalDateTime.now())
                        notice(client,ledger.observeMenu(count,window,ContestTracker.betweenContests()),now());save();broadcast(client)
                    }
                }
                if (SaleProfileEvidence.changing(message.string)) reset()
                SaleProfileEvidence.profile(message)?.let { selected ->
                    if (profile != null && profile != selected) reset()
                    profile = selected
                    net.johnceo.sparklingmutuals.honeyhives.HoneyHives.confirmProfile(client,selected)
                    val owner=account?.replace("-", "")?.lowercase()
                    if(owner!=null){load();ledger.select("$owner.$selected",promoteTemporary=true);save()}
                }
            }
        }
        //? if >=26.4 {
        /*HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT, SparklingMutuals.id("ticket_rewards")) { graphics -> render(graphics) }
        *///? } else {
        HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT, SparklingMutuals.id("ticket_rewards")) { graphics, _ -> render(graphics) }
        //? }
    }

    private fun context(client: Minecraft) = client.player != null && client.connection != null &&
        JoinWelcomeState.hypixel(client.currentServer?.ip) && SkyblockSidebar.inSkyblock(client)

    private fun reset() { ledger.disconnect(); claimMenu.reset(); summaryObservation.reset(); claimHeaderUntil=Long.MIN_VALUE; nearUntil = 0; nextPoll = 0; profile = null }
    private fun syncIdentity(client: Minecraft) {
        val selected = client.player?.uuid?.toString()
        if (connection !== client.connection || selected != null && account != selected) {
            if(selected != null && account != null && account != selected){partyStatus.clear();lastBroadcast=null;broadcastFull=false}
            pendingBroadcast=null
            reset(); if(selected!=null)account=selected; connection = client.connection
        }
    }

    private fun tick(client: Minecraft) {
        syncIdentity(client)
        if (!context(client)) { reset(); return }
        val time = now()
        if (time < nextPoll) return
        nextPoll = time + 500
        client.player?.uuid?.toString()?.let { self ->
            net.johnceo.sparklingmutuals.party.PartyManager.withLocal(self)
                ?.mapTo(HashSet(),net.johnceo.sparklingmutuals.safari.SafariEntryPresence::normalize)
                ?.let(partyStatus::full)
        }
        load()
        if(profile==null) net.johnceo.sparklingmutuals.skyblock.market.ShardSaleGuidance.confirmedProfile(client)?.let { selected ->
            profile=selected
            net.johnceo.sparklingmutuals.honeyhives.HoneyHives.confirmProfile(client,selected)
            account?.replace("-", "")?.lowercase()?.let { ledger.select("$it.$selected",promoteTemporary=true) }
        }
        val expectedScope=net.johnceo.sparklingmutuals.honeyhives.HoneyHiveRules.scope(account?.replace("-", ""),profile)
        if(expectedScope!=null) ContestTracker.rewardScoreObservation(expectedScope)?.let { (window,score)->ledger.observeScore(window,score) }
        val window=ContestTracker.absoluteWindow(java.time.LocalDateTime.now())
        notice(client,ledger.advance(window,ContestTracker.betweenContests()),time)
        val screen = client.smScreen as? AbstractContainerScreen<*>
        if(screen!=null) {
            val counts = screen.menu.slots.asSequence().filter { it.container !is Inventory && it.index in 0..53 }
                .mapNotNull { slot -> TicketRewardCapacity.count(slot.item.hoverName.string,
                    slot.item.get(DataComponents.LORE)?.lines().orEmpty().map { it.string }) }.toList()
            summaryObservation.observe(screen,counts.singleOrNull())?.let { notice(client,ledger.observeMenu(it,window,ContestTracker.betweenContests()),time) }
            if(screen.title.string.trim()=="Your Contests") {
                val (valid,heads)=claimSnapshot(screen)
                claimMenu.observe(screen.menu.containerId,heads,ledger.count(),valid,time)?.let {
                    notice(client,ledger.observeMenu(it,window,ContestTracker.betweenContests()),time)
                }
            } else claimMenu.leaveMenu()
        } else { claimMenu.leaveMenu();summaryObservation.reset() }
        save()
        broadcast(client)
    }
    private val claimIndices=(1..4).flatMap { row -> (1..7).map { col -> row*9+col } }.toSet()
    private fun claimSnapshot(screen:AbstractContainerScreen<*>):Pair<Boolean,Int> {
        val slots=screen.menu.slots.filter { it.container !is Inventory && it.index in 0..53 }.associateBy { it.index }
        val bulk=slots[50]?.item
        val bulkValid=bulk != null && bulk.`is`(net.minecraft.world.item.Items.GOLD_BLOCK) &&
            net.johnceo.sparklingmutuals.safari.SafariRules.strip(bulk.hoverName.string).trim()=="Bulk Claim"
        val items=claimIndices.mapNotNull { slots[it]?.item }
        fun rewardHead(stack:net.minecraft.world.item.ItemStack)=stack.`is`(net.minecraft.world.item.Items.PLAYER_HEAD) &&
            RewardClaimMenu.isRewardHead(stack.get(DataComponents.LORE)?.lines().orEmpty().map { it.string })
        return (bulkValid && items.size==28 && items.all { it.isEmpty || rewardHead(it) }) to items.count(::rewardHead)
    }
    /** Record the fully visible pre-click baseline; a click alone never counts as a claim. */
    fun beforeContainerInput(containerId:Int,slotId:Int) {
        val client=Minecraft.getInstance();if(!context(client))return
        val screen=client.smScreen as? AbstractContainerScreen<*> ?: return
        if(screen.title.string.trim()!="Your Contests" || screen.menu.containerId!=containerId)return
        val slot=screen.menu.slots.getOrNull(slotId) ?: return
        if(slot.container is Inventory || slot.index !in claimIndices && slot.index!=50)return
        if(slot.index in claimIndices && !slot.item.`is`(net.minecraft.world.item.Items.PLAYER_HEAD))return
        val (valid,heads)=claimSnapshot(screen)
        claimMenu.anchor(containerId,heads,ledger.count(),valid,now(),single=slot.index in claimIndices)
    }
    private fun broadcast(client:Minecraft) {
        val self=client.player?.uuid?.toString() ?: return
        val roster=net.johnceo.sparklingmutuals.party.PartyManager.withLocal(self) ?: return
        if(roster.size<=1){lastBroadcast=null;broadcastFull=false;return}
        val count=ledger.count() ?: return
        val full=count>=28
        if(!full && !broadcastFull && !ledger.clearOwed())return
        val signature=roster.sorted().joinToString(",")+":"+full
        if(signature==lastBroadcast || pendingBroadcast!=null)return
        val body=if(full)RewardPartyStatus.FULL else RewardPartyStatus.CLEAR
        val expectedConnection=client.connection
        pendingBroadcast=signature
        val queued=net.johnceo.sparklingmutuals.party.PartyManager.sendTrackedPartyChat(client,body,
            guard={
                val current=net.johnceo.sparklingmutuals.party.PartyManager.withLocal(self)
                client.connection===expectedConnection && current==roster && ledger.count()?.let { (it>=28)==full }==true
            },
            sent={if(pendingBroadcast==signature){pendingBroadcast=null;lastBroadcast=signature;broadcastFull=full;if(!full){ledger.markClearSent();save()}}},
            dropped={if(pendingBroadcast==signature)pendingBroadcast=null})
        if(!queued && pendingBroadcast==signature)pendingBroadcast=null
    }

    internal fun preview() = panel(false,27)
    private fun panel(full:Boolean,count:Int) = HudPanel(if (full) "Ticket rewards full—claim your tickets!" else "Ticket rewards nearly full",
        if (full) 0xFFFF5555.toInt() else 0xFFFFFF55.toInt(),
        listOf(HudRow("Unclaimed rewards", "$count/28", icon = null)), titleIcon = null)

    private fun render(graphics: GuiGraphicsExtractor) {
        val client = Minecraft.getInstance()
        if (!context(client) || connection !== client.connection || account != client.player?.uuid?.toString() ||
            client.options.smHideGui || client.smScreen is ContestGui) return
        val full = ledger.level() == TicketRewardCapacity.Level.FULL
        if (!full && (ledger.level() != TicketRewardCapacity.Level.NEAR || now() >= nearUntil)) return
        val panel = panel(full,ledger.count() ?: return)
        val style = AppearanceConfig.panels.getValue("miria")
        val width = panel.width(HudFonts.font::width, style)
        val layout=SafariHud.TICKET_REWARDS.layout
        val screenWidth=client.window.guiScaledWidth
        val screenHeight=client.window.guiScaledHeight
        val bounds=layout.renderBounds(screenWidth,screenHeight,width,panel.height)
        panel.draw(graphics,bounds.x,bounds.y,layout.renderScale(screenWidth,screenHeight,width,panel.height),style)
    }
}
