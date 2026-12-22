package ch.ristin.news

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@Serializable
private class ScreenshotData(
    val news: Map<Source, SavedNews>, val postId: Long, val comments: List<CommentBullet>,
)

private fun dataFile(directory: String) = File(directory, "data.json")

/** Fetches today's news for [ScreenshotTest]; runs only with SCREENSHOT_DATA=directory. */
class ScreenshotDataTest {
    @Test
    fun fetch() = runBlocking {
        val directory = System.getenv("SCREENSHOT_DATA")
        assumeTrue(directory != null)
        val assets = File("src/main/assets")
        val model = File(assets, "all-MiniLM-L6-v2-quantized.onnx").readBytes()
        Embedder(model, File(assets, "vocab.txt").readLines()).use { embedder ->
            val fetcher = NewsFetcher()
            val posts = fetcher.hackerNews()
            val digest = makeDigest(posts, posts.map { embedder.embed(titleForEmbedding(it.title)) })
            val news = mapOf(
                Source.HACKER_NEWS to News(posts, digest),
                Source.GUARDIAN to News(fetcher.guardian()),
                Source.TAGES_ANZEIGER to News(fetcher.tagesAnzeiger()),
                Source.DANAS to News(fetcher.danas(), columns = fetcher.danasColumns()),
                Source.VLAST to News(fetcher.vlast()),
                Source.EURASIANET to News(fetcher.eurasianet()),
                Source.CHILE to fetcher.chile(),
            )
            val discussed = posts.take(60).maxBy { it.hn!!.comments }.hn!!.id
            val sentences = sentences(fetcher.comments(discussed))
            val comments = makeCommentDigest(sentences, sentences.map { embedder.embed(it.text) })
            val now = System.currentTimeMillis()
            val data = ScreenshotData(news.mapValues { SavedNews(now, it.value) }, discussed, comments)
            dataFile(directory!!).writeText(Json.encodeToString(ScreenshotData.serializer(), data))
        }
    }
}

/** Draws the screens in the size of a Galaxy A15; runs only with SCREENSHOTS=directory. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w384dp-h832dp-450dpi", application = android.app.Application::class)
class ScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private lateinit var directory: String
    private lateinit var data: ScreenshotData

    @Before
    fun load() {
        val variable: String? = System.getenv("SCREENSHOTS")
        assumeTrue(variable != null)
        directory = variable!!
        data = Json.decodeFromString(ScreenshotData.serializer(), dataFile(directory).readText())
    }

    private fun show() = compose.setContent {
        NewsTheme {
            NewsScreen(
                data.news.mapValues { SourceView(it.value) },
                mapOf(data.postId to CommentView.Ready(data.comments)), onRetry = {}, onLoadComments = {},
            )
        }
    }

    private fun save(name: String) {
        compose.waitForIdle()
        val view = compose.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(Canvas(bitmap)) }
        File(directory, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun scrollTo(text: String) =
        compose.onNode(hasScrollToNodeAction() and !hasText("Guardian")).performScrollToNode(hasText(text))

    private fun openTab(source: Source) =
        compose.onNode(hasText(source.label) and isSelectable()).performScrollTo().performClick()

    private fun click(text: String) =
        compose.onAllNodes(hasText(text, substring = true)).onFirst().performClick()

    @Test
    fun hackerNews() {
        show()
        save("1-hacker-news")
        val group = data.news.getValue(Source.HACKER_NEWS).news.digest.first { it.postIds.size > 1 }
        click(group.title)
        save("2-hacker-news-group-open")
    }

    @Test
    fun hackerNewsFrontPage() {
        show()
        scrollTo("Front page")
        save("3-hacker-news-front-page")
    }

    @Test
    fun guardian() {
        show()
        openTab(Source.GUARDIAN)
        save("5-guardian")
    }

    @Test
    fun tagesAnzeiger() {
        show()
        openTab(Source.TAGES_ANZEIGER)
        save("6-tages-anzeiger")
    }

    @Test
    fun danas() {
        show()
        openTab(Source.DANAS)
        save("7-danas")
        click(data.news.getValue(Source.DANAS).news.columns.first().title)
        save("8-danas-column-open")
    }

    @Test
    fun kazakhstan() {
        show()
        openTab(Source.VLAST)
        save("10-kazakhstan")
    }

    @Test
    fun eurasia() {
        show()
        openTab(Source.EURASIANET)
        save("11-eurasia")
    }

    @Test
    fun chile() {
        show()
        openTab(Source.CHILE)
        save("12-chile")
        click(data.news.getValue(Source.CHILE).news.items.first { it.fullText != null }.title)
        save("13-chile-article-open")
    }

    @Test
    fun dark() {
        RuntimeEnvironment.setQualifiers("+night")
        compose.activityRule.scenario.recreate()
        show()
        save("9-dark")
    }

    /** Shows the most discussed post alone, because its summary is longer than the screen. */
    @Test
    fun commentSummary() {
        val hackerNews = data.news.getValue(Source.HACKER_NEWS)
        val post = hackerNews.news.items.filter { it.hn!!.id == data.postId }
        data = ScreenshotData(
            data.news + (Source.HACKER_NEWS to hackerNews.copy(news = News(post))), data.postId, data.comments,
        )
        show()
        compose.onNodeWithText("Summarize comments").performClick()
        save("4-comment-summary")
    }
}
