package ch.ristin.news

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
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

/** The first two pages of Hacker News. */
private const val HN_LISTED_POSTS = 60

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
                val items = view.saved?.news?.items.orEmpty()
                val digest = view.saved?.news?.digest.orEmpty()
                if (digest.isNotEmpty()) {
                    val posts = items.associateBy { it.hn?.id }
                    item { Heading("In brief") }
                    items(digest) { bullet ->
                        Bullet(bullet, bullet.postIds.mapNotNull(posts::get), comments, onLoadComments)
                    }
                    item { Heading("Front page") }
                }
                val columns = view.saved?.news?.columns.orEmpty()
                if (columns.isNotEmpty()) {
                    items(columns.groupBy { it.author.orEmpty() }.toList()) { (author, texts) ->
                        AuthorColumns(author, texts)
                    }
                    if (items.any { it.author == null }) item { Heading("News") }
                }
                val listed = if (source == Source.HACKER_NEWS) items.take(HN_LISTED_POSTS) else items
                // A tab with several sites names each of them.
                listed.groupBy { it.author }.forEach { (site, entries) ->
                    if (site != null) item { Heading(site) }
                    items(entries) {
                        if (it.fullText != null) ColumnEntry(it) else NewsEntry(it, comments, onLoadComments)
                        HorizontalDivider()
                    }
                }
            }
        }
    }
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
        Column(
            Modifier.fillMaxWidth().clickable(enabled = item.fullText != null) { open = !open }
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
        BrowserButton(item)
    }
}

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
    Text("•", Modifier.width(16.dp), style = style)
    Text(text, style = style)
}

/** One line of the digest; tapping it shows the posts behind it. */
@Composable
private fun Bullet(
    bullet: DigestBullet, posts: List<NewsItem>, comments: Map<Long, CommentView>, onLoadComments: (Long) -> Unit,
) {
    var open by rememberSaveable(bullet.title) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        val related = if (posts.size > 1) "  (+${posts.size - 1} related)" else ""
        BulletText(
            "${bullet.title}$related",
            Modifier.fillMaxWidth().clickable { open = !open }.padding(horizontal = 16.dp, vertical = 8.dp),
            style = MaterialTheme.typography.bodyLarge,
        )
        if (open) {
            Column(Modifier.padding(start = 16.dp)) { posts.forEach { NewsEntry(it, comments, onLoadComments) } }
            HorizontalDivider()
        }
    }
}

@Composable
private fun NewsEntry(item: NewsItem, comments: Map<Long, CommentView>, onLoadComments: (Long) -> Unit) {
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)) {
        Text(item.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        item.abstract?.let {
            Text(it, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium)
        }
        item.hn?.let { hn ->
            Text(
                "${hn.points} points · ${hn.comments} comments",
                Modifier.clickable { openInBrowser(context, hn.discussionUrl) }.padding(vertical = 8.dp),
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.labelLarge,
            )
            hn.topComment?.let { comment ->
                Text(
                    "Top comment: “${comment.text}”",
                    Modifier.fillMaxWidth().clickable { openInBrowser(context, hnUrl(comment.id)) }
                        .padding(vertical = 4.dp),
                    fontStyle = FontStyle.Italic,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (hn.comments > 0) CommentSummary(hn, comments[hn.id], onLoadComments)
        }
        BrowserButton(item)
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
            view.bullets.forEach { bullet ->
                val similar = if (bullet.similar > 0) "  (${bullet.similar} similar)" else ""
                BulletText(
                    "“${bullet.text}”$similar",
                    Modifier.fillMaxWidth()
                        .clickable { openInBrowser(context, hnUrl(bullet.commentId)) }
                        .padding(vertical = 6.dp),
                    style = style,
                )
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
