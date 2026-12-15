package com.example.ui.books

import android.graphics.Bitmap
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.pdf.PdfRenderEngine
import com.example.domain.model.DocumentType
import com.example.domain.model.RecentDocument
import java.io.File
import kotlin.math.abs
import kotlin.math.absoluteValue

private enum class BooksShelfFilter(val label: String) {
    ALL("All Books"),
    PDF("PDF"),
    EPUB("EPUB"),
    FAVORITES("Favorites")
}

/**
 * Calm, editorial Material 3 Expressive Reading Sanctuary exclusively for PDF and EPUB books.
 * - Multi-book "Currently Reading" HorizontalPager carousel with next-card peek, pager dots,
 *   cover art, format pill, progress bar + percentage/page indicator, Resume button, and 3-dot menu.
 * - Filterable visual cover grid (All Books, PDF, EPUB, Favorites) with 3-dot Share/Delete menu.
 * - Expressive Add Book FAB (PDF & EPUB only).
 * - Strictly ZERO PDF studio utility buttons (no Merge, Split, Organize, Crop, or Combine).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BooksScreen(
    books: List<RecentDocument>,
    renderEngine: PdfRenderEngine,
    onOpenBook: (RecentDocument) -> Unit,
    onToggleFavorite: (RecentDocument) -> Unit,
    onDeleteBook: (RecentDocument) -> Unit,
    onImportBook: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var shelfFilter by remember { mutableStateOf(BooksShelfFilter.ALL) }
    var pendingDeleteBook by remember { mutableStateOf<RecentDocument?>(null) }

    val onlyBooks = remember(books) {
        books.filter { it.type == DocumentType.PDF || it.type == DocumentType.EPUB }
    }

    // All active/in-progress books ordered by most recently opened (lastOpenedMillis DESC)
    val currentlyReadingBooks = remember(onlyBooks) {
        onlyBooks
            .filter { it.lastPageIndex > 0 || it.scrollFraction > 0.01f || it.lastOpenedMillis > 0L }
            .sortedByDescending { it.lastOpenedMillis }
            .take(10)
    }

    val filtered = remember(onlyBooks, shelfFilter) {
        when (shelfFilter) {
            BooksShelfFilter.ALL -> onlyBooks
            BooksShelfFilter.PDF -> onlyBooks.filter { it.type == DocumentType.PDF }
            BooksShelfFilter.EPUB -> onlyBooks.filter { it.type == DocumentType.EPUB }
            BooksShelfFilter.FAVORITES -> onlyBooks.filter { it.isFavorite }
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            TopAppBar(
                title = {
                    Text(
                        text = "Books",
                        style = MaterialTheme.typography.headlineMedium
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                ),
                windowInsets = WindowInsets(0, 0, 0, 0)
            )

            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .align(Alignment.CenterHorizontally)
                    .widthIn(max = 880.dp)
            ) {
                val columns = when {
                    maxWidth >= 760.dp -> 4
                    maxWidth >= 560.dp -> 3
                    else -> 2
                }

                LazyVerticalGrid(
                    columns = GridCells.Fixed(columns),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 104.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("books_shelf_grid")
                ) {
                    // Multi-book "Currently Reading" HorizontalPager Carousel
                    if (currentlyReadingBooks.isNotEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }, key = "currently_reading_carousel") {
                            CurrentlyReadingCarousel(
                                books = currentlyReadingBooks,
                                renderEngine = renderEngine,
                                onResume = onOpenBook,
                                onShare = { book -> shareBookExternally(context, book) },
                                onRequestDelete = { book -> pendingDeleteBook = book }
                            )
                        }
                    }

                    // Filter Chips Row (All Books, PDF, EPUB, Favorites)
                    item(span = { GridItemSpan(maxLineSpan) }, key = "books_filter_row") {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(end = 16.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            items(BooksShelfFilter.entries) { filter ->
                                FilterChip(
                                    selected = shelfFilter == filter,
                                    onClick = { shelfFilter = filter },
                                    label = { Text(filter.label) },
                                    leadingIcon = if (filter == BooksShelfFilter.FAVORITES) {
                                        {
                                            Icon(
                                                imageVector = Icons.Filled.Favorite,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    } else null,
                                    modifier = Modifier.testTag("books_filter_${filter.name.lowercase()}")
                                )
                            }
                        }
                    }

                    if (filtered.isEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }, key = "books_empty") {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = MaterialTheme.shapes.extraLarge,
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                                )
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(28.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.MenuBook,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(40.dp)
                                    )
                                    Text(
                                        text = if (shelfFilter == BooksShelfFilter.FAVORITES) {
                                            "No favorite books yet"
                                        } else {
                                            "Your reading sanctuary is empty"
                                        },
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                    Text(
                                        text = if (shelfFilter == BooksShelfFilter.FAVORITES) {
                                            "Tap the heart icon on any cover to pin your favorite PDFs and EPUBs here."
                                        } else {
                                            "Add a PDF or EPUB book to enjoy calm, distraction-free reading offline."
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    } else {
                        items(filtered, key = { it.id }) { book ->
                            BookCoverGridCard(
                                book = book,
                                renderEngine = renderEngine,
                                onClick = { onOpenBook(book) },
                                onToggleFavorite = { onToggleFavorite(book) },
                                onShare = { shareBookExternally(context, book) },
                                onRequestDelete = { pendingDeleteBook = book }
                            )
                        }
                    }
                }
            }
        }

        // Expressive Add Book FAB (PDF & EPUB only)
        ExtendedFloatingActionButton(
            onClick = onImportBook,
            icon = { Icon(Icons.Filled.Add, contentDescription = null) },
            text = { Text("Add Book") },
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 16.dp, bottom = 16.dp)
                .testTag("books_add_fab")
        )
    }

    pendingDeleteBook?.let { target ->
        DeleteBookConfirmationDialog(
            book = target,
            onConfirmDelete = {
                pendingDeleteBook = null
                onDeleteBook(target)
            },
            onDismiss = { pendingDeleteBook = null }
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun CurrentlyReadingCarousel(
    books: List<RecentDocument>,
    renderEngine: PdfRenderEngine,
    onResume: (RecentDocument) -> Unit,
    onShare: (RecentDocument) -> Unit,
    onRequestDelete: (RecentDocument) -> Unit
) {
    val pagerState = rememberPagerState(pageCount = { books.size })

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        HorizontalPager(
            state = pagerState,
            contentPadding = PaddingValues(end = if (books.size > 1) 28.dp else 0.dp),
            pageSpacing = 12.dp,
            key = { idx -> books[idx].id },
            modifier = Modifier
                .fillMaxWidth()
                .testTag("books_currently_reading_pager")
        ) { pageIdx ->
            val book = books[pageIdx]
            CurrentlyReadingHeroCard(
                book = book,
                renderEngine = renderEngine,
                onResume = { onResume(book) },
                onShare = { onShare(book) },
                onRequestDelete = { onRequestDelete(book) },
                modifier = Modifier.graphicsLayer {
                    val pageOffset = (
                        (pagerState.currentPage - pageIdx) + pagerState.currentPageOffsetFraction
                        ).absoluteValue.coerceIn(0f, 1f)
                    val scale = lerp(0.92f, 1f, 1f - pageOffset)
                    scaleX = scale
                    scaleY = scale
                    alpha = lerp(0.72f, 1f, 1f - pageOffset)
                }
            )
        }

        // Subtle Material 3 pager indicator dots when 2+ books are in progress
        if (books.size >= 2) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("books_currently_reading_indicators"),
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically
            ) {
                repeat(books.size) { index ->
                    val isSelected = pagerState.currentPage == index
                    val dotWidth by animateDpAsState(
                        targetValue = if (isSelected) 20.dp else 6.dp,
                        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
                        label = "pager_dot_width"
                    )
                    val dotColor by animateColorAsState(
                        targetValue = if (isSelected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.outlineVariant
                        },
                        label = "pager_dot_color"
                    )
                    Box(
                        modifier = Modifier
                            .height(6.dp)
                            .width(dotWidth)
                            .clip(CircleShape)
                            .background(dotColor)
                    )
                }
            }
        }
    }
}

@Composable
private fun CurrentlyReadingHeroCard(
    book: RecentDocument,
    renderEngine: PdfRenderEngine,
    onResume: () -> Unit,
    onShare: () -> Unit,
    onRequestDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        onClick = onResume,
        shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        ),
        modifier = modifier
            .fillMaxWidth()
            .height(216.dp)
            .testTag("books_currently_reading_card_${book.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 16.dp, top = 16.dp, bottom = 16.dp, end = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Hero Book Cover with neat top-start format badge so header row never crowds on narrow screens
            Box(
                modifier = Modifier
                    .width(100.dp)
                    .height(150.dp)
                    .shadow(6.dp, RoundedCornerShape(12.dp))
                    .clip(RoundedCornerShape(12.dp))
            ) {
                BookCoverArtwork(
                    book = book,
                    renderEngine = renderEngine,
                    modifier = Modifier.fillMaxSize()
                )
                Surface(
                    shape = CircleShape,
                    color = if (book.type == DocumentType.EPUB) {
                        MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.94f)
                    } else {
                        MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.94f)
                    },
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                ) {
                    Text(
                        text = book.type.name,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = if (book.type == DocumentType.EPUB) {
                            MaterialTheme.colorScheme.onTertiaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        },
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "CURRENTLY READING",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 11.sp,
                                letterSpacing = 0.5.sp,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.weight(1f)
                        )

                        BookOverflowMenuButton(
                            testTagSuffix = "carousel_${book.id}",
                            onShare = onShare,
                            onRequestDelete = onRequestDelete,
                            buttonSize = 32.dp,
                            iconSize = 20.dp
                        )
                    }

                    Text(
                        text = book.cleanBookTitle(),
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.SemiBold
                        ),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )

                    if (!book.author.isNullOrBlank()) {
                        Text(
                            text = book.author,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        LinearProgressIndicator(
                            progress = { book.readingProgress },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(CircleShape),
                            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                        )
                        Text(
                            text = book.progressSummary,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Button(
                        onClick = onResume,
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                        modifier = Modifier
                            .height(36.dp)
                            .testTag("books_resume_button_${book.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.action_resume),
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BookCoverGridCard(
    book: RecentDocument,
    renderEngine: PdfRenderEngine,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    onShare: () -> Unit,
    onRequestDelete: () -> Unit
) {
    Card(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("book_card_${book.id}")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(0.70f)
            ) {
                BookCoverArtwork(
                    book = book,
                    renderEngine = renderEngine,
                    modifier = Modifier.fillMaxSize()
                )

                // Format Badge (top-start)
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.84f),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(10.dp)
                ) {
                    Text(
                        text = book.type.name,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.inverseOnSurface,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }

                // Favorite Heart Toggle (top-end)
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.84f),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .size(34.dp)
                ) {
                    IconButton(
                        onClick = onToggleFavorite,
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("book_favorite_${book.id}")
                    ) {
                        Icon(
                            imageVector = if (book.isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                            contentDescription = if (book.isFavorite) "Remove from favorites" else "Add to favorites",
                            tint = if (book.isFavorite) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                // Subtle reading-progress bar along the bottom edge of the cover
                LinearProgressIndicator(
                    progress = { book.readingProgress },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(4.dp),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = Color.Black.copy(alpha = 0.25f)
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, top = 8.dp, bottom = 10.dp, end = 4.dp),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(top = 2.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = book.cleanBookTitle(),
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = book.compactProgressSummary,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false
                    )
                }

                BookOverflowMenuButton(
                    testTagSuffix = "grid_${book.id}",
                    onShare = onShare,
                    onRequestDelete = onRequestDelete,
                    buttonSize = 32.dp,
                    iconSize = 20.dp
                )
            }
        }
    }
}

/**
 * Renders crisp cover art for a book:
 * - Page 1 rendered bitmap for PDFs
 * - Embedded extracted cover art for EPUBs
 * - Refined typographic cloth-bound book cover with realistic spine styling as fallback
 */
