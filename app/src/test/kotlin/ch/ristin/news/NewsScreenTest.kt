package ch.ristin.news

import android.content.Intent
import android.widget.Magnifier
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isNotEnabled
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

private val LONG_COMMENT = "word ".repeat(100) + "\n\nthe end"

/** Android enlarges the text under the finger while selecting, which Robolectric cannot draw. */
@Implements(Magnifier::class)
class NoMagnifier {
    @Implementation fun show(x: Float, y: Float) = Unit
    @Implementation fun show(x: Float, y: Float, magnifierX: Float, magnifierY: Float) = Unit
    @Implementation fun update() = Unit
    @Implementation fun dismiss() = Unit
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w384dp-h832dp", application = android.app.Application::class, shadows = [NoMagnifier::class])
class NewsScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun url(source: Source) = "https://example.com/${source.name}"

    /** One article per source; those from Chile have text to read in the app. */
    private fun article(source: Source) = NewsItem(
        title = "Title ${source.name}", abstract = "Abstract", url = url(source), publishedAtMillis = null,
        hn = if (source == Source.HACKER_NEWS) HnInfo(1, 2, 3, TopComment(4, LONG_COMMENT)) else null,
        fullText = if (source == Source.CHILE) "The text" else null,
    )

    private fun startedIntent(): Intent? = shadowOf(compose.activity).nextStartedActivity

    @Test
    fun longPressSelectsTextWithoutOpeningTheEntry() {
        compose.setContent {
            NewsTheme {
                NewsScreen(
                    Source.entries.associateWith { SourceView(SavedNews(0, News(listOf(article(it))))) },
                    emptyMap(), onRetry = {}, onLoadComments = {},
                )
            }
        }
        for ((source, hidden) in listOf(Source.HACKER_NEWS to "Open in browser", Source.CHILE to "The text")) {
            compose.onNode(hasText(source.label) and isSelectable()).performScrollTo().performClick()
            compose.onAllNodes(isPopup()).assertCountEquals(0)
            compose.onNodeWithText("Title ${source.name}", substring = true).performTouchInput { longClick(Offset(20f, 20f)) }
            compose.onAllNodes(hasText(hidden)).assertCountEquals(0)
            // The handles at both ends of the selection.
            assertTrue(compose.onAllNodes(isPopup()).fetchSemanticsNodes().size >= 2)
        }
    }

    @Test
    fun buttonsAtTheEndMoveBetweenDays() {
        fun day(name: String) = News((1..30).map { NewsItem("$name $it", url = "https://example.com/$name/$it") })
        val saved = SavedNews(0, day("today"), earlier = listOf(NewsDay(0, day("yesterday")), NewsDay(0, day("before"))))
        compose.setContent {
            NewsTheme {
                NewsScreen(Source.entries.associateWith { SourceView(saved) }, emptyMap(), onRetry = {}, onLoadComments = {})
            }
        }
        fun buttons(previous: Boolean, next: Boolean) {
            compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("← Previous day"))
            compose.onNodeWithText("← Previous day").assert(if (previous) isEnabled() else isNotEnabled())
            compose.onNodeWithText("Next day →").assert(if (next) isEnabled() else isNotEnabled())
            compose.onAllNodes(hasText("No earlier days saved.")).assertCountEquals(if (previous) 0 else 1)
        }
        compose.onNodeWithText("today 1").assertIsDisplayed()
        buttons(previous = true, next = false)
        compose.onNodeWithText("← Previous day").performClick()
        // Every day starts at its top.
        compose.onNodeWithText("yesterday 1").assertIsDisplayed()
        buttons(previous = true, next = true)
        compose.onNodeWithText("← Previous day").performClick()
        compose.onNodeWithText("before 1").assertIsDisplayed()
        buttons(previous = false, next = true)
        compose.onNodeWithText("Next day →").performClick()
        compose.onNodeWithText("yesterday 1").assertIsDisplayed()
    }

    @Test
    fun everySourceHasTheSameBrowserButton() {
        compose.setContent {
            NewsTheme {
                NewsScreen(
                    Source.entries.associateWith { SourceView(SavedNews(0, News(listOf(article(it))))) },
                    emptyMap(), onRetry = {}, onLoadComments = {},
                )
            }
        }
        for (source in Source.entries) {
            compose.onNode(hasText(source.label) and isSelectable()).performScrollTo().performClick()
            if (source == Source.HACKER_NEWS) {
                compose.onNodeWithText("Abstract").assertIsDisplayed()
                val preview = "Top comment: “" + "word ".repeat(19).trim() + "…”"
                compose.onNodeWithText(preview).assertIsDisplayed()
                for (hidden in listOf("the end", "points", "Summarize", "Open in browser")) {
                    compose.onAllNodes(hasText(hidden, substring = true)).assertCountEquals(0)
                }
            }
            compose.onNodeWithText("Title ${source.name}", substring = true).performClick()
            compose.onAllNodes(hasText("Open in browser")).assertCountEquals(1)
            if (source == Source.HACKER_NEWS) {
                compose.onNodeWithText("the end", substring = true).assertIsDisplayed()
            }
            assertNull("Tapping the article of $source", startedIntent())
            compose.onNodeWithText("Open in browser").performClick()
            val expected = if (source == Source.HACKER_NEWS) hnUrl(1) else url(source)
            assertEquals(expected, startedIntent()?.dataString)
        }
        compose.onNodeWithText("The text").assertIsDisplayed()
    }
}
