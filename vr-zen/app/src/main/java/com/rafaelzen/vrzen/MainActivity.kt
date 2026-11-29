package com.rafaelzen.vrzen

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings as SystemSettings
import android.text.format.Formatter
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.tabs.TabLayout
import com.rafaelzen.vrzen.library.LocalMedia
import com.rafaelzen.vrzen.library.MediaFolder
import com.rafaelzen.vrzen.library.Thumbnails
import com.rafaelzen.vrzen.net.Dlna
import com.rafaelzen.vrzen.net.DlnaServer
import com.rafaelzen.vrzen.net.Smb
import com.rafaelzen.vrzen.net.SmbServer
import com.rafaelzen.vrzen.net.SmbServers
import com.rafaelzen.vrzen.vr.ControlPanel
import org.json.JSONArray
import java.util.concurrent.Executors

/** Library: device folders as a thumbnail gallery, URLs, and LAN servers (SMB and DLNA). */
class MainActivity : AppCompatActivity() {
    private class Entry(
        val title: String,
        val subtitle: String = "",
        val onLongClick: (() -> Unit)? = null,
        val onClick: () -> Unit,
    )

    /** One tile of the gallery: a folder (with its cover) or a video / image. */
    private class Tile(
        val title: String,
        val subtitle: String,
        val badge: String,
        val thumb: Uri?,
        val isVideo: Boolean,
        val onClick: () -> Unit,
    )

    /** One folder in the network browser. [load] runs off the UI thread. */
    private class Level(val label: String, val load: () -> List<Entry>)

    private val io = Executors.newCachedThreadPool()
    private val adapter = Adapter()
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var thumbnails: Thumbnails
    private lateinit var gallery: GalleryAdapter
    private lateinit var list: RecyclerView
    private lateinit var splash: View
    private lateinit var permissionBox: View
    private var openFolder: MediaFolder? = null
    private val networkStack = ArrayList<Level>()
    private var dlnaServers: List<DlnaServer> = emptyList()
    private var generation = 0

    private lateinit var tabs: TabLayout
    private lateinit var urlBar: View
    private lateinit var urlInput: EditText
    private lateinit var pathView: TextView
    private lateinit var progress: View
    private lateinit var message: TextView
    private lateinit var smbServers: SmbServers

    private val mediaPermissions: Array<String> = when {
        Build.VERSION.SDK_INT >= 34 -> arrayOf(
            Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
        )
        Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_IMAGES)
        else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    /** True when the user refused and the system will no longer show the dialog. */
    private var askInSettings = false

