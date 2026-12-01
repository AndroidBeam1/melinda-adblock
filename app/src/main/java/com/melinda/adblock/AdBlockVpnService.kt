package com.melinda.adblock

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.os.ParcelFileDescriptor
import android.system.OsConstants
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

/**
 * Local DNS VPN.
 *
 * The VPN interface is 10.0.0.2 and is also the DNS server Android sends
 * queries to. Only traffic to that address is routed through the VPN, so
 * normal app traffic goes direct and is not slowed down or proxied.
 * DNS queries are read from the TUN interface, checked against the blocklist,
 * and either answered NXDOMAIN (blocked) or forwarded to 1.1.1.1 / 8.8.8.8.
 *
 * No traffic is sent to any Melinda Ad Block server — there is none.
 */
class AdBlockVpnService : VpnService() {

    companion object {
        const val ACTION_START = "com.melinda.adblock.START"
        const val ACTION_STOP = "com.melinda.adblock.STOP"
        const val CHANNEL_ID = "melinda_adblock"
        const val NOTIFICATION_ID = 1
        const val VIRTUAL_DNS = "10.0.0.2"

        @Volatile
        var running = false
            private set
    }

    private var tun: ParcelFileDescriptor? = null
    private var worker: Thread? = null
    @Volatile
    private var stopRequested = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopVpn()
                return START_NOT_STICKY
            }
            else -> {
                startVpn()
                return START_STICKY
            }
        }
    }

    private fun startVpn() {
        if (running) return
        createNotificationChannel()
        val notification = buildNotification()
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        try {
            val builder = Builder()
                .setSession("Melinda Ad Block")
                .addAddress(VIRTUAL_DNS, 32)
                .addDnsServer(VIRTUAL_DNS)
                .addRoute(VIRTUAL_DNS, 32)
                .allowFamily(OsConstants.AF_INET)
            tun = builder.establish()
        } catch (e: Exception) {
            stopSelf()
            return
        }
        if (tun == null) {
            stopSelf()
            return
        }
        AdBlockStats.loadCounters(this)
        Blocklist.load(this)
        running = true
        stopRequested = false
        worker = Thread(::runLoop, "adblock-dns").apply { start() }
    }

    private fun stopVpn() {
        stopRequested = true
        running = false
        try { tun?.close() } catch (_: Exception) {}
        tun = null
        worker?.interrupt()
        worker = null
        AdBlockStore.saveCounters(this)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        stopRequested = true
        running = false
        try { tun?.close() } catch (_: Exception) {}
        AdBlockStore.saveCounters(this)
        super.onDestroy()
    }

    override fun onRevoke() {
        stopVpn()
        super.onRevoke()
    }

    private fun runLoop() {
        val fd = tun ?: return
        val input = FileInputStream(fd.fileDescriptor)
        val output = FileOutputStream(fd.fileDescriptor)
        val buffer = ByteArray(32767)
        // One upstream socket, protected so its traffic goes direct, not back into the VPN.
        val upstream = DatagramSocket()
        try {
            protect(upstream)
            upstream.soTimeout = 2500
            while (!stopRequested) {
                val length = try {
                    input.read(buffer)
                } catch (_: Exception) {
                    break
                }
                if (length <= 0) continue
                if (!DnsPacket.isDnsQuery(buffer, length)) continue
                val packet = buffer.copyOf(length)
                handleDns(packet, output, upstream)
            }
        } catch (_: Exception) {
        } finally {
            try { upstream.close() } catch (_: Exception) {}
            try { input.close() } catch (_: Exception) {}
            try { output.close() } catch (_: Exception) {}
        }
    }

    private fun handleDns(packet: ByteArray, output: FileOutputStream, upstream: DatagramSocket) {
        val dns = DnsPacket.dnsPayload(packet, packet.size) ?: return
        val domain = DnsPacket.parseQueryName(dns) ?: return
        val paused = AdBlockStore.isPaused(this)
        val blocked = !paused &&
            !AdBlockStore.isWhitelisted(this, domain) &&
            Blocklist.isBlocked(this, domain)
        if (blocked) {
            AdBlockStats.recordBlocked(domain)
            val reply = DnsPacket.buildNxDomain(dns) ?: return
            val ipPacket = DnsPacket.buildIpUdpReply(packet, reply) ?: return
            try { output.write(ipPacket) } catch (_: Exception) {}
            return
        }
        // Allowed (or paused / whitelisted): forward to 1.1.1.1, fall back to 8.8.8.8.
        val response = forwardDns(dns, upstream)
        if (response != null) {
            AdBlockStats.recordAllowed()
            val ipPacket = DnsPacket.buildIpUdpReply(packet, response) ?: return
            try { output.write(ipPacket) } catch (_: Exception) {}
        }
    }

    private fun forwardDns(dns: ByteArray, upstream: DatagramSocket): ByteArray? {
        val upstreams = arrayOf("1.1.1.1", "8.8.8.8")
        for (host in upstreams) {
            try {
                val address = InetAddress.getByName(host)
                upstream.send(DatagramPacket(dns, dns.size, address, 53))
                val buf = ByteArray(4096)
                val reply = DatagramPacket(buf, buf.size)
                upstream.receive(reply)
                return reply.data.copyOf(reply.length)
            } catch (_: Exception) {
                // Try the next upstream server.
            }
        }
        return null
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Melinda Ad Block",
            NotificationManager.IMPORTANCE_LOW
        )
        channel.description = "Shows while ad blocking is on"
        manager?.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val intent = Intent(this, MainActivity::class.java)
        val pending = PendingIntent.getActivity(
            this, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Melinda Ad Block is on")
            .setContentText("Blocking ads. Tap to open.")
            .setSmallIcon(android.R.drawable.ic_menu_info_details)
            .setContentIntent(pending)
            .setOngoing(true)
            .build()
    }
}
