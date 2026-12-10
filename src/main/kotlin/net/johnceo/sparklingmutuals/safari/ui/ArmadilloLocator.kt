package net.johnceo.sparklingmutuals.safari.ui

import java.util.UUID
import net.johnceo.sparklingmutuals.hud.HudPanel
import net.johnceo.sparklingmutuals.hud.HudRow
import net.johnceo.sparklingmutuals.safari.esp.ScrappyFood
import net.minecraft.world.phys.Vec3
import net.johnceo.sparklingmutuals.config.SafariEspConfig
import net.minecraft.world.entity.Entity

internal object ArmadilloAreas {
    private data class Area(val name: String, val center: Vec3, val radius: Double = 5.0) {
        fun distanceSquared(position: Vec3) = center.distanceToSqr(position)
    }

    private val areas = listOf(
        Area("Top Hill", Vec3(-98.93, 95.0, 21.21)),
        Area("Near Right Lake", Vec3(-129.81, 81.0, 34.66)),
        Area("Back", Vec3(-147.24, 84.0, 62.52), 10.0),
        Area("Back", Vec3(-140.5, 90.5, 68.5), 10.0),
        Area("Ground", Vec3(-130.55, 54.0, 81.12)),
        Area("Ground", Vec3(-112.42, 54.0, 80.82)),
        Area("Ground", Vec3(-103.10, 57.0, 63.28)),
        Area("Underground", Vec3(-95.98, 39.0, 76.84)),
        Area("Left Side Lake", Vec3(-62.22, 86.0, 80.64)),
        Area("Left Side Lake", Vec3(-73.30, 86.0, 91.49)),
    )

    fun nameAt(position: Vec3): String? = areas
        .filter { it.distanceSquared(position) <= it.radius * it.radius }
        .minByOrNull { it.distanceSquared(position) }?.name
}

/** Run-local sightings, with coordinates retained for unmapped areas. */
internal object ArmadilloLocator {
    private data class Spot(val position: Vec3, val area: String?)
    private val spots = linkedMapOf<UUID, Spot>()

    fun observe(entity: Entity) {
        val existing = spots[entity.uuid]
        if (existing?.area != null || (existing == null && spots.size >= 3)) return
        val position = entity.position()
        val area = ArmadilloAreas.nameAt(position)
        if (existing == null || area != null) spots[entity.uuid] = Spot(existing?.position ?: position, area)
    }

    fun reset() = spots.clear()

    fun panel(count: Int, showFood: Boolean, food: (UUID) -> ScrappyFood?, caught: (UUID) -> Boolean): HudPanel {
        val rows = spots.entries.sortedWith(compareBy({ it.value.position.x }, { it.value.position.y }, { it.value.position.z })).map { (id, spot) ->
            val pos = net.minecraft.core.BlockPos.containing(spot.position)
            val requiredFood = if (showFood) food(id) else null
            val complete = caught(id)
            HudRow(
                label = spot.area ?: "${pos.x}, ${pos.y}, ${pos.z}",
                value = if (showFood) requiredFood?.label ?: "Food unknown" else null,
                color = if (complete) HudRow.GRAY else HudRow.WHITE,
                valueColor = requiredFood?.let(::foodColor) ?: HudRow.GRAY,
                preserveValueColor = requiredFood != null,
                icon = null,
                complete = if (complete) true else null,
            )
        }
        return HudPanel("Armadillos ${count.coerceIn(0, 3)}/3", rows = rows.ifEmpty {
            listOf(HudRow("No spots detected", color = HudRow.GRAY, icon = null))
        })
    }

    private fun foodColor(food: ScrappyFood) = SafariEspConfig.rgb(SafariEspConfig.scrappyFoodColors.getValue(food))

    fun preview() = HudPanel("Armadillos 1/3", rows = listOf(
        HudRow("Top Hill", "Wheat", valueColor = foodColor(ScrappyFood.WHEAT), complete = true, preserveValueColor = true),
        HudRow("Back", "Fish", valueColor = foodColor(ScrappyFood.FISH), icon = null, preserveValueColor = true),
        HudRow("Left Side Lake", "Food unknown", valueColor = HudRow.GRAY, icon = null),
    ))
}
