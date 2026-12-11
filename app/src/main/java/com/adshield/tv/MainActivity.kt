package com.adshield.tv

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.content.Intent
import android.net.VpnService
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.adshield.tv.databinding.ActivityMainBinding

class MainActivity : AppCompatActivity() {

    private lateinit var b: ActivityMainBinding
    private val h = Handler(Looper.getMainLooper())
    private var shownRunning: Boolean? = null
    private var shownTotal = 0
    private var shownBlocked = 0
    private var lastTop: String? = "__init__"
    private var rings: List<ObjectAnimator> = emptyList()

    private val vpnLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { r ->
        if (r.resultCode == RESULT_OK) startService(Intent(this, AdBlockService::class.java))
    }

    private val ticker = object : Runnable {
        override fun run() {
            refresh()
            h.postDelayed(this, 600)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)

        listOf(b.powerBtn, b.btnDns, b.btnUpdate, b.btnBoot).forEach { v ->
            v.setOnFocusChangeListener { view, focused ->
                view.animate().scaleX(if (focused) 1.07f else 1f).scaleY(if (focused) 1.07f else 1f)
                    .setDuration(150).start()
            }
        }

        b.powerBtn.setOnClickListener { togglePower() }

        b.btnDns.text = "DNS: " + Prefs.dnsList[Prefs.dnsIndex(this)].first
        b.btnDns.setOnClickListener {
            val next = (Prefs.dnsIndex(this) + 1) % Prefs.dnsList.size
            Prefs.setDnsIndex(this, next)
            b.btnDns.text = "DNS: " + Prefs.dnsList[next].first
        }

        updateBootLabel()
        b.btnBoot.setOnClickListener {
            Prefs.setBootStart(this, !Prefs.bootStart(this))
            updateBootLabel()
        }

        b.btnUpdate.setOnClickListener {
            b.btnUpdate.text = "Updating…"
            Thread {
                val n = try { BlockList.download(this) } catch (e: Exception) { -1 }
                runOnUiThread {
                    b.btnUpdate.text = if (n >= 0) "List updated" else "Update failed"
                    updateFilterInfo()
                }
            }.start()
        }

        Thread {
            try { BlockList.load(this) } catch (_: Exception) {}
            runOnUiThread { updateFilterInfo() }
        }.start()

        b.powerBtn.requestFocus()
    }

    override fun onResume() {
        super.onResume()
        h.post(ticker)
    }

    override fun onPause() {
        super.onPause()
        h.removeCallbacks(ticker)
    }

    private fun updateBootLabel() {
        b.btnBoot.text = "Start on boot: " + if (Prefs.bootStart(this)) "ON" else "OFF"
    }

    private fun updateFilterInfo() {
        b.filterInfo.text = String.format("Filter: %,d domains", BlockList.size)
    }

    private fun togglePower() {
        if (Stats.running) {
            startService(Intent(this, AdBlockService::class.java).setAction(AdBlockService.ACTION_STOP))
        } else {
            val i = VpnService.prepare(this)
            if (i != null) vpnLauncher.launch(i)
            else startService(Intent(this, AdBlockService::class.java))
        }
    }

    private fun refresh() {
        val running = Stats.running
        if (running != shownRunning) {
            applyPower(running)
            shownRunning = running
        }
        val t = Stats.total.get()
        val bl = Stats.blocked.get()
        if (t != shownTotal) { countTo(b.valTotal, shownTotal, t, ""); shownTotal = t }
        if (bl != shownBlocked) { countTo(b.valBlocked, shownBlocked, bl, ""); shownBlocked = bl }
        b.valPercent.text = (if (t > 0) bl * 100 / t else 0).toString() + "%"

        val list = Stats.recent(6)
        val top = list.firstOrNull()
        if (top != lastTop) {
            lastTop = top
            b.feed.removeAllViews()
            if (list.isEmpty()) {
                b.feed.addView(feedRow("Waiting for ads to block…", 0xFF5E708C.toInt()))
            } else {
                list.forEachIndexed { i, d ->
                    val tv = feedRow("●  $d", if (i == 0) 0xFF00E6AE.toInt() else 0xFF8FA3BF.toInt())
                    b.feed.addView(tv)
                    if (i == 0) {
                        tv.alpha = 0f
                        tv.translationX = -48f
                        tv.animate().alpha(1f).translationX(0f).setDuration(380)
                            .setInterpolator(DecelerateInterpolator()).start()
                    }
                }
            }
        }
    }

    private fun feedRow(text: String, color: Int) = TextView(this).apply {
        this.text = text
        setTextColor(color)
        textSize = 14f
        setPadding(0, 5, 0, 5)
    }

    private fun countTo(tv: TextView, from: Int, to: Int, suffix: String) {
        ValueAnimator.ofInt(from, to).apply {
            duration = 500
            addUpdateListener { tv.text = String.format("%,d%s", it.animatedValue as Int, suffix) }
            start()
        }
    }

    private fun applyPower(on: Boolean) {
        b.powerBtn.setBackgroundResource(if (on) R.drawable.power_on_sel else R.drawable.power_off_sel)
        b.status.text = if (on) "PROTECTION ON" else "PROTECTION OFF"
        b.status.setTextColor(if (on) 0xFF00E6AE.toInt() else 0xFF8FA3BF.toInt())
        b.statusSub.text = if (on) "Blocking ads and trackers" else "Press OK to turn on"

        // pop animation
        b.powerBtn.animate().cancel()
        b.powerBtn.scaleX = 0.85f
        b.powerBtn.scaleY = 0.85f
        b.powerBtn.animate().scaleX(1f).scaleY(1f).setDuration(450)
            .setInterpolator(OvershootInterpolator(2.5f)).start()

        rings.forEach { it.cancel() }
        if (on) {
            rings = listOf(b.ring1, b.ring2).mapIndexed { i, v -> pulse(v, i * 900L) }
        } else {
            b.ring1.alpha = 0f
            b.ring2.alpha = 0f
            rings = emptyList()
        }
    }

    private fun pulse(v: View, delay: Long): ObjectAnimator =
        ObjectAnimator.ofPropertyValuesHolder(
            v,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.75f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.75f),
            PropertyValuesHolder.ofFloat(View.ALPHA, 0.6f, 0f)
        ).apply {
            duration = 1800
            startDelay = delay
            repeatCount = ValueAnimator.INFINITE
            start()
        }
}
