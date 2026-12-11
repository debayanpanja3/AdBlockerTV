package com.adshield.tv

import android.content.Intent
import android.net.VpnService
import android.os.ParcelFileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.Executors

/**
 * Local DNS-filtering VPN. Only DNS traffic (to a virtual DNS address) is routed into the tunnel.
 * Blocked domains get a 0.0.0.0 / :: answer, everything else is forwarded to the chosen upstream DNS.
 */
class AdBlockService : VpnService() {

    companion object {
        const val ACTION_STOP = "com.adshield.tv.STOP"
        private const val VIRTUAL_DNS = "10.111.222.2"
    }

    private var tun: ParcelFileDescriptor? = null
    private var worker: Thread? = null
    private val pool = Executors.newCachedThreadPool()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopVpn()
            stopSelf()
            return START_NOT_STICKY
        }
        startVpn()
        return START_STICKY
    }

    private fun startVpn() {
        if (tun != null) return
        BlockList.load(this)
        val pfd = Builder()
            .setSession("AdShield TV")
            .addAddress("10.111.222.1", 32)
            .addDnsServer(VIRTUAL_DNS)
            .addRoute(VIRTUAL_DNS, 32)
            .setBlocking(true)
            .establish() ?: return
        tun = pfd
        Stats.running = true
        worker = Thread { runLoop(pfd) }.also { it.start() }
    }

    private fun stopVpn() {
        Stats.running = false
        worker?.interrupt()
        worker = null
        try { tun?.close() } catch (_: IOException) {}
        tun = null
    }

    override fun onRevoke() {
        stopVpn()
        super.onRevoke()
    }

    override fun onDestroy() {
        stopVpn()
        pool.shutdownNow()
        super.onDestroy()
    }

    private fun runLoop(pfd: ParcelFileDescriptor) {
        val input = FileInputStream(pfd.fileDescriptor)
        val output = FileOutputStream(pfd.fileDescriptor)
        val buf = ByteArray(32767)
        try {
            while (!Thread.currentThread().isInterrupted) {
                val n = input.read(buf)
                if (n < 0) break
                if (n > 0) handlePacket(buf.copyOf(n), output)
            }
        } catch (_: IOException) {
        }
    }

    private fun handlePacket(pkt: ByteArray, out: FileOutputStream) {
        val len = pkt.size
        if (len < 28) return
        if (((pkt[0].toInt() shr 4) and 0xF) != 4) return
        val ihl = (pkt[0].toInt() and 0xF) * 4
        if ((pkt[9].toInt() and 0xFF) != 17 || len < ihl + 8) return
        val dstPort = ((pkt[ihl + 2].toInt() and 0xFF) shl 8) or (pkt[ihl + 3].toInt() and 0xFF)
        if (dstPort != 53) return
        val dnsOff = ihl + 8
        if (len - dnsOff < 12) return
        val dns = pkt.copyOfRange(dnsOff, len)

        Stats.total.incrementAndGet()

        // Parse the question name
        var pos = 12
        val sb = StringBuilder()
        var ok = true
        while (true) {
            if (pos >= dns.size) { ok = false; break }
            val l = dns[pos].toInt() and 0xFF
            if (l == 0) { pos++; break }
            if (l and 0xC0 != 0 || pos + 1 + l > dns.size) { ok = false; break }
            if (sb.isNotEmpty()) sb.append('.')
            sb.append(String(dns, pos + 1, l, Charsets.US_ASCII))
            pos += 1 + l
        }
        if (ok && pos + 4 <= dns.size) {
            val qtype = ((dns[pos].toInt() and 0xFF) shl 8) or (dns[pos + 1].toInt() and 0xFF)
            val qEnd = pos + 4
            val name = sb.toString()
            if (BlockList.isBlocked(name)) {
                Stats.blocked.incrementAndGet()
                Stats.addBlocked(name)
                val reply = buildReply(pkt, ihl, blockedPayload(dns, qEnd, qtype))
                synchronized(out) { try { out.write(reply) } catch (_: IOException) {} }
                return
            }
        }
        forward(pkt, ihl, dns, out)
    }

    private fun forward(pkt: ByteArray, ihl: Int, dns: ByteArray, out: FileOutputStream) {
        pool.execute {
            var s: DatagramSocket? = null
            try {
                s = DatagramSocket()
                protect(s)
                s.soTimeout = 4000
                val up = InetAddress.getByName(Prefs.upstreamIp(this))
                s.send(DatagramPacket(dns, dns.size, up, 53))
                val rb = ByteArray(4096)
                val rp = DatagramPacket(rb, rb.size)
                s.receive(rp)
                val reply = buildReply(pkt, ihl, rb.copyOf(rp.length))
                synchronized(out) { out.write(reply) }
            } catch (_: Exception) {
            } finally {
                s?.close()
            }
        }
    }

    private fun blockedPayload(dns: ByteArray, qEnd: Int, qtype: Int): ByteArray {
        val answer = qtype == 1 || qtype == 28
        val rdLen = if (qtype == 28) 16 else 4
        val size = qEnd + if (answer) 12 + rdLen else 0
        val r = ByteArray(size)
        System.arraycopy(dns, 0, r, 0, qEnd)
        r[2] = 0x81.toByte()                                   // response, recursion desired
        r[3] = if (answer) 0x80.toByte() else 0x83.toByte()    // recursion available; NXDOMAIN if no answer
        r[4] = 0; r[5] = 1                                     // 1 question
        r[6] = 0; r[7] = if (answer) 1 else 0                  // answers
        r[8] = 0; r[9] = 0; r[10] = 0; r[11] = 0               // no authority / additional
        if (answer) {
            var o = qEnd
            r[o++] = 0xC0.toByte(); r[o++] = 0x0C              // pointer to question name
            r[o++] = 0; r[o++] = qtype.toByte()                // type
            r[o++] = 0; r[o++] = 1                             // class IN
            r[o++] = 0; r[o++] = 0; r[o++] = 0; r[o++] = 60    // TTL 60s
            r[o++] = 0; r[o++] = rdLen.toByte()                // rdlength; rdata stays zeros
        }
        return r
    }

    private fun buildReply(req: ByteArray, ihl: Int, payload: ByteArray): ByteArray {
        val total = 28 + payload.size
        val p = ByteArray(total)
        p[0] = 0x45
        p[2] = (total shr 8).toByte(); p[3] = total.toByte()
        p[6] = 0x40
        p[8] = 64
        p[9] = 17
        System.arraycopy(req, 16, p, 12, 4) // source = original destination
        System.arraycopy(req, 12, p, 16, 4) // destination = original source
        val c = checksum(p, 20)
        p[10] = (c shr 8).toByte(); p[11] = c.toByte()
        p[20] = req[ihl + 2]; p[21] = req[ihl + 3]
        p[22] = req[ihl]; p[23] = req[ihl + 1]
        val ul = 8 + payload.size
        p[24] = (ul shr 8).toByte(); p[25] = ul.toByte()
        System.arraycopy(payload, 0, p, 28, payload.size)
        return p
    }

    private fun checksum(b: ByteArray, len: Int): Int {
        var sum = 0
        var i = 0
        while (i < len - 1) {
            sum += ((b[i].toInt() and 0xFF) shl 8) or (b[i + 1].toInt() and 0xFF)
            i += 2
        }
        while (sum shr 16 != 0) sum = (sum and 0xFFFF) + (sum shr 16)
        return sum.inv() and 0xFFFF
    }
}
