package com.adshield.tv

import java.util.concurrent.atomic.AtomicInteger

object Stats {
    val total = AtomicInteger(0)
    val blocked = AtomicInteger(0)
    @Volatile var running = false
    private val recent = ArrayDeque<String>()

    @Synchronized fun addBlocked(domain: String) {
        recent.addFirst(domain)
        while (recent.size > 30) recent.removeLast()
    }

    @Synchronized fun recent(n: Int): List<String> = recent.take(n)
}