    private val requestPermission =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            if (hasMediaAccess()) {
                hideSplash()
            } else {
                askInSettings = mediaPermissions.none { ActivityCompat.shouldShowRequestPermissionRationale(this, it) }
                permissionBox.visibility = View.VISIBLE
            }
        }

    /** Android 14 can grant only some items; that is still enough to list them. */
    private fun hasMediaAccess() = mediaPermissions.any {
        ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
    }

    private val back = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            if (tabs.selectedTabPosition == TAB_LOCAL) {
                openFolder = null
                showLocal()
            } else {
                networkStack.removeAt(networkStack.lastIndex)
                showNetwork()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // The launch theme only paints the logo while the process starts.
        setTheme(R.style.Theme_VrZen)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        thumbnails = Thumbnails(this)
        gallery = GalleryAdapter(thumbnails)
        splash = findViewById(R.id.splash)
        permissionBox = findViewById(R.id.permissionBox)
        list = findViewById(R.id.list)
        smbServers = SmbServers(this)
        tabs = findViewById(R.id.tabs)
        urlBar = findViewById(R.id.urlBar)
        urlInput = findViewById(R.id.urlInput)
        pathView = findViewById(R.id.path)
        progress = findViewById(R.id.progress)
        message = findViewById(R.id.message)
        for (label in listOf(R.string.tab_local, R.string.tab_url, R.string.tab_network)) {
            tabs.addTab(tabs.newTab().setText(label))
        }
        tabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) = showTab()
            override fun onTabUnselected(tab: TabLayout.Tab) = Unit
            override fun onTabReselected(tab: TabLayout.Tab) = Unit
        })
        findViewById<Button>(R.id.urlPlay).setOnClickListener { playUrl() }
        urlInput.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_GO) playUrl()
            action == EditorInfo.IME_ACTION_GO
        }
        onBackPressedDispatcher.addCallback(this, back)
        findViewById<Button>(R.id.grant).setOnClickListener { askForMedia() }
        findViewById<Button>(R.id.skip).setOnClickListener { hideSplash() }

        if (savedInstanceState != null) {
            // Recreated (e.g. rotation): the logo was already shown.
            hideSplash()
        } else {
            handler.postDelayed({ if (hasMediaAccess()) hideSplash() else askForMedia() }, SPLASH_MS)
        }
    }

    override fun onResume() {
        super.onResume()
        // Coming back from the system settings with the permission now granted.
        if (splash.visibility == View.VISIBLE && permissionBox.visibility == View.VISIBLE && hasMediaAccess()) hideSplash()
    }

    private fun askForMedia() {
        if (askInSettings) {
            startActivity(Intent(SystemSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        } else {
            requestPermission.launch(mediaPermissions)
        }
    }

    private fun hideSplash() {
        splash.visibility = View.GONE
        showTab()
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
        thumbnails.shutdown()
        io.shutdownNow()
    }

    private fun showTab() {
        if (splash.visibility == View.VISIBLE) return
        generation++
        val tab = tabs.selectedTabPosition
        urlBar.visibility = if (tab == TAB_URL) View.VISIBLE else View.GONE
        pathView.visibility = View.GONE
        back.isEnabled = false
        when (tab) {
            TAB_LOCAL -> showLocal()
            TAB_URL -> showUrls()
            else -> showNetwork()
        }
    }

    private fun useList() {
        if (list.adapter === adapter) return
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = adapter
    }

    private fun useGallery(tiles: List<Tile>) {
        if (list.adapter !== gallery) {
            list.layoutManager = GridLayoutManager(this, GALLERY_COLUMNS)
            list.adapter = gallery
        }
        gallery.submit(tiles)
    }

    /** Runs [load] in the background and shows its entries, unless the user has moved on. */
    private fun loadInto(fixed: List<Entry>, emptyText: Int?, load: () -> List<Entry>) {
        val mine = ++generation
        useList()
        adapter.submit(fixed)
        message.visibility = View.GONE
        progress.visibility = View.VISIBLE
        io.execute {
            val result = runCatching(load)
            runOnUiThread {
                if (mine != generation || isDestroyed) return@runOnUiThread
                progress.visibility = View.GONE
                result.onSuccess { items ->
                    adapter.submit(fixed + items)
                    if (items.isEmpty() && emptyText != null) showMessage(getString(emptyText))
                }.onFailure { e ->
                    showMessage(getString(R.string.error_prefix, e.message ?: e.javaClass.simpleName))
                }
            }
        }
    }

    private fun showMessage(text: String) {
        message.text = text
        message.visibility = View.VISIBLE
    }

    // ---- Local ------------------------------------------------------------------------------

    private fun showLocal() {
        message.visibility = View.GONE
        progress.visibility = View.GONE
        val folder = openFolder
        back.isEnabled = folder != null
        if (!hasMediaAccess()) {
            useList()
            adapter.submit(listOf(Entry(getString(R.string.grant_permission)) { askForMedia() }))
            showMessage(getString(R.string.no_access))
            return
        }
        if (folder != null) {
            pathView.text = folder.name
            pathView.visibility = View.VISIBLE
            useGallery(folder.items.map { m ->
                val format = VideoFormat.detect(m.name)
                val vr = if (format.projection == Projection.FLAT && format.stereo == StereoLayout.MONO) "" else describe(format)
                val kind = if (m.isVideo) ControlPanel.formatTime(m.durationMs) else getString(R.string.image_badge)
                Tile(m.name, vr, kind, m.uri, m.isVideo) { m.uri?.let { play(it, m.name) } }
            })
            return
        }
        val mine = ++generation
        useGallery(emptyList())
        progress.visibility = View.VISIBLE
        io.execute {
            val result = runCatching { LocalMedia.folders(this) }
            runOnUiThread {
                if (mine != generation || isDestroyed) return@runOnUiThread
                progress.visibility = View.GONE
                result.onSuccess { folders ->
                    if (folders.isEmpty()) showMessage(getString(R.string.no_local_media))
                    useGallery(folders.map { f ->
                        val counts = listOfNotNull(
                            f.videoCount.takeIf { it > 0 }?.let { resources.getQuantityString(R.plurals.videos, it, it) },
                            f.imageCount.takeIf { it > 0 }?.let { resources.getQuantityString(R.plurals.images, it, it) },
                        ).joinToString(" · ")
                        val cover = f.items.first()
                        Tile(f.name, counts, "", cover.uri, cover.isVideo) {
                            openFolder = f
                            showLocal()
                        }
                    })
                }.onFailure { e ->
                    showMessage(getString(R.string.error_prefix, e.message ?: e.javaClass.simpleName))
                }
            }
        }
    }

    private fun describe(format: VideoFormat) = "${format.projection.label} ${format.stereo.label}"

    // ---- URL --------------------------------------------------------------------------------

    private fun urlPrefs() = getSharedPreferences("urls", Context.MODE_PRIVATE)

    private fun urlHistory(): List<String> {
        val array = JSONArray(urlPrefs().getString("history", "[]"))
        return (0 until array.length()).map { array.getString(it) }
    }

    private fun saveUrlHistory(list: List<String>) =
        urlPrefs().edit().putString("history", JSONArray(list.take(30)).toString()).apply()

    private fun showUrls() {
        useList()
        progress.visibility = View.GONE
        message.visibility = View.GONE
        adapter.submit(urlHistory().map { url ->
            Entry(
                url.substringAfterLast('/').substringBefore('?').ifEmpty { url }, url,
                onLongClick = {
                    confirmRemove { saveUrlHistory(urlHistory() - url); showUrls() }
                },
            ) { openUrl(url) }
        })
    }

    private fun playUrl() {
        val url = urlInput.text.toString().trim()
        val uri = Uri.parse(url)
        if (uri.scheme !in setOf("http", "https") || uri.host.isNullOrEmpty()) {
            urlInput.error = getString(R.string.invalid_url)
            return
        }
        openUrl(url)
    }

    private fun openUrl(url: String) {
        saveUrlHistory(listOf(url) + (urlHistory() - url))
        if (tabs.selectedTabPosition == TAB_URL) showUrls()
        val uri = Uri.parse(url)
        play(uri, uri.lastPathSegment)
    }

    // ---- Network ----------------------------------------------------------------------------

    private fun showNetwork() {
        back.isEnabled = networkStack.isNotEmpty()
        val level = networkStack.lastOrNull()
        if (level != null) {
            pathView.text = networkStack.joinToString(" / ") { it.label }
            pathView.visibility = View.VISIBLE
            loadInto(emptyList(), R.string.empty_folder, level.load)
            return
        }
        generation++
        pathView.visibility = View.GONE
        progress.visibility = View.GONE
        message.visibility = View.GONE
        useList()
        val items = ArrayList<Entry>()
        items += Entry(getString(R.string.add_smb)) { editSmbServer() }
        items += Entry(getString(R.string.search_dlna)) { searchDlna() }
        smbServers.all().forEach { s ->
            items += Entry(
                s.host, "SMB" + if (s.user.isEmpty()) "" else " · ${s.user}",
                onLongClick = { confirmRemove { smbServers.remove(s.host); showNetwork() } },
            ) { open(smbLevel(s, s.host, "smb://${s.host}/")) }
        }
        dlnaServers.forEach { s -> items += Entry(s.name, "DLNA") { open(dlnaLevel(s, s.name, "0")) } }
        adapter.submit(items)
    }

    private fun open(level: Level) {
        networkStack += level
        showNetwork()
    }

    private fun smbLevel(server: SmbServer, label: String, path: String): Level = Level(label) {
        Smb.list(server, path).map { e ->
            if (e.isFolder) {
                Entry(e.name + "/") { open(smbLevel(server, e.name, e.path)) }
            } else {
                Entry(e.name, Formatter.formatShortFileSize(this, e.size) + " · " + describe(VideoFormat.detect(e.name))) {
                    play(Smb.toUri(e.path), e.name)
                }
            }
        }
    }

    private fun dlnaLevel(server: DlnaServer, label: String, objectId: String): Level = Level(label) {
        Dlna.browse(server, objectId).map { e ->
            if (e.isFolder) {
                Entry(e.title + "/") { open(dlnaLevel(server, e.title, e.id)) }
            } else {
                Entry(e.title, listOfNotNull(e.mime, describe(VideoFormat.detect(e.title))).joinToString(" · ")) {
                    play(Uri.parse(e.url), e.title)
                }
            }
        }
    }

    private fun searchDlna() {
        val mine = ++generation
        progress.visibility = View.VISIBLE
        showMessage(getString(R.string.searching))
        io.execute {
            val found = runCatching { Dlna.discover(this) }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                found.onSuccess { dlnaServers = it }
                if (mine != generation) return@runOnUiThread
                showNetwork()
                found.onFailure { showMessage(getString(R.string.error_prefix, it.message ?: it.javaClass.simpleName)) }
            }
        }
    }

    private fun editSmbServer() {
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_smb, null)
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.add_smb)
            .setView(view)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.save) { _, _ ->
                fun text(id: Int) = view.findViewById<EditText>(id).text.toString().trim()
                val host = text(R.id.host).removePrefix("smb://").removePrefix("\\\\").trim('/', '\\')
                if (host.isNotEmpty() && '/' !in host) {
                    smbServers.save(SmbServer(host, text(R.id.user), view.findViewById<EditText>(R.id.password).text.toString(), text(R.id.domain)))
                    showNetwork()
                }
            }
            .show()
    }

    private fun confirmRemove(action: () -> Unit) {
        MaterialAlertDialogBuilder(this)
            .setMessage(R.string.remove_server)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.remove) { _, _ -> action() }
            .show()
    }

    // ---- Shared -----------------------------------------------------------------------------

    private fun play(uri: Uri, title: String?) {
        startActivity(
            Intent(this, VrPlayerActivity::class.java)
                .setData(uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                .putExtra(VrPlayerActivity.EXTRA_TITLE, title)
        )
    }

    private class GalleryAdapter(private val thumbnails: Thumbnails) : RecyclerView.Adapter<GalleryAdapter.Holder>() {
        private var items: List<Tile> = emptyList()

        class Holder(view: View) : RecyclerView.ViewHolder(view) {
            val thumb: ImageView = view.findViewById(R.id.thumb)
            val badge: TextView = view.findViewById(R.id.badge)
            val title: TextView = view.findViewById(R.id.title)
            val subtitle: TextView = view.findViewById(R.id.subtitle)
        }

        @android.annotation.SuppressLint("NotifyDataSetChanged")
        fun submit(list: List<Tile>) {
            items = list
            notifyDataSetChanged()
        }

        override fun getItemCount() = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_media, parent, false))

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val tile = items[position]
            holder.title.text = tile.title
            holder.subtitle.text = tile.subtitle
            holder.subtitle.visibility = if (tile.subtitle.isEmpty()) View.GONE else View.VISIBLE
            holder.badge.text = tile.badge
            holder.badge.visibility = if (tile.badge.isEmpty()) View.GONE else View.VISIBLE
            thumbnails.load(tile.thumb, tile.isVideo, holder.thumb)
            holder.itemView.setOnClickListener { tile.onClick() }
        }
    }

    private class Adapter : RecyclerView.Adapter<Adapter.Holder>() {
        private var items: List<Entry> = emptyList()

        class Holder(view: View) : RecyclerView.ViewHolder(view) {
            val title: TextView = view.findViewById(R.id.title)
            val subtitle: TextView = view.findViewById(R.id.subtitle)
        }

        fun submit(list: List<Entry>) {
            items = list
            notifyDataSetChanged()
        }

        override fun getItemCount() = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_entry, parent, false))

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val entry = items[position]
            holder.title.text = entry.title
            holder.subtitle.text = entry.subtitle
            holder.subtitle.visibility = if (entry.subtitle.isEmpty()) View.GONE else View.VISIBLE
            holder.itemView.setOnClickListener { entry.onClick() }
            holder.itemView.setOnLongClickListener { entry.onLongClick?.invoke(); entry.onLongClick != null }
        }
    }

    companion object {
        private const val SPLASH_MS = 900L
        private const val GALLERY_COLUMNS = 2
        private const val TAB_LOCAL = 0
        private const val TAB_URL = 1
        private const val TAB_NETWORK = 2
    }
}
