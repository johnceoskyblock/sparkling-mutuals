package net.johnceo.sparklingmutuals.compat

//? if >=26.3 {
/*import com.mojang.renderpearl.api.pipeline.DepthStencilState
import com.mojang.renderpearl.api.pipeline.CompareOp
import com.mojang.renderpearl.api.pipeline.ColorTargetState
import com.mojang.renderpearl.api.pipeline.BlendFunction
*///? } else {
import com.mojang.blaze3d.pipeline.DepthStencilState
import com.mojang.blaze3d.platform.CompareOp
//? }
//? if >=26.3 <26.4 {
/*import com.mojang.renderpearl.api.pipeline.RenderPipeline
*///? } else {
import com.mojang.blaze3d.pipeline.RenderPipeline
//? }
import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
//? if >=26.4 {
/*import net.fabricmc.fabric.api.client.rendering.v1.level.LevelSubmitContext as LevelRenderContext
*///? } else {
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
//? }
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents
import net.johnceo.sparklingmutuals.SparklingMutuals
import net.johnceo.sparklingmutuals.safari.esp.EspBoxLines
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
//? if >=26.4 {
/*import net.minecraft.client.renderer.pipeline.RenderPipelines
*///? } else {
import net.minecraft.client.renderer.RenderPipelines
//? }
import net.minecraft.client.renderer.rendertype.*
import net.minecraft.network.chat.Component
import net.minecraft.util.LightCoordsUtil
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import org.joml.Matrix4f

/** API changes only: all callers retain their world coordinates, colors and visibility rules. */
enum class WorldDepthMode { THROUGH_TERRAIN, OCCLUDED }

object WorldRenderCompat {
    fun contactLines(context:LevelRenderContext,type:RenderType,worldLines:List<net.johnceo.sparklingmutuals.safari.shots.preview.contacts.ContactLine>) {
        val client=Minecraft.getInstance();val world=client.level;val camera=client.gameRenderer.smCamera.position()
        val lines=worldLines.toList().flatMap { line ->
            if(!line.width.isFinite() || line.width<=0) emptyList() else WorldLineGeometry.segments(
                listOf(Vec3(line.from.x,line.from.y,line.from.z),Vec3(line.to.x,line.to.y,line.to.z)),camera).map{Triple(it,line.color,line.width)}
        }
        if(lines.isEmpty()) return
        geometry(context,type) { pose,vertices ->
            if(client.level!==world) return@geometry
            for((line,color,width) in lines) for(point in listOf(line.from,line.to))
                vertices.addVertex(pose,point.x.toFloat(),point.y.toFloat(),point.z.toFloat()).setColor(color)
                    .setNormal(pose,line.normal.x.toFloat(),line.normal.y.toFloat(),line.normal.z.toFloat()).setLineWidth(width)
        }
    }
    fun capsulePathType(name: String, depth: WorldDepthMode, afterShaders: Boolean = false): RenderType =
        createType(name, false, false, depth, afterShaders)

    fun snoozleWaypointType(): RenderType =
        createType("snoozle_wall_waypoints", false, false, WorldDepthMode.THROUGH_TERRAIN, false)

    fun honeyHiveWaypointType(): RenderType =
        createType("honeyhive_lines", false, false, WorldDepthMode.THROUGH_TERRAIN, false)

    fun renderType(name: String, filled: Boolean = false, cull: Boolean? = false, depth: WorldDepthMode = WorldDepthMode.OCCLUDED, afterShaders: Boolean = false): RenderType =
        createType(name, filled, cull, WorldDepthMode.OCCLUDED, afterShaders)

