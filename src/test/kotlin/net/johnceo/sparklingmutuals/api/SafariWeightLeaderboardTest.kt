package net.johnceo.sparklingmutuals.api

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SafariWeightLeaderboardTest {
    @Test fun `uses tracked roster only and caps ranking at one thousand`() {
        val players = JsonObject()
        for (number in 1..1003) {
            val id = number.toString(16).padStart(32, '0')
            players.add(id, JsonObject().apply {
                addProperty("id", id)
                addProperty("name", "Player$number")
                addProperty("tracked", number != 1003)
            })
        }
        val roster = JsonObject().apply { add("players", players) }
        val ranking = SafariWeightLeaderboard.build(roster) { id ->
            val number = id.toInt(16)
            if (number == 1002) null else JsonParser.parseString("""
                {"profiles":[{"selected":true,"profile_id":"selected","members":{"$id":{
                    "bestiary":{"kills":{}},
                    "safari":{"total_captured_sparkling_critters":$number},
                    "player_data":{"experience":{"SKILL_HUNTING":0}}
                }}}]}
            """.trimIndent()).asJsonObject
        }
        assertEquals(1002, ranking.eligible)
        assertEquals(1001, ranking.scored)
        assertEquals(1000, ranking.entries.size)
        assertEquals(SafariWeightLeaderboard.Entry(1, "Player1001", 5005.0), ranking.entries.first())
        assertEquals(SafariWeightLeaderboard.Entry(1000, "Player2", 10.0), ranking.entries.last())
    }
}
