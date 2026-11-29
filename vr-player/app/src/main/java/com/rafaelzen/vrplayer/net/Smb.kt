package com.rafaelzen.vrplayer.net

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import jcifs.CIFSContext
import jcifs.config.PropertyConfiguration
import jcifs.context.BaseContext
import jcifs.smb.NtlmPasswordAuthenticator
import jcifs.smb.SmbFile
import jcifs.smb.SmbRandomAccessFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.Properties

data class SmbServer(val host: String, val user: String, val password: String, val domain: String)

data class SmbEntry(val name: String, val path: String, val isFolder: Boolean, val size: Long)

/** Saved SMB servers. Kept in app-private storage; the app opts out of backups. */
class SmbServers(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("smb", Context.MODE_PRIVATE)

    fun all(): List<SmbServer> {
        val array = JSONArray(prefs.getString("servers", "[]"))
        return (0 until array.length()).map {
            val o = array.getJSONObject(it)
            SmbServer(o.getString("host"), o.optString("user"), o.optString("password"), o.optString("domain"))
        }
    }

    fun find(host: String): SmbServer? = all().firstOrNull { it.host.equals(host, ignoreCase = true) }

    fun save(server: SmbServer) = store(all().filterNot { it.host.equals(server.host, true) } + server)

    fun remove(host: String) = store(all().filterNot { it.host.equals(host, true) })

    private fun store(list: List<SmbServer>) {
        val array = JSONArray()
        list.forEach {
            array.put(JSONObject().put("host", it.host).put("user", it.user).put("password", it.password).put("domain", it.domain))
        }
        prefs.edit().putString("servers", array.toString()).apply()
    }
}

object Smb {
    val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "webm", "mov", "m4v", "avi", "ts", "m2ts", "3gp", "wmv", "flv", "mpg", "mpeg")

    private val base: CIFSContext by lazy {
        val props = Properties()
        props["jcifs.smb.client.minVersion"] = "SMB202"
        props["jcifs.smb.client.maxVersion"] = "SMB311"
        props["jcifs.smb.client.responseTimeout"] = "15000"
        props["jcifs.smb.client.connTimeout"] = "8000"
        BaseContext(PropertyConfiguration(props))
    }

    fun context(server: SmbServer?): CIFSContext =
        if (server == null || server.user.isEmpty()) base.withGuestCrendentials()
        else base.withCredentials(NtlmPasswordAuthenticator(server.domain.ifEmpty { null }, server.user, server.password))

    /** Blocking. [path] is "smb://host/" for the share list, or a folder ending in "/". */
    fun list(server: SmbServer, path: String): List<SmbEntry> {
        SmbFile(path, context(server)).use { dir ->
            return dir.listFiles().orEmpty().mapNotNull { f ->
                try {
                    val name = f.name.trimEnd('/')
                    val folder = f.isDirectory
                    when {
                        name.endsWith("$") || f.isHidden -> null
                        folder -> SmbEntry(name, f.canonicalPath, true, 0)
                        name.substringAfterLast('.', "").lowercase() in VIDEO_EXTENSIONS ->
                            SmbEntry(name, f.canonicalPath, false, f.length())
                        else -> null
                    }
                } catch (e: IOException) {
                    null
                } finally {
                    f.close()
                }
            }.sortedWith(compareBy({ !it.isFolder }, { it.name.lowercase() }))
        }
    }

    /** "smb://host/share/a b.mp4" -> a properly escaped Uri that the player can carry around. */
    fun toUri(path: String): Uri {
        val rest = path.removePrefix("smb://")
        return Uri.Builder().scheme("smb")
            .encodedAuthority(rest.substringBefore('/'))
            .path("/" + rest.substringAfter('/', ""))
            .build()
    }

    fun toPath(uri: Uri): String = "smb://${uri.encodedAuthority}${uri.path.orEmpty()}"
}

/** Lets ExoPlayer read (and seek in) a file on an SMB share. */
@UnstableApi
class SmbDataSource(private val servers: SmbServers) : BaseDataSource(false) {
    private var file: SmbFile? = null
    private var input: SmbRandomAccessFile? = null
    private var uri: Uri? = null
    private var remaining = 0L

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        val f = SmbFile(Smb.toPath(dataSpec.uri), Smb.context(servers.find(dataSpec.uri.host.orEmpty())))
        file = f
        val length = f.length()
        val raf = SmbRandomAccessFile(f, "r")
        input = raf
        raf.seek(dataSpec.position)
        remaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) dataSpec.length else length - dataSpec.position
        if (remaining < 0) throw IOException("Posição além do fim do arquivo")
        transferStarted(dataSpec)
        return remaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        val n = input!!.read(buffer, offset, minOf(length.toLong(), remaining).toInt())
        if (n < 0) return C.RESULT_END_OF_INPUT
        remaining -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        val wasOpen = input != null
        try {
            input?.close()
            file?.close()
        } finally {
            input = null
            file = null
            if (wasOpen) transferEnded()
        }
    }

    class Factory(private val servers: SmbServers) : DataSource.Factory {
        override fun createDataSource(): DataSource = SmbDataSource(servers)
    }
}