    private fun createType(name: String, filled: Boolean, cull: Boolean?, depth: WorldDepthMode, afterShaders: Boolean): RenderType {
        //? if >=26.4 {
        /*val vanilla = if (filled) RenderPipelines.debugPrimitive(RenderPipelines.DebugPrimitiveParameters(
            net.minecraft.client.renderer.pipeline.variant.DebugPrimitiveRenderPipelineVariant.QUADS, null))
        else RenderPipelines.lines(RenderPipelines.LinesParameters(
            net.minecraft.client.renderer.pipeline.variant.LineRenderPipelineVariant.TRANSLUCENT_NO_DEPTH_WRITE, null))
        val pipeline = object : RenderPipeline(SparklingMutuals.id("pipeline/$name"), vanilla.shaders,
            vanilla.shaderDefines, vanilla.bindGroupLayouts, vanilla.colorTargetStates.toTypedArray(),
            DepthStencilState(if (depth == WorldDepthMode.OCCLUDED) DepthStencilState.DEFAULT.depthTest() else CompareOp.ALWAYS_PASS, false),
            vanilla.polygonMode, cull ?: vanilla.isCull, vanilla.vertexFormatBindings.toTypedArray(),
            vanilla.primitiveTopology, vanilla.pushConstantSize()) {}
        *///? } else {
        val builder = RenderPipeline.builder(
            if (filled) RenderPipelines.DEBUG_FILLED_SNIPPET else RenderPipelines.LINES_SNIPPET)
            .withLocation(SparklingMutuals.id("pipeline/$name"))
            .withDepthStencilState(DepthStencilState(
                if (depth == WorldDepthMode.THROUGH_TERRAIN) CompareOp.ALWAYS_PASS else DepthStencilState.DEFAULT.depthTest(), false))
        // 26.3's line snippet leaves color targets to its caller; filled geometry already supplies one.
        //? if >=26.3 <26.4 {
        /*if (!filled) builder.withColorTargetState(ColorTargetState(BlendFunction.TRANSLUCENT))
        *///? }
        cull?.let { builder.withCull(it) }
        val pipeline = RenderPipelines.register(builder.build())
        //? }
        //? if >=26.4 {
        /*val setup = RenderSetup.nonOitBuilder(pipeline).setLayeringTransform(LayeringTransform.VIEW_OFFSET_Z_LAYERING)
        *///? } else {
        val setup = RenderSetup.builder(pipeline).setLayeringTransform(LayeringTransform.VIEW_OFFSET_Z_LAYERING)
        //? }
        // 26.3 routes feature geometry through the frame's render passes; output targets no longer exist.
        //? if <26.3 {
        setup.setOutputTarget(if (afterShaders) OutputTarget.MAIN_TARGET else OutputTarget.ITEM_ENTITY_TARGET)
        //? }
        return RenderType.create("sparkling-mutuals:$name", setup.createRenderSetup())
    }

    fun register(callback: (LevelRenderContext) -> Unit) {
        //? if >=26.2 {
        /*LevelRenderEvents.COLLECT_SUBMITS.register { callback(it) }
        *///? } else {
        LevelRenderEvents.AFTER_TRANSLUCENT_FEATURES.register { callback(it) }
        //? }
    }

    private fun geometry(context: LevelRenderContext, type: RenderType, draw: (PoseStack.Pose, VertexConsumer) -> Unit) {
        //? if >=26.2 {
        /*context.submitNodeCollector().submitCustomGeometry(context.poseStack(), type) { pose, vertices -> draw(pose, vertices) }
        *///? } else {
        val buffers = context.bufferSource()
        draw(context.poseStack().last(), buffers.getBuffer(type))
        //? }
    }

    fun flush(context: LevelRenderContext, type: RenderType) {
        //? if <26.2 {
        context.bufferSource().endBatch(type)
        //? }
    }

    fun box(context: LevelRenderContext, type: RenderType, worldBox: AABB, color: Int, width: Float = 2f) {
        val camera = Minecraft.getInstance().gameRenderer.smCamera.position()
        val b = worldBox.move(-camera.x, -camera.y, -camera.z)
        geometry(context, type) { pose, vertices ->
            EspBoxLines.edges(b.minX.toFloat(), b.minY.toFloat(), b.minZ.toFloat(), b.maxX.toFloat(), b.maxY.toFloat(), b.maxZ.toFloat()) { x, y, z, ex, ey, ez, axis ->
                val nx = if (axis == 0) 1f else 0f; val ny = if (axis == 1) 1f else 0f; val nz = if (axis == 2) 1f else 0f
                vertices.addVertex(pose, x, y, z).setColor(color).setNormal(pose, nx, ny, nz).setLineWidth(width)
                vertices.addVertex(pose, ex, ey, ez).setColor(color).setNormal(pose, nx, ny, nz).setLineWidth(width)
            }
        }
    }

