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
        dispatcher.register(LiteralArgumentBuilder.literal<Unit>("sm").then(
            FinderCommand.command<Unit>({ queue.addLast(it) }) { screen = "finder"; refreshes++ }))
        assertEquals(1, dispatcher.execute("sm partyfinder", Unit))
        assertEquals("chat", screen)
        assertEquals(0, refreshes)
        screen = null // Minecraft ChatScreen.keyPressed closes chat after dispatch.
        queue.removeFirst().run()
        assertEquals("finder", screen)
        assertEquals(1, refreshes)
        assertTrue(queue.isEmpty())
        assertThrows(CommandSyntaxException::class.java) { dispatcher.execute("sm partyfindersm", Unit) }
        assertThrows(CommandSyntaxException::class.java) { dispatcher.execute("sm partyfinder extra", Unit) }
        assertTrue(queue.isEmpty())
    }
}
