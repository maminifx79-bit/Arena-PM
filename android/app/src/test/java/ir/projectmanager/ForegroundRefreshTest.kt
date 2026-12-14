package ir.projectmanager

import kotlinx.coroutines.*
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ForegroundRefreshTest {
    @Test fun retainsOneTrailingReadWithoutBlockingTheCaller() = runBlocking {
        withTimeout(5000) {
            val foreground = ForegroundRefresh()
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val caughtUp = CompletableDeferred<Unit>()
            val reads = mutableListOf<Int>()
            var revision = 0
            foreground.request()
            val consumer = launch {
                foreground.collect {
                    reads += revision
                    entered.complete(Unit)
                    release.await()
                    if (revision == 10000 && reads.size >= 2) caughtUp.complete(Unit)
                }
            }
            entered.await()
            repeat(10000) { revision++; foreground.request() }
            assertEquals(listOf(0),reads)
            release.complete(Unit)
            caughtUp.await()
            yield()
            consumer.cancelAndJoin()
            assertEquals(listOf(0,10000),reads)
        }
    }
}
