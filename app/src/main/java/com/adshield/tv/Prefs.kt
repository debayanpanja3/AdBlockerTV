package com.adshield.tv

import android.content.Context

object Prefs {
    val dnsList = listOf(
        "AdGuard" to "94.140.14.14",
        "Cloudflare" to "1.1.1.1",
        "Google" to "8.8.8.8",
        "Quad9" to "9.9.9.9"
    )

    private fun sp(c: Context) = c.getSharedPreferences("adshield", Context.MODE_PRIVATE)

    fun dnsIndex(c: Context) = sp(c).getInt("dns", 0).coerceIn(0, dnsList.size - 1)
    fun setDnsIndex(c: Context, i: Int) = sp(c).edit().putInt("dns", i).apply()
    fun upstreamIp(c: Context) = dnsList[dnsIndex(c)].second

    fun bootStart(c: Context) = sp(c).getBoolean("boot", false)
    fun setBootStart(c: Context, v: Boolean) = sp(c).edit().putBoolean("boot", v).apply()
}
