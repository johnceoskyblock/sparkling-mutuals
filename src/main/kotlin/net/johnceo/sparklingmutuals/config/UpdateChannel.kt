package net.johnceo.sparklingmutuals.config

enum class UpdateChannel(val id: String, val label: String) {
    NORMAL("normal", "Normal Release"),
    BETA("beta", "Beta Release");

    fun next() = entries[(ordinal + 1) % entries.size]

    companion object {
        fun fromId(id: String?) = entries.firstOrNull { it.id == id } ?: NORMAL
    }
}
