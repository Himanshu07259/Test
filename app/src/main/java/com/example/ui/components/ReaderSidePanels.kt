package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.Bookmark
import com.example.model.PdfAnnotation
import com.example.model.PdfOutlineItem
import com.example.model.PdfSearchResult

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudyInspectorSheet(
    initialTab: Int,
    currentPage: Int,
    bookmarks: List<Bookmark>,
    outline: List<PdfOutlineItem>,
    annotations: List<PdfAnnotation>,
    searchQuery: String,
    isSearching: Boolean,
    searchResults: List<PdfSearchResult>,
    activeSearchIndex: Int,
    onSearchQueryChange: (String) -> Unit,
    onStepSearchMatch: (Int) -> Unit,
    onJumpToPage: (Int) -> Unit,
    onAddBookmark: (Int, String) -> Unit,
    onDeleteBookmark: (Bookmark) -> Unit,
    onDeleteAnnotation: (PdfAnnotation) -> Unit,
    onDismiss: () -> Unit
) {
    var selectedTab by remember(initialTab) { mutableIntStateOf(initialTab) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceVariant
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height(480.dp)
                .navigationBarsPadding()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Study Navigator", style = MaterialTheme.typography.headlineSmall)
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, "Close navigator")
                }
            }

            TabRow(
                selectedTabIndex = selectedTab,
                containerColor = MaterialTheme.colorScheme.surfaceVariant
            ) {
                Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text("Search") })
                Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text("Bookmarks") })
                Tab(selected = selectedTab == 2, onClick = { selectedTab = 2 }, text = { Text("Notes (${annotations.size})") })
            }

            when (selectedTab) {
                0 -> SearchTab(
                    query = searchQuery,
                    isSearching = isSearching,
                    results = searchResults,
                    activeIndex = activeSearchIndex,
                    onQueryChange = onSearchQueryChange,
                    onStep = onStepSearchMatch,
                    onSelectResult = { page ->
                        onJumpToPage(page)
                        onDismiss()
                    }
                )
                1 -> BookmarksAndOutlineTab(
                    currentPage = currentPage,
                    bookmarks = bookmarks,
                    outline = outline,
                    onAddBookmark = onAddBookmark,
                    onDeleteBookmark = onDeleteBookmark,
                    onJumpToPage = { page ->
                        onJumpToPage(page)
                        onDismiss()
                    }
                )
                2 -> AnnotationsIndexTab(
                    annotations = annotations,
                    onJumpToPage = { page ->
                        onJumpToPage(page)
                        onDismiss()
                    },
                    onDeleteAnnotation = onDeleteAnnotation
                )
            }
        }
    }
}

@Composable
private fun SearchTab(
    query: String,
    isSearching: Boolean,
    results: List<PdfSearchResult>,
    activeIndex: Int,
    onQueryChange: (String) -> Unit,
    onStep: (Int) -> Unit,
    onSelectResult: (Int) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            placeholder = { Text("Search text inside PDF…") },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        if (isSearching) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        if (results.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Match ${activeIndex + 1} of ${results.size}",
                    style = MaterialTheme.typography.labelMedium
                )
                Row {
                    IconButton(onClick = { onStep(-1) }) {
                        Icon(Icons.Filled.KeyboardArrowUp, "Previous match")
                    }
                    IconButton(onClick = { onStep(1) }) {
                        Icon(Icons.Filled.KeyboardArrowDown, "Next match")
                    }
                }
            }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(results) { idx, item ->
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = if (idx == activeIndex) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.small)
                        .clickable { onSelectResult(item.pageIndex) }
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = "Page ${item.pageIndex + 1}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(item.snippet, style = MaterialTheme.typography.bodySmall, maxLines = 3)
                    }
                }
            }
        }
    }
}

@Composable
private fun BookmarksAndOutlineTab(
    currentPage: Int,
    bookmarks: List<Bookmark>,
    outline: List<PdfOutlineItem>,
    onAddBookmark: (Int, String) -> Unit,
    onDeleteBookmark: (Bookmark) -> Unit,
    onJumpToPage: (Int) -> Unit
) {
    var newLabel by remember { mutableStateOf("") }
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = newLabel,
                    onValueChange = { newLabel = it },
                    placeholder = { Text("Bookmark page ${currentPage + 1}…") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = {
                    onAddBookmark(currentPage, newLabel.ifBlank { "Page ${currentPage + 1}" })
                    newLabel = ""
                }) {
                    Icon(Icons.Filled.Add, null, modifier = Modifier.size(18.dp))
                    Text("Add")
                }
            }
        }

        if (bookmarks.isNotEmpty()) {
            item { Text("Your Bookmarks", style = MaterialTheme.typography.titleSmall) }
            items(bookmarks, key = { it.id }) { bm ->
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.small)
                        .clickable { onJumpToPage(bm.pageIndex) }
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Filled.Bookmark, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(bm.label, style = MaterialTheme.typography.bodyMedium)
                            Text("Page ${bm.pageIndex + 1}", style = MaterialTheme.typography.labelSmall)
                        }
                        IconButton(onClick = { onDeleteBookmark(bm) }) {
                            Icon(Icons.Filled.DeleteOutline, "Delete bookmark")
                        }
                    }
                }
            }
        }

        if (outline.isNotEmpty()) {
            item {
                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                Text("Table of Contents", style = MaterialTheme.typography.titleSmall)
            }
            items(outline) { item ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onJumpToPage(item.pageIndex) }
                        .padding(start = (item.depth * 14).dp, top = 8.dp, bottom = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("p.${item.pageIndex + 1}", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
private fun AnnotationsIndexTab(
    annotations: List<PdfAnnotation>,
    onJumpToPage: (Int) -> Unit,
    onDeleteAnnotation: (PdfAnnotation) -> Unit
) {
    if (annotations.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                text = "Highlights, drawings, and sticky notes you create will appear here.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(24.dp)
            )
        }
        return
    }
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(annotations, key = { it.id }) { ann ->
            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.small)
                    .clickable { onJumpToPage(ann.pageIndex) }
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(14.dp)
                            .clip(CircleShape)
                            .background(Color(ann.colorArgb))
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        val title = ann.type.name.replace('_', ' ').lowercase()
                            .replaceFirstChar { it.uppercase() }
                        Text(
                            text = "$title • Page ${ann.pageIndex + 1}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        val imgCount = ann.payload.images.size
                        val basePreview = ann.textContent?.takeIf { it.isNotBlank() }
                            ?: ann.anchorText?.takeIf { it.isNotBlank() }
                        val preview = when {
                            !basePreview.isNullOrBlank() && imgCount > 0 ->
                                "$basePreview • $imgCount image${if (imgCount == 1) "" else "s"}"
                            !basePreview.isNullOrBlank() -> basePreview
                            imgCount > 0 -> if (imgCount == 1) "Image note (1 photo)" else "Image note ($imgCount photos)"
                            else -> null
                        }
                        if (!preview.isNullOrBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = preview,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    IconButton(onClick = { onDeleteAnnotation(ann) }) {
                        Icon(Icons.Filled.DeleteOutline, "Delete annotation")
                    }
                }
            }
        }
    }
}
