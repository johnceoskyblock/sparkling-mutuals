package net.johnceo.sparklingmutuals.commands

import com.mojang.brigadier.builder.LiteralArgumentBuilder

/** ChatScreen closes after dispatch; schedule unconditionally instead of opening inline. */
internal object FinderCommand {
    fun <S> command(schedule: (Runnable) -> Unit, open: () -> Unit): LiteralArgumentBuilder<S> =
        LiteralArgumentBuilder.literal<S>("partyfinder").executes {
            schedule(Runnable { open() })
            1
        }
}
