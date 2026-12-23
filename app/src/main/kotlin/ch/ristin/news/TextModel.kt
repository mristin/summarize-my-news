package ch.ristin.news

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Loads the embedding model on first use and runs one job at a time, off the main thread. */
class TextModel(private val load: () -> Embedder) {
    private val mutex = Mutex()
    private var embedder: Embedder? = null

    suspend fun embed(texts: List<String>): List<FloatArray> = withContext(Dispatchers.Default) {
        mutex.withLock {
            val model = embedder ?: load().also { embedder = it }
            texts.map {
                ensureActive()
                model.embed(it)
            }
        }
    }
}