    fun polyline(context: LevelRenderContext, type: RenderType, worldPoints: List<Vec3>, color: Int, width: Float = 2f) {
        if(!width.isFinite() || width<=0f) return
        val client=Minecraft.getInstance()
        val world=client.level
        val lines=WorldLineGeometry.segments(worldPoints,client.gameRenderer.smCamera.position())
        if(lines.isEmpty()) return
        geometry(context,type) { pose,vertices ->
            if(client.level !== world) return@geometry
            for(line in lines) for(point in listOf(line.from,line.to)) {
                vertices.addVertex(pose,point.x.toFloat(),point.y.toFloat(),point.z.toFloat()).setColor(color)
                    .setNormal(pose,line.normal.x.toFloat(),line.normal.y.toFloat(),line.normal.z.toFloat()).setLineWidth(width)
            }
        }
    }

    fun tile(context: LevelRenderContext, type: RenderType, x: Double, y: Double, z: Double, color: Int) {
        val camera = Minecraft.getInstance().gameRenderer.smCamera.position()
        val rx = (x - camera.x).toFloat(); val ry = (y - camera.y).toFloat(); val rz = (z - camera.z).toFloat()
        geometry(context, type) { pose, vertices ->
            for ((dx, dz) in listOf(0f to 0f, 0f to 1f, 1f to 1f, 1f to 0f))
                vertices.addVertex(pose, rx + dx, ry, rz + dz).setColor(color)
        }
    }

    fun label(context: LevelRenderContext, text: String, color: Int, x: Double, y: Double, z: Double, scale: Float,
        background: Int = 0x40000000, shadow: Boolean = false) {
        labelComponent(context,Component.literal(net.johnceo.sparklingmutuals.safari.ui.CritterNames.display(text)),color,x,y,z,scale,background,shadow)
    }

    fun snoozleWallLabel(context: LevelRenderContext, text: String, color: Int, pos: net.minecraft.core.BlockPos, scale: Float) {
        labelComponent(context, Component.literal(text), color, pos.x + .5, pos.y + 1.4, pos.z + .5,
            scale, 0x40000000, false, throughTerrain = true)
    }

    /** SafariUtils' fixed vanilla-size, full-bright marker titles; sparkling titles animate per character. */
    fun markerLabel(context: LevelRenderContext, text: String, color: Int, x: Double, y: Double, z: Double, sparkling: Boolean) {
        val shown=net.johnceo.sparklingmutuals.safari.ui.CritterNames.display(text)
        val component=Component.empty()
        val suffix=Regex(" [0-9]+m$").find(shown)?.value.orEmpty()
        val title=if(suffix.isEmpty())shown else shown.dropLast(suffix.length)
        if(sparkling) {
            val phase=(System.currentTimeMillis()%4000L)/4000f
            title.forEachIndexed { index, ch ->
                val rgb=java.awt.Color.HSBtoRGB((phase+index*.035f)%1f,.55f,1f) and 0xFFFFFF
                component.append(Component.literal(ch.toString()).withStyle {it.withColor(rgb)})
            }
        } else component.append(title)
        if(suffix.isNotEmpty())component.append(Component.literal(suffix).withStyle {it.withColor(0xAAAAAA)})
        labelComponent(context,component,if(sparkling) -1 else color,x,y,z,.025f,0x40000000,false)
    }

    private fun labelComponent(context: LevelRenderContext, shown: Component, color: Int, x: Double, y: Double, z: Double,
        scale: Float, background: Int, shadow: Boolean, throughTerrain: Boolean = false) {
        val client = Minecraft.getInstance()
        if (!throughTerrain && !net.johnceo.sparklingmutuals.safari.visibility.LocalVisibility.position(Vec3(x,y,z), client)) return
        val displayMode = if (throughTerrain) Font.DisplayMode.SEE_THROUGH else Font.DisplayMode.NORMAL
        val camera = client.gameRenderer.smCamera
        val pos = camera.position()
        val poses = context.poseStack()
        poses.pushPose()
        poses.translate(x - pos.x, y - pos.y, z - pos.z)
        //? if >=26.3 {
        /*poses.rotate(camera.rotation())
        *///? } else {
        poses.mulPose(camera.rotation())
        //? }
        poses.scale(scale, -scale, scale)
        //? if >=26.2 {
        /*context.submitNodeCollector().submitText(poses, -client.font.width(shown) / 2f, 0f,
            shown.visualOrderText, shadow, displayMode,
            LightCoordsUtil.FULL_BRIGHT, color, background, 0)
        *///? } else {
        client.font.drawInBatch(shown.visualOrderText, -client.font.width(shown) / 2f, 0f, color, shadow,
            Matrix4f(poses.last().pose()), context.bufferSource(), displayMode, background, LightCoordsUtil.FULL_BRIGHT)
        //? }
        poses.popPose()
    }
}
