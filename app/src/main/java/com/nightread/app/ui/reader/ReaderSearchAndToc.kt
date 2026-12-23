package com.nightread.app.ui.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nightread.app.ui.customlayout.ReaderChapter
import com.nightread.app.ui.customlayout.ReaderSearchResult
import kotlinx.coroutines.delay
import java.util.Locale

@Composable
internal fun BoxScope.ReaderSearchOverlay(
    visible: Boolean,
    searchQuery: String,
    searchResults: List<ReaderSearchResult>,
    currentSearchIndex: Int,
    isSearching: Boolean,
    showSearchResultsList: Boolean,
    mainTextLength: Int,
    chapters: List<ReaderChapter>,
    onQueryChange: (String) -> Unit,
    onClearSearch: () -> Unit,
    onCloseSearch: () -> Unit,
    onToggleResultsList: () -> Unit,
    onJumpToMatch: (Int) -> Unit
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn() + slideInVertically(initialOffsetY = { -it }),
        exit = fadeOut() + slideOutVertically(targetOffsetY = { -it }),
        modifier = Modifier
            .align(Alignment.TopCenter)
            .statusBarsPadding()
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        val glassBgColor = ReaderChromeTokens.GlassBgColor
        val panelTextColor = ReaderChromeTokens.PanelTextColor
        val accentGold = ReaderChromeTokens.AccentGold

        val searchFocusRequester = remember { FocusRequester() }
        val searchListState = rememberLazyListState()
        val totalCharsSafe = mainTextLength.coerceAtLeast(1)

        LaunchedEffect(Unit) {
            delay(120L)
            runCatching { searchFocusRequester.requestFocus() }
        }

        LaunchedEffect(currentSearchIndex, showSearchResultsList) {
            if (showSearchResultsList && currentSearchIndex in searchResults.indices) {
                runCatching { searchListState.animateScrollToItem(currentSearchIndex) }
            }
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = glassBgColor,
            border = BorderStroke(0.8.dp, accentGold.copy(alpha = 0.35f)),
            shadowElevation = 12.dp
        ) {
            Column {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 8.dp, top = 2.dp, bottom = 2.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Search,
                        contentDescription = null,
                        tint = accentGold,
                        modifier = Modifier.size(19.dp)
                    )
                    TextField(
                        value = searchQuery,
                        onValueChange = onQueryChange,
                        modifier = Modifier
                            .weight(1f)
                            .focusRequester(searchFocusRequester),
                        placeholder = { Text("Поиск по книге...", color = panelTextColor.copy(alpha = 0.5f)) },
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            focusedTextColor = panelTextColor,
                            unfocusedTextColor = panelTextColor,
                            cursorColor = accentGold,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent
                        ),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(
                            onSearch = {
                                if (searchResults.isNotEmpty()) {
                                    val nextIdx = if (currentSearchIndex < searchResults.lastIndex) currentSearchIndex + 1 else 0
                                    onJumpToMatch(nextIdx)
                                }
                            }
                        ),
                        singleLine = true,
                        trailingIcon = if (searchQuery.isNotEmpty()) {
                            {
                                IconButton(
                                    onClick = onClearSearch,
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Close,
                                        contentDescription = "Очистить",
                                        tint = panelTextColor.copy(alpha = 0.65f),
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        } else null
                    )

                    Volumetric3DIconButton(
                        onClick = onCloseSearch,
                        vectorIcon = Icons.Filled.Close,
                        contentDescription = "Закрыть поиск",
                        tint = Color.White,
                        buttonSize = 34.dp,
                        iconSize = 18.dp
                    )
                }

                if (isSearching) {
                    HorizontalDivider(color = panelTextColor.copy(alpha = 0.12f))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        CircularProgressIndicator(
                            color = accentGold,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "Поиск совпадений...",
                            color = panelTextColor.copy(alpha = 0.72f),
                            fontSize = 12.sp
                        )
                    }
                } else if (searchQuery.trim().length >= 2 && searchResults.isEmpty()) {
                    HorizontalDivider(color = panelTextColor.copy(alpha = 0.12f))
                    Text(
                        text = "Ничего не найдено по запросу «${searchQuery.trim()}»",
                        color = panelTextColor.copy(alpha = 0.65f),
                        fontSize = 12.5.sp,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                    )
                } else if (searchResults.isNotEmpty()) {
                    HorizontalDivider(color = panelTextColor.copy(alpha = 0.12f))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "${(currentSearchIndex + 1).coerceAtLeast(1)} из ${searchResults.size}",
                                color = panelTextColor,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Surface(
                                onClick = onToggleResultsList,
                                shape = RoundedCornerShape(8.dp),
                                color = if (showSearchResultsList) accentGold.copy(alpha = 0.18f) else panelTextColor.copy(alpha = 0.08f),
                                border = BorderStroke(0.6.dp, if (showSearchResultsList) accentGold.copy(alpha = 0.5f) else panelTextColor.copy(alpha = 0.14f))
                            ) {
                                Text(
                                    text = if (showSearchResultsList) "Скрыть список" else "Список (${searchResults.size})",
                                    color = if (showSearchResultsList) accentGold else panelTextColor.copy(alpha = 0.85f),
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Volumetric3DIconButton(
                                onClick = {
                                    if (searchResults.isNotEmpty()) {
                                        val prevIdx = if (currentSearchIndex > 0) currentSearchIndex - 1 else searchResults.lastIndex
                                        onJumpToMatch(prevIdx)
                                    }
                                },
                                vectorIcon = Icons.Filled.KeyboardArrowUp,
                                contentDescription = "Предыдущий",
                                tint = Color.White,
                                buttonSize = 32.dp,
                                iconSize = 18.dp
                            )
                            Volumetric3DIconButton(
                                onClick = {
                                    if (searchResults.isNotEmpty()) {
                                        val nextIdx = if (currentSearchIndex < searchResults.lastIndex) currentSearchIndex + 1 else 0
                                        onJumpToMatch(nextIdx)
                                    }
                                },
                                vectorIcon = Icons.Filled.KeyboardArrowDown,
                                contentDescription = "Следующий",
                                tint = Color.White,
                                buttonSize = 32.dp,
                                iconSize = 18.dp
                            )
                        }
                    }

                    AnimatedVisibility(visible = showSearchResultsList) {
                        LazyColumn(
                            state = searchListState,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 220.dp)
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            contentPadding = PaddingValues(bottom = 6.dp)
                        ) {
                            itemsIndexed(searchResults) { idx, item ->
                                val isActive = idx == currentSearchIndex
                                val pct = ((item.sourceStartOffset.toFloat() / totalCharsSafe.toFloat()) * 100f).coerceIn(0f, 100f)
                                val chTitle = remember(item.sourceStartOffset, chapters) {
                                    chapters.lastOrNull { it.startOffset <= item.sourceStartOffset }?.title?.trim().orEmpty()
                                }
                                Surface(
                                    onClick = { onJumpToMatch(idx) },
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (isActive) accentGold.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.04f),
                                    border = BorderStroke(
                                        width = if (isActive) 1.dp else 0.5.dp,
                                        color = if (isActive) accentGold.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.10f)
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalArrangement = Arrangement.spacedBy(3.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = if (chTitle.isNotEmpty()) "${idx + 1}. $chTitle" else "Совпадение ${idx + 1}",
                                                color = if (isActive) accentGold else panelTextColor.copy(alpha = 0.65f),
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .padding(end = 8.dp)
                                            )
                                            Text(
                                                text = String.format(Locale.US, "%.1f%%", pct),
                                                color = panelTextColor.copy(alpha = 0.6f),
                                                fontSize = 11.sp
                                            )
                                        }
                                        Text(
                                            text = buildAnnotatedString {
                                                if (item.contextBefore.isNotEmpty()) {
                                                    append("…")
                                                    append(item.contextBefore)
                                                    append(" ")
                                                }
                                                withStyle(
                                                    SpanStyle(
                                                        color = accentGold,
                                                        fontWeight = FontWeight.Bold,
                                                        background = accentGold.copy(alpha = 0.18f)
                                                    )
                                                ) {
                                                    append(item.matchedText)
                                                }
                                                if (item.contextAfter.isNotEmpty()) {
                                                    append(" ")
                                                    append(item.contextAfter)
                                                    append("…")
                                                }
                                            },
                                            color = panelTextColor.copy(alpha = 0.90f),
                                            fontSize = 12.5.sp,
                                            lineHeight = 17.sp,
                                            maxLines = 3,
                                            overflow = TextOverflow.Ellipsis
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderTocBottomSheet(
    visible: Boolean,
    sheetState: SheetState,
    chapters: List<ReaderChapter>,
    currentChapter: ReaderChapter?,
    onDismiss: () -> Unit,
    onChapterSelected: (ReaderChapter) -> Unit
) {
    if (visible && chapters.isNotEmpty()) {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = sheetState,
            containerColor = Color(0xF0141B2D),
            contentColor = Color(0xFFF4F5F7),
            tonalElevation = 8.dp,
            dragHandle = { BottomSheetDefaults.DragHandle(color = Color(0xFFE5C07B).copy(alpha = 0.5f)) }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.8f)
                    .padding(bottom = 16.dp)
            ) {
                Text(
                    text = "Оглавление",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(16.dp),
                    color = Color(0xFFF4F5F7)
                )

                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 32.dp)
                ) {
                    items(chapters) { chapter ->
                        val isCurrent = chapter == currentChapter
                        ListItem(
                            headlineContent = {
                                Text(
                                    text = chapter.title,
                                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                                    color = if (isCurrent) Color(0xFFE5C07B) else Color(0xFFF4F5F7)
                                )
                            },
                            supportingContent = {
                                Text(
                                    text = "Глава ${chapter.chapterIndex + 1}",
                                    fontSize = 12.sp,
                                    color = Color(0xFF9BA1AE)
                                )
                            },
                            modifier = Modifier.clickable { onChapterSelected(chapter) },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                        )
                        HorizontalDivider(color = Color(0x33B0BEC5))
                    }
                }
            }
        }
    }
}
