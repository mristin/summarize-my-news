package ch.ristin.news

import java.io.File
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException

sealed interface CommentView {
    data object Loading : CommentView
    data class Failed(val message: String) : CommentView
    data class Ready(val bullets: List<CommentBullet>) : CommentView
}

@Serializable
private data class SavedComments(val day: String, val bullets: Map<Long, List<CommentBullet>>)

/** Summarizes the comments of a post on demand and remembers the result for the rest of the day. */
class CommentRepository(
    file: File,
    private val scope: CoroutineScope,
    private val today: () -> LocalDate = LocalDate::now,
    private val summarize: suspend (Long) -> List<CommentBullet>,
) {
    private val store = JsonFile(file, SavedComments.serializer())
    private var day = today()
    private val mutableViews = MutableStateFlow<Map<Long, CommentView>>(
        store.load()?.takeIf { it.day == day.toString() }?.bullets.orEmpty().mapValues { CommentView.Ready(it.value) }
    )
    val views: StateFlow<Map<Long, CommentView>> = mutableViews.asStateFlow()

    /** Call from the thread of [scope]. */
    fun load(postId: Long) {
        if (day != today()) {
            day = today()
            mutableViews.update { views -> views.filterValues { it is CommentView.Loading } }
        }
        val view = views.value[postId]
        if (view is CommentView.Loading || view is CommentView.Ready) return
        change(postId, CommentView.Loading)
        scope.launch {
            try {
                change(postId, CommentView.Ready(summarize(postId)))
            } catch (e: IOException) {
                change(postId, CommentView.Failed(e.message ?: "No connection"))
            } catch (e: SerializationException) {
                change(postId, CommentView.Failed("Unexpected answer from the server"))
            }
            val savedDay = day.toString()
            withContext(Dispatchers.IO) {
                store.save {
                    SavedComments(savedDay, buildMap {
                        views.value.forEach { (id, view) -> if (view is CommentView.Ready) put(id, view.bullets) }
                    })
                }
            }
        }
    }

    private fun change(postId: Long, view: CommentView) = mutableViews.update { it + (postId to view) }
}
