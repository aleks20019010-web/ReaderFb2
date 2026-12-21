package com.nightread.app.ui

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.Fragment
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.nightread.app.MainActivity
import com.nightread.app.R
import com.nightread.app.data.BookEntity
import com.nightread.app.data.opds.OpdsAcquisition
import com.nightread.app.data.opds.OpdsCatalog
import com.nightread.app.data.opds.OpdsCatalogStore
import com.nightread.app.data.opds.OpdsEntry
import com.nightread.app.data.opds.OpdsFeed
import com.nightread.app.data.opds.OpdsRepository
import kotlinx.coroutines.launch

class OpdsCatalogFragment : Fragment() {

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        return inflater.inflate(R.layout.fragment_opds_catalog, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val composeView = view.findViewById<ComposeView>(R.id.composeOpdsView)
        composeView?.setContent {
            com.nightread.app.ui.theme.MyApplicationTheme {
                OpdsCatalogScreen(
                    onMenuClicked = { (activity as? MainActivity)?.openDrawer() },
                    onOpenBookReader = { book ->
                        val ctx = context ?: return@OpdsCatalogScreen
                        val intent = Intent(ctx, BookReaderActivity::class.java).apply {
                            putExtra("BOOK_SHA1", book.sha1)
                        }
                        startActivity(intent)
                        activity?.overridePendingTransition(R.anim.fade_in_custom, R.anim.fade_out_custom)
                    }
                )
            }
        }
    }
}

