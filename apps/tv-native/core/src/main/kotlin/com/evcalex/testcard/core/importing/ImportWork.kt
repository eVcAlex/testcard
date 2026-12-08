package com.evcalex.testcard.core.importing

import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher

private fun lowPriority(name: String): ThreadFactory {
    val count = AtomicInteger()
    return ThreadFactory { work ->
        // On Android a Java priority of 1 is the lowest nice value, so the screens' threads always win the CPU.
        Thread(work, "$name-${count.incrementAndGet()}").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
    }
}

/**
 * Where imports do their CPU work (parsing replies, building rows, hashing keys): two low-priority threads. On a TV with four
 * slow cores, an import on the shared pool took every core and the screens waited on it; here it gets two, and only when
 * nothing on screen wants them. Work here only suspends, never blocks, so several sources importing at once share it.
 */
val ImportWork: CoroutineDispatcher = Executors.newFixedThreadPool(2, lowPriority("import-work")).asCoroutineDispatcher()

/** Low-priority threads for import work that blocks while it waits (the guide's streaming parser); as many as needed. */
val ImportBlocking: CoroutineDispatcher = Executors.newCachedThreadPool(lowPriority("import-blocking")).asCoroutineDispatcher()
