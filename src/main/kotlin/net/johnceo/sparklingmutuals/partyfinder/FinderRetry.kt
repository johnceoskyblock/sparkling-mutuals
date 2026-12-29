package net.johnceo.sparklingmutuals.partyfinder

import kotlin.random.Random

internal fun retryDelayMillis(failures: Int, baseMillis: Long = 2000): Long {
    val ceiling = (baseMillis shl failures.coerceIn(0, 5)).coerceAtMost(60000)
    return Random.nextLong(ceiling * 3 / 4, ceiling + 1)
}