private data class OpdsFeedCrumb(
    val title: String,
    val feed: OpdsFeed
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OpdsCatalogScreen(
    onMenuClicked: () -> Unit,
    onOpenBookReader: (BookEntity) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val goldAccent = Color(0xFFE5C07B)
    val glassSurface = Color(0xFF141B2D).copy(alpha = 0.72f)
    val glassBorder = Color.White.copy(alpha = 0.16f)

    var catalogs by remember { mutableStateOf(OpdsCatalogStore.getCatalogs(context)) }
    var activeCatalog by remember { mutableStateOf<OpdsCatalog?>(null) }
    var feedStack by remember { mutableStateOf<List<OpdsFeedCrumb>>(emptyList()) }
    var isLoading by remember { mutableStateOf(false) }
    var isLoadingMore by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    var isSearchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }

    var showEditCatalogDialog by remember { mutableStateOf(false) }
    var editingCatalog by remember { mutableStateOf<OpdsCatalog?>(null) }

    var selectedEntry by remember { mutableStateOf<OpdsEntry?>(null) }
    var isDownloading by remember { mutableStateOf(false) }
    var downloadProgress by remember { mutableIntStateOf(0) }
    var downloadedBook by remember { mutableStateOf<BookEntity?>(null) }
    var downloadStatusMessage by remember { mutableStateOf<String?>(null) }

    val currentCrumb = feedStack.lastOrNull()
    val currentFeed = currentCrumb?.feed

    fun loadCatalogUrl(catalog: OpdsCatalog, url: String, pushCrumbTitle: String? = null, replaceTop: Boolean = false) {
        scope.launch {
            isLoading = true
            errorMessage = null
            try {
                val feed = OpdsRepository.fetchFeed(catalog, url)
                val title = pushCrumbTitle?.takeIf { it.isNotBlank() }
                    ?: feed.title.ifBlank { catalog.name }
                feedStack = when {
                    replaceTop && feedStack.isNotEmpty() -> feedStack.dropLast(1) + OpdsFeedCrumb(title, feed)
                    else -> feedStack + OpdsFeedCrumb(title, feed)
                }
            } catch (t: Throwable) {
                errorMessage = t.localizedMessage ?: context.getString(R.string.opds_load_error)
            } finally {
                isLoading = false
            }
        }
    }

    fun openCatalog(catalog: OpdsCatalog) {
        activeCatalog = catalog
        feedStack = emptyList()
        isSearchOpen = false
        searchQuery = ""
        loadCatalogUrl(catalog, catalog.url, pushCrumbTitle = catalog.name)
    }

    fun navigateUp(): Boolean {
        if (activeCatalog == null) return false
        if (feedStack.size > 1) {
            feedStack = feedStack.dropLast(1)
            errorMessage = null
            return true
        }
        activeCatalog = null
        feedStack = emptyList()
        isSearchOpen = false
        searchQuery = ""
        errorMessage = null
        return true
    }

    BackHandler(enabled = activeCatalog != null) {
        navigateUp()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // Glassmorphic Header
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color(0xFF1F2A44).copy(alpha = 0.80f),
                            Color(0xFF121828).copy(alpha = 0.74f)
                        )
                    )
                )
                .border(1.dp, glassBorder, RoundedCornerShape(18.dp))
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = {
                        if (!navigateUp()) {
                            onMenuClicked()
                        }
                    },
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.08f))
                ) {
                    Icon(
                        imageVector = if (activeCatalog != null) {
                            Icons.AutoMirrored.Filled.ArrowBack
                        } else {
                            Icons.Default.Menu
                        },
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }

                Spacer(modifier = Modifier.width(10.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = currentCrumb?.title
                            ?: activeCatalog?.name
                            ?: stringResource(R.string.opds_title),
                        color = Color.White,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (activeCatalog != null && feedStack.size > 1) {
                        Text(
                            text = activeCatalog?.name.orEmpty(),
                            color = goldAccent.copy(alpha = 0.9f),
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                if (activeCatalog == null) {
                    IconButton(
                        onClick = {
                            editingCatalog = null
                            showEditCatalogDialog = true
                        },
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(goldAccent.copy(alpha = 0.18f))
                            .border(1.dp, goldAccent.copy(alpha = 0.45f), CircleShape)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = stringResource(R.string.opds_add_catalog),
                            tint = goldAccent,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                } else {
                    if (currentFeed?.searchTemplateUrl != null) {
                        IconButton(
                            onClick = { isSearchOpen = !isSearchOpen },
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isSearchOpen) goldAccent.copy(alpha = 0.22f)
                                    else Color.White.copy(alpha = 0.08f)
                                )
                        ) {
                            Icon(
                                imageVector = if (isSearchOpen) Icons.Default.Close else Icons.Default.Search,
                                contentDescription = stringResource(R.string.opds_search_hint),
                                tint = if (isSearchOpen) goldAccent else Color.White,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                    }
                    IconButton(
                        onClick = {
                            val cat = activeCatalog ?: return@IconButton
                            val url = currentFeed?.feedUrl ?: cat.url
                            loadCatalogUrl(cat, url, pushCrumbTitle = currentCrumb?.title, replaceTop = true)
                        },
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.08f))
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        // Optional OPDS Search Bar
        val searchTemplate = currentFeed?.searchTemplateUrl
        val currentActiveCatalog = activeCatalog
        if (currentActiveCatalog != null && isSearchOpen && !searchTemplate.isNullOrBlank()) {
            val template = searchTemplate
            val cat = currentActiveCatalog
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 2.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(glassSurface)
                    .border(1.dp, glassBorder, RoundedCornerShape(14.dp))
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = {
                        Text(
                            text = stringResource(R.string.opds_search_hint),
                            color = Color.White.copy(alpha = 0.55f),
                            fontSize = 13.sp
                        )
                    },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedBorderColor = Color.Transparent,
                        unfocusedBorderColor = Color.Transparent,
                        cursorColor = goldAccent
                    ),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(
                        onSearch = {
                            val q = searchQuery.trim()
                            if (q.isNotEmpty()) {
                                scope.launch {
                                    isLoading = true
                                    errorMessage = null
                                    try {
                                        val resFeed = OpdsRepository.searchFeed(cat, template, q)
                                        feedStack = feedStack + OpdsFeedCrumb(
                                            title = "${context.getString(R.string.opds_search_results)}: $q",
                                            feed = resFeed
                                        )
                                    } catch (t: Throwable) {
                                        errorMessage = t.localizedMessage ?: context.getString(R.string.opds_load_error)
                                    } finally {
                                        isLoading = false
                                    }
                                }
                            }
                        }
                    ),
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = {
                        val q = searchQuery.trim()
                        if (q.isNotEmpty()) {
                            scope.launch {
                                isLoading = true
                                errorMessage = null
                                try {
                                    val resFeed = OpdsRepository.searchFeed(cat, template, q)
                                    feedStack = feedStack + OpdsFeedCrumb(
                                        title = "${context.getString(R.string.opds_search_results)}: $q",
                                        feed = resFeed
                                    )
                                } catch (t: Throwable) {
                                    errorMessage = t.localizedMessage ?: context.getString(R.string.opds_load_error)
                                } finally {
                                    isLoading = false
                                }
                            }
                        }
                    }
                ) {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = null,
                        tint = goldAccent
                    )
                }
            }
        }

        // Content Body
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp)
        ) {
            when {
                isLoading -> {
                    Column(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator(color = goldAccent)
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = stringResource(R.string.opds_loading),
                            color = Color.White.copy(alpha = 0.85f),
                            fontSize = 14.sp
                        )
                    }
                }

                errorMessage != null -> {
                    Surface(
                        color = glassSurface,
                        shape = RoundedCornerShape(18.dp),
                        border = BorderStroke(1.dp, Color(0xFFD94A4A).copy(alpha = 0.5f)),
                        modifier = Modifier
                            .align(Alignment.Center)
                            .fillMaxWidth()
                            .padding(16.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = errorMessage.orEmpty(),
                                color = Color.White,
                                fontSize = 14.sp
                            )
                            Spacer(modifier = Modifier.height(14.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                OutlinedButton(
                                    onClick = { navigateUp() },
                                    border = BorderStroke(1.dp, glassBorder)
                                ) {
                                    Text(stringResource(R.string.bs_back), color = Color.White)
                                }
                                Button(
                                    onClick = {
                                        val cat = activeCatalog
                                        if (cat != null) {
                                            val url = currentFeed?.feedUrl ?: cat.url
                                            loadCatalogUrl(cat, url, replaceTop = feedStack.isNotEmpty())
                                        } else {
                                            errorMessage = null
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = goldAccent)
                                ) {
                                    Text(stringResource(R.string.opds_retry), color = Color(0xFF12141A))
                                }
                            }
                        }
                    }
                }

                activeCatalog == null -> {
                    LazyColumn(
                        contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        item {
                            Text(
                                text = stringResource(R.string.opds_catalogs_subtitle),
                                color = Color.White.copy(alpha = 0.72f),
                                fontSize = 12.5.sp,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                            )
                        }

                        items(catalogs, key = { it.id }) { catalog ->
                            Surface(
                                color = glassSurface,
                                shape = RoundedCornerShape(16.dp),
                                border = BorderStroke(1.dp, glassBorder),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(16.dp))
                                    .clickable { openCatalog(catalog) }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(42.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(goldAccent.copy(alpha = 0.16f))
                                            .border(1.dp, goldAccent.copy(alpha = 0.35f), RoundedCornerShape(12.dp)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Public,
                                            contentDescription = null,
                                            tint = goldAccent,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = catalog.name,
                                            color = Color.White,
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(
                                            text = catalog.url,
                                            color = Color.White.copy(alpha = 0.65f),
                                            fontSize = 11.5.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            editingCatalog = catalog
                                            showEditCatalogDialog = true
                                        },
                                        modifier = Modifier.size(34.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Edit,
                                            contentDescription = null,
                                            tint = Color.White.copy(alpha = 0.72f),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            catalogs = OpdsCatalogStore.deleteCatalog(context, catalog.id)
                                        },
                                        modifier = Modifier.size(34.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Delete,
                                            contentDescription = null,
                                            tint = Color(0xFFE57373),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }

                        item {
                            Spacer(modifier = Modifier.height(4.dp))
                            Surface(
                                color = Color.White.copy(alpha = 0.06f),
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.dp, goldAccent.copy(alpha = 0.35f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable {
                                        editingCatalog = null
                                        showEditCatalogDialog = true
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Add,
                                        contentDescription = null,
                                        tint = goldAccent,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = stringResource(R.string.opds_add_catalog),
                                        color = goldAccent,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    }
                }

                currentFeed != null -> {
                    val entries = currentFeed.entries
                    if (entries.isEmpty()) {
                        Text(
                            text = stringResource(R.string.opds_empty_feed),
                            color = Color.White.copy(alpha = 0.75f),
                            fontSize = 14.sp,
                            modifier = Modifier.align(Alignment.Center)
                        )
                    } else {
                        val cat = activeCatalog!!
                        LazyColumn(
                            contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(entries, key = { it.id }) { entry ->
                                if (entry.isBookEntry) {
                                    OpdsBookEntryCard(
                                        entry = entry,
                                        glassSurface = glassSurface,
                                        glassBorder = glassBorder,
                                        goldAccent = goldAccent,
                                        onClick = {
                                            selectedEntry = entry
                                            downloadedBook = null
                                            downloadStatusMessage = null
                                            downloadProgress = 0
                                            isDownloading = false
                                        }
                                    )
                                } else {
                                    OpdsNavigationEntryCard(
                                        entry = entry,
                                        glassSurface = glassSurface,
                                        glassBorder = glassBorder,
                                        goldAccent = goldAccent,
                                        onClick = {
                                            val href = entry.navigationHref
                                            if (!href.isNullOrBlank()) {
                                                loadCatalogUrl(cat, href, pushCrumbTitle = entry.title)
                                            }
                                        }
                                    )
                                }
                            }

                            val nextPageUrl = currentFeed.nextPageUrl
                            if (!nextPageUrl.isNullOrBlank()) {
                                item {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 8.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (isLoadingMore) {
                                            CircularProgressIndicator(
                                                color = goldAccent,
                                                modifier = Modifier.size(28.dp),
                                                strokeWidth = 2.5.dp
                                            )
                                        } else {
                                            OutlinedButton(
                                                onClick = {
                                                    val nextUrl = nextPageUrl
                                                    scope.launch {
                                                        isLoadingMore = true
                                                        try {
                                                            val nextFeed = OpdsRepository.fetchFeed(cat, nextUrl)
                                                            val merged = currentFeed.copy(
                                                                nextPageUrl = nextFeed.nextPageUrl,
                                                                entries = (currentFeed.entries + nextFeed.entries)
                                                                    .distinctBy { it.id }
                                                            )
                                                            feedStack = feedStack.dropLast(1) + OpdsFeedCrumb(
                                                                title = currentCrumb?.title.orEmpty(),
                                                                feed = merged
                                                            )
                                                        } catch (t: Throwable) {
                                                            CustomToast.show(
                                                                context,
                                                                t.localizedMessage ?: context.getString(R.string.opds_load_error)
                                                            )
                                                        } finally {
                                                            isLoadingMore = false
                                                        }
                                                    }
                                                },
                                                border = BorderStroke(1.dp, goldAccent.copy(alpha = 0.5f)),
                                                shape = RoundedCornerShape(12.dp)
                                            ) {
                                                Text(
                                                    text = stringResource(R.string.opds_load_more),
                                                    color = goldAccent
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Add / Edit Catalog Glass Dialog
    if (showEditCatalogDialog) {
        OpdsEditCatalogDialog(
            initial = editingCatalog,
            onDismiss = { showEditCatalogDialog = false },
            onSave = { name, url, user, pass ->
                catalogs = OpdsCatalogStore.upsertCatalog(
                    context = context,
                    id = editingCatalog?.id,
                    name = name,
                    url = url,
                    username = user,
                    password = pass
                )
                showEditCatalogDialog = false
            }
        )
    }

    // Book Detail & Download Glass Dialog
    selectedEntry?.let { entry ->
        val cat = activeCatalog
        if (cat != null) {
            OpdsBookDetailDialog(
                entry = entry,
                isDownloading = isDownloading,
                downloadProgress = downloadProgress,
                downloadedBook = downloadedBook,
                statusMessage = downloadStatusMessage,
                onDismiss = {
                    if (!isDownloading) {
                        selectedEntry = null
                    }
                },
                onDownload = { acq ->
                    scope.launch {
                        isDownloading = true
                        downloadProgress = 0
                        downloadStatusMessage = null
                        val result = OpdsRepository.downloadAndImportBook(
                            context = context,
                            catalog = cat,
                            entry = entry,
                            acquisition = acq,
                            onProgress = { pct -> downloadProgress = pct }
                        )
                        isDownloading = false
                        if (result.success && result.book != null) {
                            downloadedBook = result.book
                            downloadStatusMessage = if (result.alreadyInLibrary) {
                                context.getString(R.string.opds_already_in_library)
                            } else {
                                context.getString(R.string.opds_downloaded_ready)
                            }
                            CustomToast.show(context, downloadStatusMessage.orEmpty())
                        } else {
                            downloadStatusMessage = result.message.ifBlank {
                                context.getString(R.string.opds_download_error)
                            }
                        }
                    }
                },
                onOpenBook = { book ->
                    selectedEntry = null
                    onOpenBookReader(book)
                }
            )
        }
    }
}

@Composable
private fun OpdsNavigationEntryCard(
    entry: OpdsEntry,
    glassSurface: Color,
    glassBorder: Color,
    goldAccent: Color,
    onClick: () -> Unit
) {
    Surface(
        color = glassSurface,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, glassBorder),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(enabled = !entry.navigationHref.isNullOrBlank(), onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.FolderOpen,
                contentDescription = null,
                tint = goldAccent,
                modifier = Modifier.size(22.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.title,
                    color = Color.White,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (entry.summary.isNotBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = entry.summary,
                        color = Color.White.copy(alpha = 0.65f),
                        fontSize = 11.5.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.6f)
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OpdsBookEntryCard(
    entry: OpdsEntry,
    glassSurface: Color,
    glassBorder: Color,
    goldAccent: Color,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    Surface(
        color = glassSurface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, glassBorder),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .width(54.dp)
                    .height(78.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.White.copy(alpha = 0.08f))
                    .border(1.dp, glassBorder, RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.MenuBook,
                    contentDescription = null,
                    tint = goldAccent.copy(alpha = 0.7f),
                    modifier = Modifier.size(24.dp)
                )
                val imgUrl = entry.thumbnailUrl ?: entry.coverUrl
                if (!imgUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = ImageRequest.Builder(context)
                            .data(imgUrl)
                            .crossfade(true)
                            .build(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.title,
                    color = Color.White,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (entry.authors.isNotBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = entry.authors,
                        color = Color.White.copy(alpha = 0.72f),
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (entry.summary.isNotBlank()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = entry.summary,
                        color = Color.White.copy(alpha = 0.6f),
                        fontSize = 11.5.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    entry.acquisitions.forEach { acq ->
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(goldAccent.copy(alpha = 0.16f))
                                .border(1.dp, goldAccent.copy(alpha = 0.4f), RoundedCornerShape(6.dp))
                                .padding(horizontal = 7.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = acq.formatLabel,
                                color = goldAccent,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OpdsEditCatalogDialog(
    initial: OpdsCatalog?,
    onDismiss: () -> Unit,
    onSave: (String, String, String, String) -> Unit
) {
    val goldAccent = Color(0xFFE5C07B)
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var url by remember { mutableStateOf(initial?.url.orEmpty()) }
    var username by remember { mutableStateOf(initial?.username.orEmpty()) }
    var password by remember { mutableStateOf(initial?.password.orEmpty()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF141B2D).copy(alpha = 0.94f),
        titleContentColor = Color.White,
        textContentColor = Color.White,
        shape = RoundedCornerShape(22.dp),
        title = {
            Text(
                text = if (initial == null) {
                    stringResource(R.string.opds_add_catalog)
                } else {
                    stringResource(R.string.opds_edit_catalog)
                },
                fontWeight = FontWeight.Bold,
                fontSize = 17.sp
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.opds_field_name)) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedBorderColor = goldAccent,
                        unfocusedBorderColor = Color.White.copy(alpha = 0.25f),
                        focusedLabelColor = goldAccent,
                        unfocusedLabelColor = Color.White.copy(alpha = 0.65f)
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text(stringResource(R.string.opds_field_url)) },
                    placeholder = { Text("https://example.org/opds", color = Color.White.copy(alpha = 0.4f)) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedBorderColor = goldAccent,
                        unfocusedBorderColor = Color.White.copy(alpha = 0.25f),
                        focusedLabelColor = goldAccent,
                        unfocusedLabelColor = Color.White.copy(alpha = 0.65f)
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text(stringResource(R.string.opds_field_username)) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedBorderColor = goldAccent,
                        unfocusedBorderColor = Color.White.copy(alpha = 0.25f),
                        focusedLabelColor = goldAccent,
                        unfocusedLabelColor = Color.White.copy(alpha = 0.65f)
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text(stringResource(R.string.opds_field_password)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedBorderColor = goldAccent,
                        unfocusedBorderColor = Color.White.copy(alpha = 0.25f),
                        focusedLabelColor = goldAccent,
                        unfocusedLabelColor = Color.White.copy(alpha = 0.65f)
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (name.trim().isNotEmpty() && url.trim().isNotEmpty()) {
                        onSave(name, url, username, password)
                    }
                },
                enabled = name.trim().isNotEmpty() && url.trim().isNotEmpty(),
                colors = ButtonDefaults.buttonColors(containerColor = goldAccent)
            ) {
                Text(stringResource(R.string.shelf_save_action), color = Color(0xFF12141A))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel), color = Color.White.copy(alpha = 0.78f))
            }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OpdsBookDetailDialog(
    entry: OpdsEntry,
    isDownloading: Boolean,
    downloadProgress: Int,
    downloadedBook: BookEntity?,
    statusMessage: String?,
    onDismiss: () -> Unit,
    onDownload: (OpdsAcquisition) -> Unit,
    onOpenBook: (BookEntity) -> Unit
) {
    val context = LocalContext.current
    val goldAccent = Color(0xFFE5C07B)
    val glassBorder = Color.White.copy(alpha = 0.16f)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF141B2D).copy(alpha = 0.94f),
        titleContentColor = Color.White,
        textContentColor = Color.White,
        shape = RoundedCornerShape(22.dp),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .width(56.dp)
                        .height(82.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.White.copy(alpha = 0.08f))
                        .border(1.dp, glassBorder, RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.MenuBook,
                        contentDescription = null,
                        tint = goldAccent,
                        modifier = Modifier.size(24.dp)
                    )
                    val cover = entry.coverUrl ?: entry.thumbnailUrl
                    if (!cover.isNullOrBlank()) {
                        AsyncImage(
                            model = ImageRequest.Builder(context)
                                .data(cover)
                                .crossfade(true)
                                .build(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = entry.title,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (entry.authors.isNotBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = entry.authors,
                            color = goldAccent.copy(alpha = 0.9f),
                            fontSize = 12.5.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (entry.summary.isNotBlank()) {
                    Text(
                        text = entry.summary,
                        color = Color.White.copy(alpha = 0.85f),
                        fontSize = 13.sp,
                        lineHeight = 18.sp
                    )
                }

                if (isDownloading) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        LinearProgressIndicator(
                            progress = {
                                if (downloadProgress > 0) (downloadProgress / 100f).coerceIn(0f, 1f) else 0.15f
                            },
                            color = goldAccent,
                            trackColor = Color.White.copy(alpha = 0.14f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp))
                        )
                        Text(
                            text = if (downloadProgress > 0) {
                                stringResource(R.string.opds_downloading_pct, downloadProgress)
                            } else {
                                stringResource(R.string.opds_downloading)
                            },
                            color = goldAccent,
                            fontSize = 12.sp
                        )
                    }
                }

                if (!statusMessage.isNullOrBlank()) {
                    Text(
                        text = statusMessage,
                        color = if (downloadedBook != null) Color(0xFF81C784) else Color(0xFFE57373),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                }

                if (downloadedBook == null && !isDownloading) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        entry.acquisitions.forEach { acq ->
                            Button(
                                onClick = { onDownload(acq) },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = goldAccent.copy(alpha = 0.2f),
                                    contentColor = goldAccent
                                ),
                                border = BorderStroke(1.dp, goldAccent.copy(alpha = 0.55f)),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CloudDownload,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.opds_download_format, acq.formatLabel),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (downloadedBook != null) {
                Button(
                    onClick = { onOpenBook(downloadedBook) },
                    colors = ButtonDefaults.buttonColors(containerColor = goldAccent)
                ) {
                    Text(
                        text = stringResource(R.string.opds_read_now),
                        color = Color(0xFF12141A),
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isDownloading
            ) {
                Text(
                    text = stringResource(R.string.cancel),
                    color = Color.White.copy(alpha = 0.8f)
                )
            }
        }
    )
}
