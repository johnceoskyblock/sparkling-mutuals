package net.johnceo.sparklingmutuals.commands

import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.builder.LiteralArgumentBuilder

/** ChatScreen closes after dispatch; schedule unconditionally instead of opening inline. */
internal object FinderCommand {
    fun <S> register(dispatcher: CommandDispatcher<S>, sm: LiteralArgumentBuilder<S>, schedule: (Runnable) -> Unit, open: () -> Unit) {
        fun command(name: String) = LiteralArgumentBuilder.literal<S>(name).executes {
            schedule(Runnable { open() })
            1
        }
        sm.then(command("partyfinder"))
        dispatcher.register(command("smpf"))
    }
}
