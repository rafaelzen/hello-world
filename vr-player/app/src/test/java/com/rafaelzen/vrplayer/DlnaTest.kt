package com.rafaelzen.vrplayer

import com.rafaelzen.vrplayer.net.Dlna
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DlnaTest {
    @Test fun readsLocationHeaderCaseInsensitively() {
        val response = "HTTP/1.1 200 OK\r\nCACHE-CONTROL: max-age=1800\r\nLocation: http://192.168.0.10:8200/rootDesc.xml\r\nST: x\r\n\r\n"
        assertEquals("http://192.168.0.10:8200/rootDesc.xml", Dlna.parseLocation(response))
        assertNull(Dlna.parseLocation("HTTP/1.1 200 OK\r\nST: x\r\n\r\n"))
    }

    @Test fun findsContentDirectoryControlUrl() {
        val xml = """<?xml version="1.0"?>
            <root xmlns="urn:schemas-upnp-org:device-1-0"><device>
              <friendlyName>NAS da sala</friendlyName>
              <serviceList>
                <service><serviceType>urn:schemas-upnp-org:service:ConnectionManager:1</serviceType><controlURL>/ctl/ConnectionMgr</controlURL></service>
                <service><serviceType>urn:schemas-upnp-org:service:ContentDirectory:1</serviceType><controlURL>/ctl/ContentDir</controlURL></service>
              </serviceList></device></root>"""
        val server = Dlna.parseDeviceDescription(xml, "http://192.168.0.10:8200/rootDesc.xml")!!
        assertEquals("NAS da sala", server.name)
        assertEquals("http://192.168.0.10:8200/ctl/ContentDir", server.controlUrl)
    }

    @Test fun deviceWithoutContentDirectoryIsIgnored() {
        val xml = """<root xmlns="urn:schemas-upnp-org:device-1-0"><device><friendlyName>TV</friendlyName>
            <serviceList><service><serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType><controlURL>/a</controlURL></service></serviceList>
            </device></root>"""
        assertNull(Dlna.parseDeviceDescription(xml, "http://192.168.0.11/desc.xml"))
    }

    @Test fun parsesFoldersAndVideosAndSkipsOtherMedia() {
        val didl = """<DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/">
            <container id="64" parentID="0"><dc:title>Pastas &amp; Arquivos</dc:title><upnp:class>object.container.storageFolder</upnp:class></container>
            <item id="64${'$'}1"><dc:title>praia_180_sbs</dc:title><upnp:class>object.item.videoItem</upnp:class>
              <res protocolInfo="http-get:*:image/jpeg:*">http://192.168.0.10:8200/thumb/1.jpg</res>
              <res protocolInfo="http-get:*:video/mp4:DLNA.ORG_OP=01">http://192.168.0.10:8200/MediaItems/1.mp4</res></item>
            <item id="64${'$'}2"><dc:title>musica</dc:title><upnp:class>object.item.audioItem.musicTrack</upnp:class>
              <res protocolInfo="http-get:*:audio/mpeg:*">http://192.168.0.10:8200/MediaItems/2.mp3</res></item>
            </DIDL-Lite>"""
        val escaped = didl.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        val soap = """<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"><s:Body>
            <u:BrowseResponse xmlns:u="urn:schemas-upnp-org:service:ContentDirectory:1"><Result>$escaped</Result>
            <NumberReturned>3</NumberReturned></u:BrowseResponse></s:Body></s:Envelope>"""
        val entries = Dlna.parseBrowseResponse(soap)
        assertEquals(2, entries.size)
        assertTrue(entries[0].isFolder)
        assertEquals("64", entries[0].id)
        assertEquals("Pastas & Arquivos", entries[0].title)
        assertEquals("praia_180_sbs", entries[1].title)
        assertEquals("http://192.168.0.10:8200/MediaItems/1.mp4", entries[1].url)
        assertEquals("video/mp4", entries[1].mime)
    }

    @Test fun emptyResultGivesNoEntries() {
        val soap = """<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"><s:Body><u:BrowseResponse xmlns:u="x"><Result></Result></u:BrowseResponse></s:Body></s:Envelope>"""
        assertTrue(Dlna.parseBrowseResponse(soap).isEmpty())
    }
}
