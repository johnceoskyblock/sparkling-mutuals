package net.johnceo.sparklingmutuals.safari.structures

import net.johnceo.sparklingmutuals.config.ConfigManager
import net.johnceo.sparklingmutuals.config.BiomeObjectiveConfig

import net.johnceo.sparklingmutuals.compat.*
//? if >=26.4 {
/*import net.fabricmc.fabric.api.client.rendering.v1.level.LevelSubmitContext as LevelRenderContext
*///? } else {
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
//? }
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents
import net.fabricmc.fabric.api.event.player.AttackBlockCallback
import net.fabricmc.fabric.api.event.player.UseBlockCallback
import net.johnceo.sparklingmutuals.config.AppearanceConfig
import net.johnceo.sparklingmutuals.config.SafariEspConfig
import net.johnceo.sparklingmutuals.safari.SafariAssist
import net.johnceo.sparklingmutuals.safari.SafariBiome
import net.johnceo.sparklingmutuals.safari.SafariSparklingMode
import net.johnceo.sparklingmutuals.safari.SafariTracking
import net.johnceo.sparklingmutuals.safari.completion.SafariFullClear
import net.johnceo.sparklingmutuals.safari.completion.SafariHelperRules
import net.minecraft.client.Minecraft
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.world.InteractionResult
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Blocks
import org.slf4j.LoggerFactory

/** Forest's fixed nest survey and waypoints; observe loaded blocks without requesting chunks. */
object BeeNests {
    private val survey = BeeNestSurvey()
    private val positions = BeeNestSurvey.positions.associateWith { (x, y, z) -> BlockPos(x, y, z) }
    private var ticks = 0
    private var renderCallbacks = 0L
    private var lastRenderedMarkers = 0
    private val logger = LoggerFactory.getLogger("sparkling-mutuals/nests")
    private val handledByParty get() = SafariTracking.ledger.current?.let {
        if (SafariFullClear.mode == net.johnceo.sparklingmutuals.safari.SafariMode.FULL_CLEAR) it.nestCaptureQuotaMet || it.trustLateForestNestReport
        else it.partyNestsHandled
    } == true
    val unpunchedCount get() = if (handledByParty) 0 else survey.remaining.size
    val objectiveUnpunchedCount get() = unpunchedCount
    val punchedCount get() = survey.resolvedNestCount
    val nestCount get() = survey.nestCount
    val allChecked get() = survey.allChecked
    val locallyResolved get() = survey.locallyResolved
    fun sharedResolved(positions: Collection<Triple<Int,Int,Int>>) { positions.forEach(survey::acceptResolved);syncRun() }
    private val lines = WorldRenderCompat.renderType("nests", cull = null)
    private val snoozleLines by lazy(WorldRenderCompat::snoozleWaypointType)

