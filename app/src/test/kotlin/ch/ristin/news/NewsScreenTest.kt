package ch.ristin.news

import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w384dp-h832dp", application = android.app.Application::class)
class NewsScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun url(source: Source) = "https://example.com/${source.name}"

    /** One article per source; those from Chile have text to read in the app. */
    private fun article(source: Source) = NewsItem(
        title = "Title ${source.name}", abstract = "Abstract", url = url(source), publishedAtMillis = null,
        hn = if (source == Source.HACKER_NEWS) HnInfo(1, 2, 3) else null,
        fullText = if (source == Source.CHILE) "The text" else null,
    )

    private fun startedIntent(): Intent? = shadowOf(compose.activity).nextStartedActivity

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
            compose.onAllNodes(hasText("Open in browser")).assertCountEquals(1)
            compose.onNodeWithText("Title ${source.name}", substring = true).performClick()
            assertNull("Tapping the article of $source", startedIntent())
            compose.onNodeWithText("Open in browser").performClick()
            val expected = if (source == Source.HACKER_NEWS) hnUrl(1) else url(source)
            assertEquals(expected, startedIntent()?.dataString)
        }
        compose.onNodeWithText("The text").assertIsDisplayed()
    }
}
