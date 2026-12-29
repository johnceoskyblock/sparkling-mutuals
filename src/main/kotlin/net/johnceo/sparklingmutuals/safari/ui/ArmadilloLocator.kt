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
        Area("Low 1", Vec3(-103.0, 57.0, 63.0)),
        Area("Low 2", Vec3(-111.0, 54.0, 81.0)),
        Area("Low 3", Vec3(-132.0, 54.0, 82.0)),
        Area("Cart 1", Vec3(-129.0, 81.0, 34.0)),
        Area("Cart 2", Vec3(-99.0, 95.0, 20.0)),
        Area("Fish 1", Vec3(-61.0, 86.0, 81.0)),
        Area("Fish 2", Vec3(-73.0, 86.0, 91.0)),
        Area("Back 1", Vec3(-140.0, 90.0, 68.0), 10.0),
        Area("Back 2", Vec3(-154.0, 82.0, 58.0), 10.0),
        Area("Underground", Vec3(-95.98, 39.0, 76.84)),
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
        HudRow("Cart 2", "Wheat", valueColor = foodColor(ScrappyFood.WHEAT), complete = true, preserveValueColor = true),
        HudRow("Back 1", "Fish", valueColor = foodColor(ScrappyFood.FISH), icon = null, preserveValueColor = true),
        HudRow("Fish 2", "Food unknown", valueColor = HudRow.GRAY, icon = null),
    ))
}
