package ch.ristin.news

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue

class MainActivity : ComponentActivity() {
    private val app get() = application as NewsApp

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                val news by app.news.views.collectAsState()
                val comments by app.comments.views.collectAsState()
                NewsScreen(news, comments, onRetry = app.news::refresh, onLoadComments = app.comments::load)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        app.news.refresh()
    }
}
