package com.lightworldtech.tobiassistant.ui.documents

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lightworldtech.tobiassistant.R
import com.lightworldtech.tobiassistant.TobiApplication
import com.lightworldtech.tobiassistant.data.db.DocumentEntity
import com.lightworldtech.tobiassistant.data.repository.DocumentQuery
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * My Documents (TA-001A §5): debounced search across titles, original file
 * names and the FULL TEXT of every page (FTS), filters by type, reading
 * status, bookmarks and import/opened/READING-date ranges, sorting, live
 * result counts and accessible empty/loading states. All queries run on the
 * repository's indexed SQL; the list is a virtualized LazyColumn.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DocumentsScreen(app: TobiApplication, onOpen: (Long) -> Unit, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var searchText by remember { mutableStateOf("") }
    var typeFilter by remember { mutableStateOf<String?>(null) }
    var statusFilter by remember { mutableStateOf<String?>(null) }
    var bookmarkedOnly by remember { mutableStateOf(false) }
    var sort by remember { mutableStateOf(DocumentQuery.Sort.RECENTLY_READ) }
    var importStart by remember { mutableStateOf<Long?>(null) }
    var importEnd by remember { mutableStateOf<Long?>(null) }
    var openedStart by remember { mutableStateOf<Long?>(null) }
    var openedEnd by remember { mutableStateOf<Long?>(null) }
    var readStart by remember { mutableStateOf<Long?>(null) }
    var readEnd by remember { mutableStateOf<Long?>(null) }
    var showFilters by remember { mutableStateOf(false) }
    var dateField by remember { mutableStateOf<String?>(null) }

    var documents by remember { mutableStateOf<List<DocumentEntity>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var statusMessage by remember { mutableStateOf("") }
    var pendingDelete by remember { mutableStateOf<DocumentEntity?>(null) }

    // §5: 300 ms debounce — typing stays responsive on huge libraries.
    LaunchedEffect(Unit) {
        snapshotFlow {
            DocumentQuery(
                searchText = searchText.ifBlank { null },
                sourceType = typeFilter,
                importStartMs = importStart,
                importEndMs = importEnd,
                openedStartMs = openedStart,
                openedEndMs = openedEnd,
                readStartMs = readStart,
                readEndMs = readEnd,
                bookmarkedOnly = bookmarkedOnly,
                status = statusFilter,
                sort = sort
            )
        }
            .debounce(300)
            .distinctUntilChanged()
            .collect { query ->
                loading = true
                val result = withContext(Dispatchers.IO) {
                    try { app.documents.queryDocuments(query) } catch (_: Exception) { emptyList() }
                }
                documents = result
                loading = false
            }
    }

    val hasFilters = searchText.isNotBlank() || typeFilter != null || statusFilter != null ||
        bookmarkedOnly || importStart != null || importEnd != null ||
        openedStart != null || openedEnd != null || readStart != null || readEnd != null

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.documents_title), style = MaterialTheme.typography.titleLarge) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
                actions = {
                    IconButton(onClick = { showFilters = !showFilters }) {
                        Icon(
                            Icons.Filled.List,
                            contentDescription = stringResource(R.string.documents_filter),
                            tint = if (hasFilters) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            )
        }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            // Search row
            val searchHint = stringResource(R.string.documents_search_hint)
            OutlinedTextField(
                value = searchText,
                onValueChange = { searchText = it },
                label = { Text(searchHint) },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
            )

            // Sort row + result count (live region)
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    if (loading) stringResource(R.string.documents_loading)
                    else stringResource(R.string.documents_results_count, documents.size),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                )
                SortMenu(sort) { sort = it }
            }

            // Filter chips (quick filters)
            if (showFilters) {
                Surface(tonalElevation = 2.dp, color = MaterialTheme.colorScheme.surfaceVariant) {
                    Column(
                        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = typeFilter == null,
                                onClick = { typeFilter = null },
                                label = { Text(stringResource(R.string.documents_filter_all)) }
                            )
                            FilterChip(
                                selected = typeFilter == "pdf",
                                onClick = { typeFilter = if (typeFilter == "pdf") null else "pdf" },
                                label = { Text(stringResource(R.string.documents_filter_pdfs)) }
                            )
                            FilterChip(
                                selected = typeFilter == "image",
                                onClick = { typeFilter = if (typeFilter == "image") null else "image" },
                                label = { Text(stringResource(R.string.documents_filter_images)) }
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = statusFilter == null,
                                onClick = { statusFilter = null },
                                label = { Text(stringResource(R.string.documents_filter_all)) }
                            )
                            FilterChip(
                                selected = statusFilter == "unread",
                                onClick = { statusFilter = if (statusFilter == "unread") null else "unread" },
                                label = { Text(stringResource(R.string.documents_status_unread)) }
                            )
                            FilterChip(
                                selected = statusFilter == "in_progress",
                                onClick = { statusFilter = if (statusFilter == "in_progress") null else "in_progress" },
                                label = { Text(stringResource(R.string.documents_status_in_progress)) }
                            )
                            FilterChip(
                                selected = statusFilter == "completed",
                                onClick = { statusFilter = if (statusFilter == "completed") null else "completed" },
                                label = { Text(stringResource(R.string.documents_status_completed)) }
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(stringResource(R.string.documents_filter_bookmarked), style = MaterialTheme.typography.bodyLarge)
                            Switch(checked = bookmarkedOnly, onCheckedChange = { bookmarkedOnly = it })
                        }
                        DateRangeRow(stringResource(R.string.documents_filter_imported),
                            importStart, importEnd, { dateField = "importStart" }, { dateField = "importEnd" })
                        DateRangeRow(stringResource(R.string.documents_filter_opened),
                            openedStart, openedEnd, { dateField = "openedStart" }, { dateField = "openedEnd" })
                        DateRangeRow(stringResource(R.string.documents_filter_read),
                            readStart, readEnd, { dateField = "readStart" }, { dateField = "readEnd" })
                        if (hasFilters) {
                            OutlinedButton(onClick = {
                                searchText = ""; typeFilter = null; statusFilter = null
                                bookmarkedOnly = false; importStart = null; importEnd = null
                                openedStart = null; openedEnd = null; readStart = null; readEnd = null
                            }) {
                                Text(stringResource(R.string.documents_clear_filters))
                            }
                        }
                    }
                }
            }

            // List / empty / loading states (§5)
            if (!loading && documents.isEmpty()) {
                Column(
                    Modifier.fillMaxSize().padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        stringResource(R.string.documents_empty),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(Modifier.fillMaxSize()) {
                    items(documents, key = { it.id }) { doc ->
                        DocumentCard(
                            app = app,
                            doc = doc,
                            onOpen = { onOpen(doc.id) },
                            onDelete = { pendingDelete = doc }
                        )
                    }
                }
            }

            if (statusMessage.isNotEmpty()) {
                Text(
                    statusMessage,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }

    // Date picker dialog (§5: date range selection)
    dateField?.let { field ->
        val pickerState = rememberDatePickerState()
        DatePickerDialog(
            onDismissRequest = { dateField = null },
            confirmButton = {
                TextButton(onClick = {
                    val selected = pickerState.selectedDateMillis
                    when (field) {
                        "importStart" -> importStart = selected?.startOfDayUtc()
                        "importEnd" -> importEnd = selected?.endOfDayUtc()
                        "openedStart" -> openedStart = selected?.startOfDayUtc()
                        "openedEnd" -> openedEnd = selected?.endOfDayUtc()
                        "readStart" -> readStart = selected?.startOfDayUtc()
                        "readEnd" -> readEnd = selected?.endOfDayUtc()
                    }
                    dateField = null
                }) { Text(stringResource(R.string.action_close)) }
            },
            dismissButton = {
                TextButton(onClick = { dateField = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        ) {
            DatePicker(state = pickerState)
        }
    }

    // Deletion requires explicit confirmation (privacy directive §7).
    pendingDelete?.let { doc ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(stringResource(R.string.document_delete_confirm_title)) },
            text = { Text(stringResource(R.string.document_delete_confirm, doc.title)) },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        // DeleteReport: any files that could not be removed
                        // are announced, never silent (TA-001A P1-11).
                        val report = withContext(Dispatchers.IO) { app.documents.deleteDocument(doc.id) }
                        statusMessage = if (report.filesFailedToDelete > 0) {
                            (app as android.content.Context).getString(
                                R.string.document_delete_partial_failure, report.filesFailedToDelete
                            )
                        } else {
                            (app as android.content.Context).getString(R.string.document_delete_done)
                        }
                    }
                    pendingDelete = null
                }) {
                    Text(stringResource(R.string.document_delete_confirm_yes))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }
}

/** Local-day bounds for the UTC millis the Material date picker returns. */
private fun Long.startOfDayUtc(): Long {
    val calendar = Calendar.getInstance()
    calendar.timeInMillis = this
    calendar.set(Calendar.HOUR_OF_DAY, 0)
    calendar.set(Calendar.MINUTE, 0)
    calendar.set(Calendar.SECOND, 0)
    calendar.set(Calendar.MILLISECOND, 0)
    return calendar.timeInMillis
}

private fun Long.endOfDayUtc(): Long = startOfDayUtc() + TimeUnit.DAYS.toMillis(1) - 1

@Composable
private fun DocumentCard(
    app: TobiApplication,
    doc: DocumentEntity,
    onOpen: () -> Unit,
    onDelete: () -> Unit
) {
    val fmt = remember { SimpleDateFormat("d MMM yyyy, h:mm a", Locale.getDefault()) }
    val typeLabel = when (doc.sourceType) {
        "pdf" -> stringResource(R.string.documents_badge_pdf)
        "camera" -> stringResource(R.string.documents_badge_camera)
        else -> stringResource(R.string.documents_badge_image)
    }
    val statusLabel = when {
        doc.completed -> stringResource(R.string.documents_status_completed)
        doc.readingPosition >= 0 -> stringResource(R.string.documents_status_in_progress)
        else -> stringResource(R.string.documents_status_unread)
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .clickable(onClick = onOpen)
            .semantics {
                contentDescription = (app as android.content.Context).getString(
                    R.string.document_open
                ) + ": " + doc.title
            }
    ) {
        Row(
            Modifier.fillMaxWidth().padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = MaterialTheme.shapes.small
                    ) {
                        Text(
                            typeLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        statusLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Text(doc.title, style = MaterialTheme.typography.titleMedium)
                Text(
                    stringResource(R.string.document_pages, doc.pageCount) + " · " +
                        stringResource(R.string.document_last_opened, fmt.format(Date(doc.lastOpenedMs))),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = onDelete) {
                Icon(
                    Icons.Filled.Delete,
                    contentDescription = stringResource(R.string.document_delete)
                )
            }
        }
    }
}

@Composable
private fun SortMenu(current: DocumentQuery.Sort, onPick: (DocumentQuery.Sort) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { expanded = true }) {
        Text(stringResource(R.string.documents_sort) + ": " + sortLabel(current))
    }
    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
        DocumentQuery.Sort.entries.forEach { option ->
            DropdownMenuItem(
                text = { Text(sortLabel(option)) },
                onClick = {
                    onPick(option)
                    expanded = false
                }
            )
        }
    }
}

@Composable
private fun sortLabel(sort: DocumentQuery.Sort): String = when (sort) {
    DocumentQuery.Sort.TITLE -> stringResource(R.string.documents_sort_title)
    DocumentQuery.Sort.NEWEST -> stringResource(R.string.documents_sort_newest)
    DocumentQuery.Sort.OLDEST -> stringResource(R.string.documents_sort_oldest)
    DocumentQuery.Sort.RECENTLY_READ -> stringResource(R.string.documents_sort_recently_read)
}

@Composable
private fun DateRangeRow(
    label: String,
    startMs: Long?,
    endMs: Long?,
    onPickStart: () -> Unit,
    onPickEnd: () -> Unit
) {
    val fmt = remember { SimpleDateFormat("d MMM yyyy", Locale.getDefault()) }
    Column {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onPickStart) {
                Text(startMs?.let { fmt.format(Date(it)) } ?: stringResource(R.string.documents_date_any))
            }
            OutlinedButton(onClick = onPickEnd) {
                Text(endMs?.let { fmt.format(Date(it)) } ?: stringResource(R.string.documents_date_any))
            }
        }
    }
}