    fun register() {
        AttackBlockCallback.EVENT.register { _, level, _, pos, _ ->
            clicked(level, pos)
            InteractionResult.PASS
        }
        UseBlockCallback.EVENT.register { _, level, _, hit ->
            clicked(level, hit.blockPos)
            InteractionResult.PASS
        }
        WorldRenderCompat.register(::render)
    }
    private fun clicked(level: Level, pos: BlockPos) {
        if (!level.isClientSide || !SafariAssist.inSafari || SafariTracking.ledger.current == null ||
            !level.isLoaded(pos) || !level.getBlockState(pos).`is`(Blocks.BEE_NEST)) return
        val site = Triple(pos.x, pos.y, pos.z)
        survey.observe(site, NestBlock.NEST)
        survey.punch(site)
        syncRun()
    }
    private fun syncRun() {
        if(SafariTracking.ledger.current?.trustLateForestNestReport == true) survey.acceptPartyClear()
        SafariTracking.ledger.current?.updateNestEvidence(survey.allChecked, survey.resolvedNestCount,
            survey.nestCount, survey.unverified.size)
    }
    fun tick(client: Minecraft) {
        val level = client.level ?: return
        if (!SafariAssist.inSafari || SafariTracking.ledger.current == null) return
        // The server may send Forest chunks before the player's Forest area is mapped.
        // Inspect their actual data immediately on arrival, then every half second.
        if (ticks++ % 10 != 0) return
        survey.scan { site ->
            val pos = positions.getValue(site)
            if (!level.isLoaded(pos)) return@scan null
            val block = level.getBlockState(pos)
            when {
                block.`is`(Blocks.BEE_NEST) -> NestBlock.NEST
                block.`is`(Blocks.BEEHIVE) -> NestBlock.HIVE
                else -> NestBlock.UNKNOWN
            }
        }
        syncRun()
    }
    private fun render(context: LevelRenderContext) {
        renderCallbacks++
        lastRenderedMarkers = 0
        val client = Minecraft.getInstance()
        val level = client.level ?: return
        if (ConfigManager.hideCritterEsp() || client.player == null || client.options.smHideGui || !SafariAssist.visualsActive(client)) return
        val camera = client.gameRenderer.smCamera.position()
        val showWalls = SafariAssist.biome == SafariBiome.CAVERN
        val markers = when {
            (SafariAssist.biome == SafariBiome.FOREST || SafariHelperRules.alwaysOnHoneybugNests() ||
                !SafariEspConfig.groups.getValue("forest").onlyInBiome) &&
                SafariEspConfig.styledHighlight("Honeybug") && SafariEspConfig.groups.getValue("forest").enabled &&
                SafariHelperRules.showNests(SafariFullClear.mode, SafariTracking.ledger.current, SafariSparklingMode.state) ->
                survey.waypoints(SafariHelperRules.showNests(SafariFullClear.mode,
                    SafariTracking.ledger.current, SafariSparklingMode.state),
                    ignoreBiomeClear = SafariHelperRules.alwaysOnHoneybugNests()).mapNotNull { waypoint ->
                    val pos = positions.getValue(waypoint.position)
                    val loaded = level.isLoaded(pos)
                    if (!waypoint.nest || !loaded || !level.getBlockState(pos).`is`(Blocks.BEE_NEST) ||
                        !net.johnceo.sparklingmutuals.safari.visibility.LocalVisibility.block(pos, client)) null
                    else Triple(pos, when {
                        !waypoint.nest -> "Survey site ${pos.x} ${pos.y} ${pos.z}"
                        !loaded -> "Nest (load area)"
                        else -> "Nest"
                    }, if (waypoint.nest) SafariEspConfig.rgb(AppearanceConfig.nestColor) else 0xFFAAAAAA.toInt())
                }
            showWalls &&
                SafariHelperRules.highlightSource("Snoozle", SafariFullClear.mode, SafariTracking.ledger.current, SafariSparklingMode.state) ->
                SafariStructures.intactWalls.filter { level.isLoaded(it) && !level.getBlockState(it).isAir &&
                    it.distToCenterSqr(camera) < 40000 }.map { Triple(it, "Snoozle wall", SafariEspConfig.rgb(AppearanceConfig.snooperColor)) }
            else -> emptyList()
        }
        lastRenderedMarkers = markers.size
        if (markers.isEmpty()) return
        val lineType = if (showWalls) snoozleLines else lines
        for ((pos, _, color) in markers) {
            WorldRenderCompat.box(context, lineType, net.minecraft.world.phys.AABB(
                pos.x - .005, pos.y - .005, pos.z - .005, pos.x + 1.005, pos.y + 1.005, pos.z + 1.005), color, 3f)
        }
        WorldRenderCompat.flush(context, lineType)
        for ((pos, label, color) in markers) {
            val text = "$label · ${kotlin.math.sqrt(pos.distToCenterSqr(camera)).toInt()}m"
            if (showWalls) WorldRenderCompat.snoozleWallLabel(context, text, color, pos, SafariEspConfig.labelWorldScale)
            else WorldRenderCompat.label(context, text, color, pos.x + .5, pos.y + 1.4, pos.z + .5, SafariEspConfig.labelWorldScale)
        }
    }
    /** Explain the block-data -> survey -> helper -> render boundaries without assuming a GPU failure. */
    fun debug(client: Minecraft) {
        val level = client.level ?: return
        val run = SafariTracking.ledger.current
        logger.info("Nest diagnostics: safari={} biome={} activeRun={} mode={} partyReady={} partyNeedsHoneybug={} helper={} hideGui={} callbacks={} lastMarkers={} knownNests={} unpunched={} unknown={} checked={} captures={} personal={} target={}",
            SafariAssist.inSafari, SafariAssist.biome, run != null, SafariFullClear.mode, SafariSparklingMode.state.ready,
            SafariSparklingMode.state.needs("Honeybug"), SafariHelperRules.showNests(SafariFullClear.mode, run, SafariSparklingMode.state),
            client.options.smHideGui, renderCallbacks, lastRenderedMarkers, survey.nestCount, survey.remaining.size,
            survey.unverified.size, survey.allChecked, run?.count("Honeybug"), run?.personalCount("Honeybug"), run?.honeybugCaptureTarget)
        positions.forEach { (site, pos) ->
            val loaded = level.isLoaded(pos)
            logger.info("Nest site {} loaded={} block={} classification={} pending={}", site, loaded,
                if (loaded) BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).block) else "unavailable",
                survey.classification(site), site in survey.remaining)
        }
    }
    fun reset() { survey.reset(); ticks = 0; renderCallbacks = 0; lastRenderedMarkers = 0 }
}
