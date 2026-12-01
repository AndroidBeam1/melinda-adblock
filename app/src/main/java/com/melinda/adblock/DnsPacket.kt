package com.melinda.adblock

/**
 * Minimal DNS + IPv4/UDP packet handling.
 *
 * DNS query: 12-byte header, then QNAME labels, QTYPE (2 bytes), QCLASS (2 bytes).
 * We only need the queried name and the question section, which we copy
 * verbatim into the answer.
 */
object DnsPacket {

    /** Extract the queried domain name from a DNS payload, or null if it is not a query. */
    fun parseQueryName(dns: ByteArray): String? {
        if (dns.size < 12) return null
        // QDCOUNT must be at least 1, and it must be a query (QR bit clear).
        val qdCount = ((dns[4].toInt() and 0xFF) shl 8) or (dns[5].toInt() and 0xFF)
        if (qdCount < 1) return null
        if ((dns[2].toInt() and 0x80) != 0) return null
        var pos = 12
        val labels = StringBuilder()
        while (pos < dns.size) {
            val len = dns[pos].toInt() and 0xFF
            if (len == 0) {
                pos++
                break
            }
            // Compressed names (pointer) are not expected in a query; bail out.
            if (len and 0xC0 != 0) return null
            if (pos + 1 + len > dns.size) return null
            if (labels.isNotEmpty()) labels.append('.')
            labels.append(String(dns, pos + 1, len, Charsets.US_ASCII))
            pos += 1 + len
        }
        if (labels.isEmpty()) return null
        return labels.toString().lowercase()
    }

    /** Length of the question section (QNAME + QTYPE + QCLASS), for copying it into a reply. */
    fun questionLength(dns: ByteArray): Int {
        var pos = 12
        while (pos < dns.size) {
            val len = dns[pos].toInt() and 0xFF
            if (len == 0) {
                pos++
                break
            }
            if (len and 0xC0 != 0) return -1
            pos += 1 + len
        }
        return (pos + 4) - 12 // + QTYPE + QCLASS
    }

    /**
     * Build an NXDOMAIN reply for the given query.
     * Same transaction ID, same question, flags 0x8183 (response, RCODE 3 = NXDOMAIN),
     * no answers. This is what stops the ad loading: the app gets "no such domain".
     */
    fun buildNxDomain(dns: ByteArray): ByteArray? {
        val qLen = questionLength(dns)
        if (qLen < 0 || 12 + qLen > dns.size) return null
        val out = ByteArray(12 + qLen)
        out[0] = dns[0]
        out[1] = dns[1]
        out[2] = 0x81.toByte()
        out[3] = 0x83.toByte()
        out[4] = 0x00
        out[5] = 0x01 // QDCOUNT = 1
        out[6] = 0x00
        out[7] = 0x00 // ANCOUNT = 0
        out[8] = 0x00
        out[9] = 0x00
        out[10] = 0x00
        out[11] = 0x00
        System.arraycopy(dns, 12, out, 12, qLen)
        return out
    }

    private fun ipChecksum(data: ByteArray, offset: Int, length: Int): Int {
        var sum = 0L
        var i = offset
        while (i + 1 < offset + length) {
            sum += ((data[i].toInt() and 0xFF) shl 8) or (data[i + 1].toInt() and 0xFF)
            i += 2
        }
        if (i < offset + length) {
            sum += (data[i].toInt() and 0xFF) shl 8
        }
        while ((sum shr 16) != 0L) {
            sum = (sum and 0xFFFF) + (sum shr 16)
        }
        return sum.inv().toInt() and 0xFFFF
    }

    /**
     * Wrap a DNS payload in an IPv4/UDP packet that is the reply to [request].
     * Source and destination addresses/ports are swapped. UDP checksum is 0,
     * which is allowed for IPv4.
     */
    fun buildIpUdpReply(request: ByteArray, dnsPayload: ByteArray): ByteArray? {
        if (request.size < 28) return null
        val ihl = (request[0].toInt() and 0x0F) * 4
        if (ihl < 20 || request.size < ihl + 8) return null
        val totalLen = 20 + 8 + dnsPayload.size
        val out = ByteArray(totalLen)
        // IPv4 header
        out[0] = 0x45
        out[1] = 0x00
        out[2] = (totalLen shr 8).toByte()
        out[3] = totalLen.toByte()
        out[4] = request[4]
        out[5] = request[5]
        out[6] = 0x40 // Don't fragment
        out[7] = 0x00
        out[8] = 64 // TTL
        out[9] = 17 // UDP
        out[10] = 0
        out[11] = 0
        // Source = original destination, destination = original source
        System.arraycopy(request, 16, out, 12, 4)
        System.arraycopy(request, 12, out, 16, 4)
        val ipSum = ipChecksum(out, 0, 20)
        out[10] = (ipSum shr 8).toByte()
        out[11] = ipSum.toByte()
        // UDP header: source port = original dest port, dest port = original source port
        out[20] = request[ihl + 2]
        out[21] = request[ihl + 3]
        out[22] = request[ihl + 0]
        out[23] = request[ihl + 1]
        val udpLen = 8 + dnsPayload.size
        out[24] = (udpLen shr 8).toByte()
        out[25] = udpLen.toByte()
        out[26] = 0
        out[27] = 0
        System.arraycopy(dnsPayload, 0, out, 28, dnsPayload.size)
        return out
    }

    /** True if this IPv4 packet is UDP to destination port 53 (a DNS query). */
    fun isDnsQuery(packet: ByteArray, length: Int): Boolean {
        if (length < 28) return false
        if ((packet[0].toInt() shr 4) != 4) return false
        if (packet[9].toInt() and 0xFF != 17) return false // UDP
        val ihl = (packet[0].toInt() and 0x0F) * 4
        if (length < ihl + 8) return false
        val dstPort = ((packet[ihl + 2].toInt() and 0xFF) shl 8) or (packet[ihl + 3].toInt() and 0xFF)
        return dstPort == 53
    }

    /** Extract the DNS payload from an IPv4/UDP packet. */
    fun dnsPayload(packet: ByteArray, length: Int): ByteArray? {
        val ihl = (packet[0].toInt() and 0x0F) * 4
        val udpLen = ((packet[ihl + 4].toInt() and 0xFF) shl 8) or (packet[ihl + 5].toInt() and 0xFF)
        val payloadLen = minOf(udpLen - 8, length - ihl - 8)
        if (payloadLen <= 0) return null
        return packet.copyOfRange(ihl + 8, ihl + 8 + payloadLen)
    }
}
