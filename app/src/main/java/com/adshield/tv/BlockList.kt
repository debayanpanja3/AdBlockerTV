package com.adshield.tv

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

object BlockList {
    @Volatile private var set: HashSet<String> = HashSet()
    private val neverBlock = setOf(
        "youtube.com", "www.youtube.com", "googlevideo.com", "ytimg.com", "i.ytimg.com",
        "hotstar.com", "jiohotstar.com", "sonyliv.com", "www.sonyliv.com"
    )
    private const val HOSTS_URL = "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts"

    val size: Int get() = set.size

    fun load(ctx: Context) {
        val s = HashSet<String>(100_000)
        ctx.assets.open("blocklist.txt").bufferedReader().useLines { lines ->
            lines.map { it.trim().lowercase() }
                .filter { it.isNotEmpty() && !it.startsWith("#") }
                .forEach { s.add(it) }
        }
        val f = File(ctx.filesDir, "hosts.txt")
        if (f.exists()) {
            f.bufferedReader().useLines { lines ->
                for (raw in lines) {
                    val line = raw.substringBefore('#').trim()
                    if (line.isEmpty()) continue
                    val parts = line.split(Regex("\\s+"))
                    if (parts.size < 2) continue
                    val d = parts[1].lowercase()
                    if (d == "localhost" || d == "0.0.0.0" || !d.contains('.')) continue
                    s.add(d)
                }
            }
        }
        set = s
    }

    /** Downloads a large public hosts-format blocklist. Returns the new domain count. */
    fun download(ctx: Context): Int {
        val conn = URL(HOSTS_URL).openConnection() as HttpURLConnection
        conn.connectTimeout = 15000
        conn.readTimeout = 30000
        val tmp = File(ctx.filesDir, "hosts.tmp")
        conn.inputStream.use { input -> tmp.outputStream().use { input.copyTo(it) } }
        conn.disconnect()
        tmp.renameTo(File(ctx.filesDir, "hosts.txt"))
        load(ctx)
        return size
    }

    fun isBlocked(host: String): Boolean {
        var h = host.lowercase().trimEnd('.')
        if (h in neverBlock) return false
        val s = set
        while (true) {
            if (h in s) return true
            val i = h.indexOf('.')
            if (i < 0) return false
            h = h.substring(i + 1)
            if (!h.contains('.')) return false
        }
    }
}
