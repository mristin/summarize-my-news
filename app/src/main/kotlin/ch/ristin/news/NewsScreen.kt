package ch.ristin.news

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** How much of a Hacker News text and of its top comment is shown before tapping. */
private const val HN_PREVIEW_LENGTH = 100

@Composable
fun NewsTheme(content: @Composable () -> Unit) =
    MaterialTheme(if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme(), content = content)

@Composable
fun NewsScreen(
    views: Map<Source, SourceView>,
    comments: Map<Long, CommentView>,
    onRetry: (Source) -> Unit,
    onLoadComments: (Long) -> Unit,
) {
    var selected by rememberSaveable { mutableIntStateOf(0) }
    // One scroll position per tab, kept while switching between them.
    val listStates = Source.entries.map { rememberLazyListState() }
    // How many days back each tab is; new news lead back to the first page.
    val pages = Source.entries.map { tab ->
        rememberSaveable(views.getValue(tab).saved?.fetchedAtMillis) { mutableIntStateOf(0) }
    }
    val source = Source.entries[selected]
    val view = views.getValue(source)

    Scaffold { insets ->
        Column(Modifier.padding(insets).fillMaxSize()) {
            PrimaryScrollableTabRow(selectedTabIndex = selected, edgePadding = 0.dp, minTabWidth = 0.dp) {
                Source.entries.forEachIndexed { index, tab ->
                    Tab(selected == index, onClick = { selected = index }, text = { Text(tab.label, maxLines = 1) })
                }
            }
            if (view.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            LazyColumn(Modifier.fillMaxSize(), listStates[selected]) {
                item { Status(view, onRetry = { onRetry(source) }) }
                view.saved?.let { saved ->
                    val page = pages[selected].intValue.coerceAtMost(saved.earlier.size)
                    if (page == 0) {
                        newsOfOneDay(saved.news, comments, onLoadComments)
                        if (saved.news.items.isEmpty()) item { NothingNew() }
                    } else {
                        val day = saved.earlier[page - 1]
                        item { DayHeading(day.fetchedAtMillis) }
                        newsOfOneDay(day.news, comments, onLoadComments)
                    }
                    item {
                        DayButtons(hasPrevious = page < saved.earlier.size, hasNext = page > 0) { step ->
                            pages[selected].intValue = page + step
                            listStates[selected].requestScrollToItem(0)
                        }
                    }
                }
            }
        }
    }
}

private fun LazyListScope.newsOfOneDay(news: News, comments: Map<Long, CommentView>, onLoadComments: (Long) -> Unit) {
    if (news.columns.isNotEmpty()) {
        items(news.columns.groupBy { it.author.orEmpty() }.toList()) { (author, texts) ->
            AuthorColumns(author, texts)
        }
        if (news.items.any { it.author == null }) item { Heading("News") }
    }
    // A tab with several sites names each of them.
    news.items.groupBy { it.author }.forEach { (site, entries) ->
        if (site != null) item { Heading(site) }
        items(entries) {
            when {
                it.hn != null -> HnEntry(it, it.hn, comments[it.hn.id], onLoadComments)
                it.fullText != null -> ColumnEntry(it)
                else -> NewsEntry(it)
            }
            HorizontalDivider()
        }
    }
}

@Composable
private fun NothingNew() =
    Text("No new articles.", Modifier.padding(horizontal = 16.dp, vertical = 12.dp), style = MaterialTheme.typography.bodyMedium)

/** The end of a day; [onMove] gets how many days to go back. Buttons that lead nowhere are grey. */
@Composable
private fun DayButtons(hasPrevious: Boolean, hasNext: Boolean, onMove: (Int) -> Unit) = Column(
    Modifier.fillMaxWidth().padding(16.dp),
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledTonalButton({ onMove(1) }, Modifier.weight(1f), enabled = hasPrevious) { Text("← Previous day") }
        FilledTonalButton({ onMove(-1) }, Modifier.weight(1f), enabled = hasNext) { Text("Next day →") }
    }
    if (!hasPrevious) Text("No earlier days saved.", style = MaterialTheme.typography.labelMedium)
}

/** Tells which earlier day is shown. */
@Composable
private fun DayHeading(millis: Long) = Surface(
    Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.secondaryContainer,
) {
    Text(
        formatDate(millis), Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        style = MaterialTheme.typography.titleLarge,
    )
}

@Composable
private fun Status(view: SourceView, onRetry: () -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        val style = MaterialTheme.typography.labelMedium
        when {
            view.saved != null -> Text("Updated ${formatTime(view.saved.fetchedAtMillis)}", style = style)
            view.loading -> Text("Loading…", style = style)
        }
        if (view.error != null) {
            Text("Could not update: ${view.error}", color = MaterialTheme.colorScheme.error, style = style)
            TextAction("Try again", onClick = onRetry)
        }
    }
}

@Composable
private fun Heading(text: String) = Text(
    text, Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
    color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleLarge,
)

/** The latest column of an author; earlier ones are shown on request. */
@Composable
private fun AuthorColumns(author: String, columns: List<NewsItem>) {
    var all by rememberSaveable(author) { mutableStateOf(false) }
    Column {
        Heading(author)
        (if (all) columns else columns.take(1)).forEach { ColumnEntry(it) }
        if (columns.size > 1) {
            TextAction(
                if (all) "Show only the latest" else "Show ${columns.size - 1} earlier",
                Modifier.padding(horizontal = 16.dp),
            ) { all = !all }
        }
        HorizontalDivider()
    }
}

