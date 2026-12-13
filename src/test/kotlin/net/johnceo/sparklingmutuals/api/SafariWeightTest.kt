package net.johnceo.sparklingmutuals.api

import com.google.gson.JsonParser
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class SafariWeightTest {
    private val member = JsonParser.parseString("""
        {
          "bestiary": {"kills": {"foxtrot_1": 70, "scrappy_1": 30, "gimmiegold_1": 45}},
          "safari": {"total_captured_sparkling_critters": 4},
          "player_data": {"experience": {"SKILL_HUNTING": 0}}
        }
    """).asJsonObject

    @Test fun `uses raw species counts and total sparkling catches`() {
        val profile = SafariProfile.from(member)
        assertEquals(50.0, profile.safariWeight)
        assertEquals(150.0, profile.copy(huntingXp = 100_000_000.0).safariWeight)
        assertEquals(150.0, profile.copy(huntingXp = 200_000_000.0).safariWeight)
    }

    @Test fun `missing bestiary makes weight unavailable`() {
        member.remove("bestiary")
        assertNull(SafariProfile.from(member).safariWeight)
    }
}
