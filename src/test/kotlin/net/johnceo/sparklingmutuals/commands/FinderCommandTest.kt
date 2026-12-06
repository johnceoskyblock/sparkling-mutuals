package net.johnceo.sparklingmutuals.commands

import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.exceptions.CommandSyntaxException
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class FinderCommandTest {
    @Test fun `finder opens after command chat teardown rather than being closed by it`() {
        val queue = ArrayDeque<Runnable>()
        var screen: String? = "chat"
        var refreshes = 0
        val dispatcher = CommandDispatcher<Unit>()
        val sm = LiteralArgumentBuilder.literal<Unit>("sm")
        FinderCommand.register(dispatcher, sm, { queue.addLast(it) }) { screen = "finder"; refreshes++ }
        dispatcher.register(sm)
        assertEquals(1, dispatcher.execute("sm partyfinder", Unit))
        assertEquals("chat", screen)
        assertEquals(0, refreshes)
        screen = null // Minecraft ChatScreen.keyPressed closes chat after dispatch.
        queue.removeFirst().run()
        assertEquals("finder", screen)
        assertEquals(1, refreshes)
        assertTrue(queue.isEmpty())
        screen = "chat"
        assertEquals(1, dispatcher.execute("smpf", Unit))
        assertEquals("chat", screen)
        screen = null
        queue.removeFirst().run()
        assertEquals("finder", screen)
        assertEquals(2, refreshes)
        assertThrows(CommandSyntaxException::class.java) { dispatcher.execute("sm partyfindersm", Unit) }
        assertThrows(CommandSyntaxException::class.java) { dispatcher.execute("sm partyfinder extra", Unit) }
        assertThrows(CommandSyntaxException::class.java) { dispatcher.execute("smpf extra", Unit) }
        assertTrue(queue.isEmpty())
    }
}