/** An article with text to read here; tapping it shows the text. */
@Composable
private fun ColumnEntry(item: NewsItem) {
    var open by rememberSaveable(item.url) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Selectable {
            Column(
                Modifier.fillMaxWidth().onTap(enabled = item.fullText != null) { open = !open }
                    .padding(vertical = 8.dp)
            ) {
                Text(item.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                item.publishedAtMillis?.let { Text(formatDate(it), style = MaterialTheme.typography.labelMedium) }
                if (!open) item.abstract?.let {
                    Text(
                        it, Modifier.padding(top = 4.dp), maxLines = 3, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            if (open) Text(item.fullText.orEmpty(), style = MaterialTheme.typography.bodyLarge)
        }
        BrowserButton(item)
    }
}

/** Text that can be selected with a long press, for example to translate it. */
@Composable
private fun Selectable(content: @Composable ColumnScope.() -> Unit) = SelectionContainer { Column(content = content) }

/** Like [clickable], but the end of a long press, which selects text, does not count as a tap. */
private fun Modifier.onTap(enabled: Boolean = true, action: () -> Unit) =
    combinedClickable(enabled, onLongClick = {}, hapticFeedbackEnabled = false, onClick = action)

/** A button that starts at the same left edge as the text around it. */
@Composable
private fun TextAction(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) =
    TextButton(onClick, modifier, contentPadding = PaddingValues(vertical = 8.dp)) { Text(text) }

/** Every article ends with this button; for Hacker News it opens the discussion, which links to the article. */
@Composable
private fun BrowserButton(item: NewsItem) {
    val context = LocalContext.current
    TextAction("Open in browser") { openInBrowser(context, item.hn?.discussionUrl ?: item.url) }
}

/** All lines start to the right of the bullet. */
@Composable
private fun BulletText(text: String, modifier: Modifier, style: TextStyle) = Row(modifier) {
    DisableSelection { Text("•", Modifier.width(16.dp), style = style) }
    Text(text, style = style)
}

@Composable
private fun NewsEntry(item: NewsItem) {
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)) {
        Selectable {
            Text(item.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            item.abstract?.let {
                Text(it, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium)
            }
        }
        BrowserButton(item)
    }
}

/** The title and the beginnings of the text and the top comment, to skim; tapping it shows everything. */
@Composable
private fun HnEntry(item: NewsItem, hn: HnInfo, comments: CommentView?, onLoadComments: (Long) -> Unit) {
    val context = LocalContext.current
    var open by rememberSaveable(hn.id) { mutableStateOf(false) }
    fun shown(text: String) = if (open) text else shorten(text.replace("\n\n", " "), HN_PREVIEW_LENGTH)
    Column(Modifier.fillMaxWidth()) {
        Selectable {
            Column(
                Modifier.fillMaxWidth().onTap { open = !open }.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(item.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                item.abstract?.let { Text(shown(it), style = MaterialTheme.typography.bodyMedium) }
                hn.topComment?.let {
                    Text(
                        "Top comment: “${shown(it.text)}”",
                        fontStyle = FontStyle.Italic, style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
        if (open) Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 4.dp)) {
            Text(
                "${hn.points} points · ${hn.comments} comments",
                Modifier.clickable { openInBrowser(context, hn.discussionUrl) }.padding(vertical = 8.dp),
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.labelLarge,
            )
            if (hn.comments > 0) CommentSummary(hn, comments, onLoadComments)
            BrowserButton(item)
        }
    }
}

@Composable
private fun CommentSummary(hn: HnInfo, view: CommentView?, onLoad: (Long) -> Unit) {
    val context = LocalContext.current
    var open by rememberSaveable(hn.id) { mutableStateOf(false) }
    TextAction(if (open) "Hide comment summary" else "Summarize comments") {
        open = !open
        if (open) onLoad(hn.id)
    }
    if (!open) return
    val style = MaterialTheme.typography.bodyMedium
    when (view) {
        null, CommentView.Loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
        is CommentView.Failed -> {
            Text("Could not summarize: ${view.message}", color = MaterialTheme.colorScheme.error, style = style)
            TextAction("Try again") { onLoad(hn.id) }
        }
        is CommentView.Ready -> {
            if (view.bullets.isEmpty()) Text("Too little text to summarize.", style = style)
            Selectable {
                view.bullets.forEach { bullet ->
                    val similar = if (bullet.similar > 0) "  (${bullet.similar} similar)" else ""
                    BulletText(
                        "“${bullet.text}”$similar",
                        Modifier.fillMaxWidth()
                            .onTap { openInBrowser(context, hnUrl(bullet.commentId)) }
                            .padding(vertical = 6.dp),
                        style = style,
                    )
                }
            }
        }
    }
}

private fun formatTime(millis: Long): String =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
        .format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()))

private fun formatDate(millis: Long): String =
    DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
        .format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()))

private fun openInBrowser(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "No browser found", Toast.LENGTH_SHORT).show()
    }
}
