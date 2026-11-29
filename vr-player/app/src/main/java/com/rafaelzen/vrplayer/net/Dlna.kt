package com.rafaelzen.vrplayer.net

import android.content.Context
import android.net.wifi.WifiManager
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.StringReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URL
import javax.xml.parsers.DocumentBuilderFactory

data class DlnaServer(val name: String, val controlUrl: String)

data class DlnaEntry(val id: String, val title: String, val isFolder: Boolean, val url: String?, val mime: String?)

/** Just enough UPnP to find media servers on the LAN and walk their folders. */
object Dlna {
    private const val CONTENT_DIRECTORY = "urn:schemas-upnp-org:service:ContentDirectory:1"

    /** Blocking. Sends an SSDP search and collects the media servers that answer. */
    fun discover(context: Context, timeoutMs: Int = 3000): List<DlnaServer> {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val lock = wifi.createMulticastLock("vrplayer-ssdp").apply { setReferenceCounted(false); acquire() }
        val locations = LinkedHashSet<String>()
        try {
            DatagramSocket().use { socket ->
                socket.soTimeout = 500
                val query = ("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\n" +
                    "MX: 2\r\nST: urn:schemas-upnp-org:device:MediaServer:1\r\n\r\n").toByteArray()
                val group = InetAddress.getByName("239.255.255.250")
                repeat(2) { socket.send(DatagramPacket(query, query.size, group, 1900)) }
                val deadline = System.currentTimeMillis() + timeoutMs
                val buf = ByteArray(2048)
                while (System.currentTimeMillis() < deadline) {
                    val packet = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(packet)
                    } catch (e: SocketTimeoutException) {
                        continue
                    }
                    parseLocation(String(packet.data, 0, packet.length))?.let { locations += it }
                }
            }
        } finally {
            lock.release()
        }
        return locations.mapNotNull { location ->
            runCatching { parseDeviceDescription(httpGet(location), location) }.getOrNull()
        }.distinctBy { it.controlUrl }
    }

    /** Blocking. Lists the children of [objectId] ("0" is the root). */
    fun browse(server: DlnaServer, objectId: String): List<DlnaEntry> {
        val body = """<?xml version="1.0" encoding="utf-8"?>
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
<s:Body><u:Browse xmlns:u="$CONTENT_DIRECTORY">
<ObjectID>${escape(objectId)}</ObjectID><BrowseFlag>BrowseDirectChildren</BrowseFlag><Filter>*</Filter>
<StartingIndex>0</StartingIndex><RequestedCount>1000</RequestedCount><SortCriteria></SortCriteria>
</u:Browse></s:Body></s:Envelope>"""
        val conn = URL(server.controlUrl).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 5000
            conn.readTimeout = 15000
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"")
            conn.setRequestProperty("SOAPACTION", "\"$CONTENT_DIRECTORY#Browse\"")
            conn.outputStream.use { it.write(body.toByteArray()) }
            if (conn.responseCode !in 200..299) error("HTTP ${conn.responseCode}")
            return parseBrowseResponse(conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) })
        } finally {
            conn.disconnect()
        }
    }

    // ---- Pure parsing, unit-tested --------------------------------------------------------

    fun parseLocation(response: String): String? =
        response.lineSequence()
            .firstOrNull { it.startsWith("location:", ignoreCase = true) }
            ?.substringAfter(':')?.trim()?.takeIf { it.startsWith("http") }

    /** Returns null when the device has no ContentDirectory service. */
    fun parseDeviceDescription(xml: String, location: String): DlnaServer? {
        val root = parse(xml)
        val name = root.getElementsByTagName("friendlyName").item(0)?.textContent?.trim().orEmpty()
        val services = root.getElementsByTagName("service")
        for (i in 0 until services.length) {
            val service = services.item(i) as Element
            val type = service.getElementsByTagName("serviceType").item(0)?.textContent.orEmpty()
            if (!type.contains("ContentDirectory")) continue
            val control = service.getElementsByTagName("controlURL").item(0)?.textContent?.trim() ?: continue
            val base = root.getElementsByTagName("URLBase").item(0)?.textContent?.trim()
                ?.takeIf { it.isNotEmpty() } ?: location
            return DlnaServer(name.ifEmpty { URL(location).host }, URL(URL(base), control).toString())
        }
        return null
    }

    fun parseBrowseResponse(soap: String): List<DlnaEntry> {
        val result = parse(soap).getElementsByTagName("Result").item(0)?.textContent ?: return emptyList()
        if (result.isBlank()) return emptyList()
        val didl = parse(result)
        val out = ArrayList<DlnaEntry>()
        val nodes = didl.childNodes
        for (i in 0 until nodes.length) {
            val e = nodes.item(i) as? Element ?: continue
            val title = child(e, "title")?.textContent?.trim().orEmpty()
            when (e.localName ?: e.tagName) {
                "container" -> out += DlnaEntry(e.getAttribute("id"), title, true, null, null)
                "item" -> {
                    val upnpClass = child(e, "class")?.textContent.orEmpty()
                    var best: Element? = null
                    val kids = e.childNodes
                    for (k in 0 until kids.length) {
                        val res = kids.item(k) as? Element ?: continue
                        if ((res.localName ?: res.tagName) != "res") continue
                        val info = res.getAttribute("protocolInfo")
                        if (info.contains("video/") || (best == null && info.startsWith("http-get"))) {
                            if (best == null || !best.getAttribute("protocolInfo").contains("video/")) best = res
                        }
                    }
                    val info = best?.getAttribute("protocolInfo").orEmpty()
                    val isVideo = upnpClass.contains("videoItem") || info.contains("video/")
                    val url = best?.textContent?.trim()
                    if (isVideo && !url.isNullOrEmpty()) {
                        out += DlnaEntry(e.getAttribute("id"), title, false, url, info.split(':').getOrNull(2))
                    }
                }
            }
        }
        return out
    }

    private fun child(parent: Element, localName: String): Element? {
        val kids = parent.childNodes
        for (i in 0 until kids.length) {
            val e = kids.item(i) as? Element ?: continue
            if ((e.localName ?: e.tagName.substringAfter(':')) == localName) return e
        }
        return null
    }

    private fun parse(xml: String): Element {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        factory.isExpandEntityReferences = false
        return factory.newDocumentBuilder().parse(InputSource(StringReader(xml))).documentElement
    }

    private fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    private fun httpGet(url: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 4000
            conn.readTimeout = 6000
            return conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        } finally {
            conn.disconnect()
        }
    }
}
