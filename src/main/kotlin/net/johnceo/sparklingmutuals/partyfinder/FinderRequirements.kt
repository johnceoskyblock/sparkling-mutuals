package net.johnceo.sparklingmutuals.partyfinder

import com.google.gson.JsonArray
import com.google.gson.JsonObject

enum class FinderGear(val wireId: String, val label: String) {
    MASTERFUL("masterful_capture_balls", "Masterful Capture Balls"),
    EAGLE("eagle_pet", "Eagle Pet"),
    BELT("majestic_belt", "Majestic Belt")
}

data class FinderRequirements(val minimumLevel: Int? = null, val gear: Set<FinderGear> = emptySet()) {
    fun labels() = listOfNotNull(minimumLevel?.let { "Safari Level $it+" }) +
        FinderGear.entries.filter { it in gear }.map { it.label }

    fun writeTo(body: JsonObject) {
        minimumLevel?.let { body.addProperty("minimumSafariLevel", it) }
        body.add("requiredGear", JsonArray().apply {
            FinderGear.entries.filter { it in gear }.forEach { add(it.wireId) }
        })
    }

    companion object {
        fun readFrom(body: JsonObject): FinderRequirements {
            val level = body.get("minimumSafariLevel")?.takeIf {
                it.isJsonPrimitive && it.asJsonPrimitive.isNumber
            }?.asString?.toIntOrNull()?.takeIf { it > 0 }
            val ids = body.get("requiredGear")?.takeIf { it.isJsonArray }?.asJsonArray
                ?.filter { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.map { it.asString }.orEmpty()
            return FinderRequirements(level, FinderGear.entries.filter { it.wireId in ids }.toSet())
        }
    }
}
