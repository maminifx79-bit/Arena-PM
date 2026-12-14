package ir.projectmanager

import kotlinx.coroutines.channels.Channel

/** A foreground transition is a request to re-read current state, not an
 * individual alarm delivery. Keep one trailing read while a read is busy. */
internal class ForegroundRefresh {
    private val requests = Channel<Unit>(Channel.CONFLATED)

    fun request() { requests.trySend(Unit) }

    suspend fun collect(refresh: suspend () -> Unit) {
        for (request in requests) refresh()
    }
}
