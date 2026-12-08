package com.swan.offlinedocs

import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.view.LayoutInflater
import android.view.MenuInflater
import android.view.View
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.PopupMenu
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.webkit.WebViewAssetLoader
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.swan.offlinedocs.data.DocLibrary
import com.swan.offlinedocs.data.IndexStore
import com.swan.offlinedocs.data.LibraryIndex
import com.swan.offlinedocs.data.SafScanner
import com.swan.offlinedocs.databinding.ActivityMainBinding
import com.swan.offlinedocs.databinding.ItemPinnedBinding
import com.swan.offlinedocs.ui.Bookmark
import com.swan.offlinedocs.ui.BookmarkDialogs
import com.swan.offlinedocs.ui.Bookmarks
import com.swan.offlinedocs.ui.IconPalette
import com.swan.offlinedocs.ui.PinResult
import com.swan.offlinedocs.ui.PinnedItem
import com.swan.offlinedocs.ui.RebuildDialog
import com.swan.offlinedocs.ui.Shortcuts
import com.swan.offlinedocs.web.SafPathHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    companion object {
        private const val BASE = "https://appassets.androidplatform.net/"
        private const val INDEX_FILE = "index.html"
        private const val PREFS_NAME = "prefs"
        private const val KEY_LAST_LIB = "last_lib"
        private const val KEY_LAST_PATH_PREFIX = "last_path:"
        private const val TOOLBAR_HEIGHT_DP = 56
    }

    private lateinit var binding: ActivityMainBinding
    private val prefs by lazy { getSharedPreferences(PREFS_NAME, MODE_PRIVATE) }

    private var index: LibraryIndex? = null
    private var currentLib: DocLibrary? = null
    @Volatile
    private var loader: WebViewAssetLoader? = null
    private var scanning = false
    private var allowAutoPicker = true
    private var initialPickerLaunched = false
    private var pendingLibId: String? = null
    private var pendingPath: String? = null
    private var pinnedAdapter: PinnedAdapter? = null

    private val pickDirectory = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) handlePickedDirectory(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        allowAutoPicker = savedInstanceState == null
        pendingLibId = intent?.getStringExtra(Shortcuts.EXTRA_LIB_ID)
        pendingPath = intent?.getStringExtra(Shortcuts.EXTRA_PATH)

        setupInsets()
        setupWebView()
        setupBottomToolbar()
        setupHome()
        setupBackNavigation()
        showHomeLayout()
        loadIndex()
    }

    private fun setupInsets() {
        val contentBottom = dp(TOOLBAR_HEIGHT_DP)

        // The page itself must start below the status bar. A top margin changes the
        // WebView's real viewport (fixed headers inside the page move down too),
        // which is more reliable than only adding padding.
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            binding.statusBarScrim.updateLayoutParams { height = bars.top }
            binding.topShadow.updateLayoutParams<FrameLayout.LayoutParams> {
                topMargin = bars.top
            }
            binding.webView.updateLayoutParams<FrameLayout.LayoutParams> {
                topMargin = bars.top
            }
            binding.homeLayout.updateLayoutParams<FrameLayout.LayoutParams> {
                topMargin = bars.top
            }
            binding.statusBarScrim.isVisible = bars.top > 0
            binding.topShadow.isVisible = bars.top > 0
            insets
        }

        ViewCompat.setOnApplyWindowInsetsListener(binding.bottomToolbar) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.updatePadding(
                left = dp(4) + bars.left,
                right = dp(4) + bars.right,
                bottom = bars.bottom
            )
            insets
        }

        ViewCompat.setOnApplyWindowInsetsListener(binding.webView) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.updatePadding(
                left = bars.left,
                right = bars.right,
                bottom = bars.bottom + contentBottom
            )
            insets
        }

        ViewCompat.setOnApplyWindowInsetsListener(binding.homeLayout) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.updatePadding(
                left = bars.left,
                right = bars.right,
                bottom = bars.bottom + contentBottom
            )
            insets
        }
    }

    private fun setupWebView() {
        binding.webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            builtInZoomControls = true
            displayZoomControls = false
        }

        binding.webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                val url = request?.url ?: return null
                return loader?.shouldInterceptRequest(url)
            }

            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val uri = request?.url ?: return false
                if (isAppAssetUrl(uri)) return false
                toast(R.string.external_link_blocked)
                return true
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                updateNavigationButtons()
                if (url == null) return

                val lib = currentLib ?: return
                val path = pathFromUrl(url) ?: return
                prefs.edit().putString(KEY_LAST_PATH_PREFIX + lib.id, path).apply()

                if (binding.webView.isVisible) updateDisplayTitle(lib)
            }

            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                super.doUpdateVisitedHistory(view, url, isReload)
                updateNavigationButtons()
            }
        }
    }

    private fun setupBottomToolbar() {
        binding.btnBack.setOnClickListener {
            if (binding.webView.canGoBack()) binding.webView.goBack()
        }
        binding.btnForward.setOnClickListener {
            if (binding.webView.canGoForward()) binding.webView.goForward()
        }
        binding.btnHome.setOnClickListener { showHomeLayout() }
        binding.btnHome.setOnLongClickListener {
            val library = currentLib
            if (binding.webView.isVisible && library != null) {
                val target = when {
                    library.files.containsKey(INDEX_FILE) -> INDEX_FILE
                    else -> library.files.keys.firstOrNull()
                }
                if (target != null) {
                    loadPath(target)
                    true
                } else {
                    false
                }
            } else {
                false
            }
        }
        binding.moreButton.setOnClickListener { showMenu() }
        binding.tvTitle.setOnClickListener {
            if ((index?.libraries?.size ?: 0) > 1) showLibraryPicker()
        }
        binding.tvTitle.setOnLongClickListener {
            if (binding.webView.isVisible && currentLib != null) {
                addBookmark()
                true
            } else {
                false
            }
        }
        updateNavigationButtons()
    }

    private fun setupHome() {
        val screenWidthDp = resources.configuration.screenWidthDp
        val columns = if (screenWidthDp >= 420) 4 else 3

        pinnedAdapter = PinnedAdapter(
            onClick = { openPinned(it) },
            onLongClick = { confirmUnpin(it) }
        )
        binding.pinnedGrid.layoutManager = GridLayoutManager(this, columns)
        binding.pinnedGrid.adapter = pinnedAdapter
        binding.pinnedGrid.setHasFixedSize(true)
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (scanning) return
                if (binding.webView.isVisible && binding.webView.canGoBack()) {
                    binding.webView.goBack()
                } else {
                    finish()
                }
            }
        })
    }

    private fun loadIndex() {
        showBusy(true, R.string.loading_index)
        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) { IndexStore.load(this@MainActivity) }
            if (isFinishing || isDestroyed) return@launch

            showBusy(false)
            val valid = loaded?.takeIf { it.libraries.isNotEmpty() }
            index = valid
            renderPinnedItems()

            if (valid == null) {
                showHomeLayout()
                maybeAutoPick()
                return@launch
            }

            val libId = pendingLibId
            val path = pendingPath
            pendingLibId = null
            pendingPath = null

            if (libId != null && path != null) {
                openIntent(libId, path)
            } else {
                showHomeLayout()
            }
        }
    }

    private fun showHomeLayout() {
        binding.webView.isVisible = false
        binding.homeLayout.isVisible = true
        binding.tvTitle.setText(R.string.app_name)
        updateNavigationButtons()
        renderPinnedItems()
    }

    private fun showContent() {
        binding.homeLayout.isVisible = false
        binding.webView.isVisible = true
    }

    private fun updateNavigationButtons() {
        val contentVisible = binding.webView.isVisible
        setNavigationEnabled(binding.btnBack, contentVisible && binding.webView.canGoBack())
        setNavigationEnabled(binding.btnForward, contentVisible && binding.webView.canGoForward())
    }

    private fun setNavigationEnabled(view: View, enabled: Boolean) {
        view.isEnabled = enabled
        view.alpha = if (enabled) 1f else 0.3f
    }

    private fun selectLibrary(library: DocLibrary, path: String? = null) {
        val requested = path
            ?: prefs.getString(KEY_LAST_PATH_PREFIX + library.id, null)
            ?: INDEX_FILE

        val target = when {
            library.files.containsKey(requested) -> requested
            library.files.containsKey(INDEX_FILE) -> INDEX_FILE
            else -> library.files.keys.firstOrNull()
        }

        if (target == null) {
            toast(R.string.library_empty)
            return
        }
        if (path != null && !library.files.containsKey(path)) {
            toast(R.string.page_invalid)
        }

        val switchingLibrary = currentLib?.id != library.id
        currentLib = library
        loader = buildLoader(library)
        prefs.edit().putString(KEY_LAST_LIB, library.id).apply()

        showContent()
        binding.tvTitle.text = library.name
        if (switchingLibrary) binding.webView.clearHistory()
        binding.webView.loadUrl(urlFor(target))
        updateNavigationButtons()
    }

    private fun loadPath(path: String) {
        val library = currentLib ?: return
        if (!library.files.containsKey(path)) {
            toast(R.string.page_invalid)
            return
        }
        showContent()
        binding.webView.loadUrl(urlFor(path))
        updateNavigationButtons()
    }

    private fun buildLoader(library: DocLibrary): WebViewAssetLoader =
        WebViewAssetLoader.Builder()
            .addPathHandler("/", SafPathHandler(library.files, contentResolver))
            .build()

    private fun renderPinnedItems() {
        val items = Shortcuts.pinnedItems(this)
        val bookmarks = Bookmarks.list(this).associateBy { it.libId to it.path }
        val displays = items.map { item ->
            val bookmark = bookmarks[item.libId to item.path]
            val title = bookmark?.title?.takeIf { it.isNotBlank() }
                ?: item.title.ifBlank { item.path }
            val color = if (bookmark != null) {
                IconPalette.displayColor(bookmark.color)
            } else {
                IconPalette.colorForTitle(title)
            }
            PinnedDisplay(item, title, color)
        }
        pinnedAdapter?.submit(displays)
        binding.emptyText.isVisible = items.isEmpty()
        binding.emptyText.setText(
            if (index == null) R.string.home_pick_folder else R.string.home_no_pins
        )
    }

    private fun showMenu() {
        val popup = PopupMenu(this, binding.moreButton)
        MenuInflater(this).inflate(R.menu.main_menu, popup.menu)

        val hasPage = binding.webView.isVisible && currentLib != null
        popup.menu.findItem(R.id.action_add_bookmark)?.isEnabled = hasPage
        popup.menu.findItem(R.id.action_pin_app_home)?.isEnabled = hasPage
        popup.menu.findItem(R.id.action_pin_launcher)?.isEnabled = hasPage
        popup.menu.findItem(R.id.action_rebuild_index)?.isEnabled = index != null
        popup.menu.findItem(R.id.action_switch_library)?.isVisible =
            (index?.libraries?.size ?: 0) > 1

        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_add_bookmark -> {
                    addBookmark()
                    true
                }

                R.id.action_bookmarks -> {
                    showBookmarks()
                    true
                }

                R.id.action_pin_app_home -> {
                    pinToAppHome()
                    true
                }

                R.id.action_pin_launcher -> {
                    pinToLauncher()
                    true
                }

                R.id.action_switch_library -> {
                    showLibraryPicker()
                    true
                }

                R.id.action_rebuild_index -> {
                    rebuildIndex()
                    true
                }

                R.id.action_change_folder -> {
                    if (!scanning) pickDirectory.launch(null)
                    true
                }

                else -> false
            }
        }
        popup.show()
    }

    private fun addBookmark() {
        val library = currentLib
        if (!binding.webView.isVisible || library == null) {
            toast(R.string.open_page_first)
            return
        }

        val path = currentPath()
        val name = pageTitle()
        BookmarkDialogs.showAdd(this, library.name, path, name) { savedName, color ->
            Bookmarks.save(
                this,
                Bookmark(library.id, path, savedName, color)
            )
            renderPinnedItems()
        }
    }

    private fun showBookmarks() {
        val items = Bookmarks.list(this)
        if (items.isEmpty()) {
            toast(R.string.no_bookmarks)
            return
        }

        BookmarkDialogs.showList(
            context = this,
            bookmarks = items,
            libraryName = { libId ->
                index?.libraries?.firstOrNull { it.id == libId }?.name ?: libId
            },
            onOpen = { openBookmark(it) }
        )
    }

    private fun openBookmark(bookmark: Bookmark) {
        val library = index?.libraries?.firstOrNull { it.id == bookmark.libId }
        if (library == null || !library.files.containsKey(bookmark.path)) {
            toast(R.string.bookmark_invalid)
            return
        }

        if (currentLib?.id == library.id) {
            loadPath(bookmark.path)
        } else {
            selectLibrary(library, bookmark.path)
        }
    }

    private fun pinToAppHome() {
        val library = currentLib
        if (!binding.webView.isVisible || library == null) {
            toast(R.string.open_page_first)
            return
        }

        val path = currentPath()
        val bookmark = Bookmarks.find(this, library.id, path)
        val title = bookmark?.title?.takeIf { it.isNotBlank() } ?: pageTitle()
        val result = Shortcuts.addPinned(
            this,
            PinnedItem(library.id, path, title)
        )
        when (result) {
            PinResult.ADDED -> toast(R.string.pinned_to_app)
            PinResult.ALREADY_PINNED -> toast(R.string.already_pinned)
            PinResult.FULL -> toast(R.string.pinned_full)
        }
        renderPinnedItems()
    }

    private fun pinToLauncher() {
        val library = currentLib
        if (!binding.webView.isVisible || library == null) {
            toast(R.string.open_page_first)
            return
        }
        Shortcuts.pinToHome(this, library.id, currentPath(), pageTitle())
    }

    private fun confirmUnpin(item: PinnedItem) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.unpin_title)
            .setMessage(item.title.ifBlank { item.path })
            .setPositiveButton(R.string.remove) { _, _ ->
                Shortcuts.removePinned(this, item)
                renderPinnedItems()
                toast(R.string.unpinned)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun openPinned(item: PinnedItem) {
        val library = index?.libraries?.firstOrNull { it.id == item.libId }
        if (library == null) {
            toast(R.string.library_changed)
            return
        }
        if (!library.files.containsKey(item.path)) {
            toast(R.string.page_invalid)
            return
        }
        selectLibrary(library, item.path)
    }

    private fun showLibraryPicker() {
        val libraries = index?.libraries.orEmpty()
        if (libraries.isEmpty()) {
            toast(R.string.pick_folder_first)
            return
        }

        val labels = libraries.map {
            if (it.id == currentLib?.id) "✓ ${it.name}" else it.name
        }.toTypedArray()

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.switch_library)
            .setItems(labels) { _, which -> selectLibrary(libraries[which]) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun rebuildIndex() {
        val current = index
        if (current == null) {
            toast(R.string.pick_folder_first)
            return
        }
        if (scanning) return

        RebuildDialog.show(
            context = this,
            libraries = current.libraries,
            onIncremental = {
                scanAndApply(
                    Uri.parse(current.treeUri),
                    current.rootName,
                    isInitial = false,
                    incremental = true
                )
            },
            onFull = {
                scanAndApply(
                    Uri.parse(current.treeUri),
                    current.rootName,
                    isInitial = false,
                    incremental = false
                )
            },
            onLibrary = { library -> rescanLibrary(library) }
        )
    }

    private fun handlePickedDirectory(uri: Uri) {
        if (scanning) return
        try {
            contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (_: Exception) {
            // Some providers do not offer persistable grants; the temporary grant still works.
        }
        scanAndApply(uri, queryRootName(uri), isInitial = index == null)
    }

    private fun queryRootName(treeUri: Uri): String {
        return try {
            val documentId = DocumentsContract.getTreeDocumentId(treeUri)
            val documentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId)
            contentResolver.query(
                documentUri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    cursor.getString(0)?.takeIf { it.isNotBlank() }
                } else {
                    null
                }
            } ?: "docs"
        } catch (_: Exception) {
            "docs"
        }
    }

    private fun scanAndApply(
        treeUri: Uri,
        rootName: String,
        isInitial: Boolean,
        incremental: Boolean = false
    ) {
        if (scanning) return
        scanning = true
        showBusy(true, R.string.scanning)
        val previousIndex = index

        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val scanned = if (incremental) {
                        val base = previousIndex ?: error("索引不存在")
                        SafScanner.scanIncremental(
                            contentResolver,
                            treeUri,
                            rootName,
                            base
                        )
                    } else {
                        SafScanner.scan(contentResolver, treeUri, rootName)
                    }
                    if (scanned.libraries.isNotEmpty()) {
                        IndexStore.save(this@MainActivity, scanned)
                    }
                    scanned
                }
            }

            scanning = false
            if (isFinishing || isDestroyed) return@launch
            showBusy(false)

            result.onSuccess { scanned ->
                if (scanned.libraries.isEmpty()) {
                    toast(R.string.no_libraries)
                    if (index == null) showHomeLayout()
                    return@onSuccess
                }

                val addedCount = if (incremental) {
                    scanned.libraries.size - (previousIndex?.libraries?.size ?: 0)
                } else {
                    0
                }
                if (incremental && addedCount <= 0) {
                    toast(R.string.index_incremental_none)
                    return@onSuccess
                }

                val previousLibId = currentLib?.id
                val previousPath = if (binding.webView.isVisible) currentPath() else null

                index = scanned
                val pendingId = pendingLibId
                val pendingPage = pendingPath
                pendingLibId = null
                pendingPath = null

                if (pendingId != null && pendingPage != null) {
                    openIntent(pendingId, pendingPage)
                } else if (isInitial) {
                    selectLibrary(scanned.libraries.first(), INDEX_FILE)
                } else if (previousPath != null && previousLibId != null) {
                    val library = scanned.libraries.firstOrNull { it.id == previousLibId }
                    if (library != null) {
                        selectLibrary(library, previousPath)
                    } else {
                        currentLib = null
                        loader = null
                        showHomeLayout()
                    }
                } else {
                    val library = previousLibId?.let { id ->
                        scanned.libraries.firstOrNull { it.id == id }
                    }
                    currentLib = library
                    loader = library?.let { buildLoader(it) }
                    showHomeLayout()
                }

                renderPinnedItems()
                val fileCount = scanned.libraries.sumOf { it.files.size }
                when {
                    isInitial ->
                        toast(getString(R.string.index_imported, scanned.libraries.size, fileCount))

                    incremental -> toast(
                        getString(
                            R.string.index_incremental_done,
                            addedCount,
                            scanned.libraries.size,
                            fileCount
                        )
                    )

                    else ->
                        toast(getString(R.string.index_updated, scanned.libraries.size, fileCount))
                }
            }.onFailure { error ->
                toast(getString(R.string.scan_failed, error.message ?: getString(R.string.unknown_error)))
            }
        }
    }

    private fun rescanLibrary(library: DocLibrary) {
        val current = index ?: return
        if (scanning) return
        scanning = true
        showBusy(true, R.string.scanning)
        binding.scanText.text = getString(R.string.rescanning_library, library.name)
        val treeUri = Uri.parse(current.treeUri)

        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val updated = SafScanner.rescanLibrary(
                        contentResolver,
                        treeUri,
                        library
                    )
                    val updatedIndex = current.copy(
                        libraries = current.libraries.map {
                            if (it.id == updated.id) updated else it
                        }
                    )
                    IndexStore.save(this@MainActivity, updatedIndex)
                    updatedIndex to updated
                }
            }

            scanning = false
            if (isFinishing || isDestroyed) return@launch
            showBusy(false)

            result.onSuccess { (updatedIndex, updated) ->
                index = updatedIndex
                val viewingThisLibrary =
                    binding.webView.isVisible && currentLib?.id == updated.id
                if (viewingThisLibrary) {
                    selectLibrary(updated, currentPath())
                } else if (currentLib?.id == updated.id) {
                    currentLib = updated
                    loader = buildLoader(updated)
                }
                renderPinnedItems()
                toast(
                    getString(
                        R.string.library_rescanned,
                        updated.name,
                        updated.files.size
                    )
                )
            }.onFailure { error ->
                toast(
                    getString(
                        R.string.scan_failed,
                        error.message ?: getString(R.string.unknown_error)
                    )
                )
            }
        }
    }

    private fun maybeAutoPick() {
        if (!allowAutoPicker || initialPickerLaunched) return
        initialPickerLaunched = true
        pickDirectory.launch(null)
    }

    private fun openIntent(libId: String, path: String) {
        val current = index
        if (current == null) {
            pendingLibId = libId
            pendingPath = path
            return
        }

        val library = current.libraries.firstOrNull { it.id == libId }
        if (library == null) {
            toast(R.string.library_changed)
            val fallback = current.libraries.firstOrNull()
            if (fallback != null) {
                selectLibrary(fallback, INDEX_FILE)
            } else {
                showHomeLayout()
            }
            return
        }
        selectLibrary(library, path)
    }

    private fun showBusy(show: Boolean, messageRes: Int = R.string.scanning) {
        binding.scanText.setText(messageRes)
        binding.scanOverlay.isVisible = show
    }

    private fun currentPath(): String {
        val url = binding.webView.url ?: return INDEX_FILE
        return pathFromUrl(url) ?: INDEX_FILE
    }

    private fun pathFromUrl(url: String): String? {
        val uri = Uri.parse(url)
        if (!isAppAssetUrl(uri)) return null
        val path = uri.path ?: return null
        val trimmed = path.trimStart('/')
        return when {
            trimmed.isEmpty() -> INDEX_FILE
            trimmed.endsWith('/') -> trimmed + INDEX_FILE
            else -> trimmed
        }
    }

    private fun isAppAssetUrl(uri: Uri): Boolean =
        uri.scheme == "https" && uri.host == "appassets.androidplatform.net"

    private fun updateDisplayTitle(library: DocLibrary) {
        val pageTitle = binding.webView.title?.trim()
        val badTitle = pageTitle.isNullOrBlank() ||
            pageTitle.startsWith("http://", ignoreCase = true) ||
            pageTitle.startsWith("https://", ignoreCase = true)
        binding.tvTitle.text = when {
            badTitle -> library.name
            pageTitle.equals(library.name, ignoreCase = true) -> pageTitle
            else -> "${library.name} · $pageTitle"
        }
    }

    private fun pageTitle(): String {
        val path = currentPath()
        val fallback = path.trimEnd('/').substringAfterLast('/').ifBlank { path }
        val title = binding.webView.title?.trim()
        return when {
            title.isNullOrBlank() -> fallback
            title.startsWith("http://", ignoreCase = true) ||
                title.startsWith("https://", ignoreCase = true) -> fallback
            else -> title
        }
    }

    private fun urlFor(path: String): String =
        BASE + Uri.encode(path.trimStart('/'), "/")

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun toast(messageRes: Int) {
        toast(getString(messageRes))
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)

        val libId = intent.getStringExtra(Shortcuts.EXTRA_LIB_ID)
        val path = intent.getStringExtra(Shortcuts.EXTRA_PATH)
        if (libId == null || path == null) return

        if (index == null) {
            pendingLibId = libId
            pendingPath = path
        } else {
            openIntent(libId, path)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val columns = if (newConfig.screenWidthDp >= 420) 4 else 3
        (binding.pinnedGrid.layoutManager as? GridLayoutManager)?.spanCount = columns
    }

    override fun onResume() {
        super.onResume()
        binding.webView.onResume()
    }

    override fun onPause() {
        binding.webView.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        binding.webView.destroy()
        super.onDestroy()
    }

    private data class PinnedDisplay(
        val item: PinnedItem,
        val title: String,
        val color: Int
    )

    private inner class PinnedAdapter(
        private val onClick: (PinnedItem) -> Unit,
        private val onLongClick: (PinnedItem) -> Unit
    ) : RecyclerView.Adapter<PinnedAdapter.Holder>() {

        private var items: List<PinnedDisplay> = emptyList()

        inner class Holder(val binding: ItemPinnedBinding) :
            RecyclerView.ViewHolder(binding.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val itemBinding = ItemPinnedBinding.inflate(
                LayoutInflater.from(parent.context),
                parent,
                false
            )
            return Holder(itemBinding)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val display = items[position]
            val item = display.item

            holder.binding.tvIcon.text = IconPalette.initialOf(display.title)
            holder.binding.tvIcon.setTextColor(IconPalette.contentColor(display.color))
            holder.binding.tvIcon.background = IconPalette.iconBackground(
                display.color,
                dp(16).toFloat(),
                resources.displayMetrics.density
            )
            holder.binding.tvTitle.text = display.title
            holder.binding.root.contentDescription = display.title
            holder.binding.root.setOnClickListener { onClick(item) }
            holder.binding.root.setOnLongClickListener {
                onLongClick(item)
                true
            }
        }

        override fun getItemCount(): Int = items.size

        fun submit(newItems: List<PinnedDisplay>) {
            items = newItems
            notifyDataSetChanged()
        }
    }
}
