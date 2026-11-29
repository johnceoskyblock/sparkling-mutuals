package net.johnceo.sparklingmutuals.commands

import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.exceptions.CommandSyntaxException
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class TicketCommandTest {
    @Test fun `ticket accepts an optional player and routes exactly one lookup`() {
        val calls = mutableListOf<Pair<String, String?>>()
        val dispatcher = CommandDispatcher<String>()
        dispatcher.register(TicketCommand.command<String> { source, name -> calls.add(source to name); 1 })
        assertEquals(1, dispatcher.execute("ticket JohnCEO", "self"))
        assertEquals(1, dispatcher.execute("ticket", "self"))
        assertEquals(listOf("self" to "JohnCEO", "self" to null), calls)
        assertThrows(CommandSyntaxException::class.java) { dispatcher.execute("ticket JohnCEO Other", "self") }
        assertEquals(2, calls.size)
    }

    @Test fun `ticket lookup uses the existing party ticket request`() {
        assertEquals(PartyCommand(PartyCommandKind.TICKETS, "JohnCEO"), TicketCommand.request("JohnCEO", "Self"))
        assertEquals(PartyCommand(PartyCommandKind.TICKETS, "Self"), TicketCommand.request(null, "Self"))
        assertTrue(CommandHelp.localLines().any { it.contains("/ticket [IGN]") })
    }
}