@Composable
private fun BookCoverArtwork(
    book: RecentDocument,
    renderEngine: PdfRenderEngine,
    modifier: Modifier = Modifier
) {
    var pdfCover by remember(book.uriString) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(book.uriString, book.type) {
        if (book.type == DocumentType.PDF) {
            pdfCover = renderEngine.renderPage(
                uriString = book.uriString,
                docKey = "book_cover_${book.id}",
                docVersion = 1,
                pageIndex = 0,
                targetWidthPx = 360
            )
        }
    }

    val epubCoverFile = remember(book.coverImagePath) {
        book.coverImagePath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
    }

    Box(modifier = modifier) {
        when {
            book.type == DocumentType.PDF && pdfCover != null && !pdfCover!!.isRecycled -> {
                Image(
                    bitmap = pdfCover!!.asImageBitmap(),
                    contentDescription = "${book.displayName} cover",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            epubCoverFile != null -> {
                AsyncImage(
                    model = epubCoverFile,
                    contentDescription = "${book.displayName} cover",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            else -> {
                TypographicSpineCoverFallback(book = book, modifier = Modifier.fillMaxSize())
            }
        }

        // Subtle left-edge book spine highlight/shadow for tactile book feel
        Box(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .fillMaxHeight()
                .width(10.dp)
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(
                            Color.Black.copy(alpha = 0.24f),
                            Color.White.copy(alpha = 0.08f),
                            Color.Transparent
                        )
                    )
                )
        )
    }
}

@Composable
private fun TypographicSpineCoverFallback(
    book: RecentDocument,
    modifier: Modifier = Modifier
) {
    val palettes = listOf(
        Triple(Color(0xFF1A3A3A), Color(0xFF102727), Color(0xFFE0BA76)), // Deep Forest Teal & Gold
        Triple(Color(0xFF3E2723), Color(0xFF281815), Color(0xFFE6C29F)), // Espresso & Warm Cream
        Triple(Color(0xFF1E2D4A), Color(0xFF131E33), Color(0xFFA7C7E7)), // Midnight Indigo & Sky
        Triple(Color(0xFF4A2535), Color(0xFF311622), Color(0xFFF0B7C5)), // Plum Cloth & Rose
        Triple(Color(0xFF2B3A29), Color(0xFF1C271B), Color(0xFFC5DCA0))  // Olive Linen & Sage
    )
    val (bg, spine, accent) = palettes[abs(book.id.hashCode()) % palettes.size]
    val cleanTitle = book.cleanBookTitle()

    Row(modifier = modifier.background(bg)) {
        Box(
            modifier = Modifier
                .width(14.dp)
                .fillMaxHeight()
                .background(spine)
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Box(
                modifier = Modifier
                    .width(28.dp)
                    .height(3.dp)
                    .clip(CircleShape)
                    .background(accent)
            )
            Text(
                text = cleanTitle,
                style = MaterialTheme.typography.titleMedium,
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.Bold,
                color = Color(0xFFF7F3EA),
                maxLines = 4,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = book.author ?: book.type.name,
                style = MaterialTheme.typography.labelSmall,
                color = accent.copy(alpha = 0.9f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
