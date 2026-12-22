package ch.ristin.news

import ai.onnxruntime.OrtException
import android.app.Application
import android.util.Log
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.withContext

/** Holds the repositories, so that rotating the screen does not restart any work. */
class NewsApp : Application() {
    private val scope = MainScope()
    private val fetcher = NewsFetcher()
    private val model = TextModel {
        Embedder(
            assets.open("all-MiniLM-L6-v2-quantized.onnx").use { it.readBytes() },
            assets.open("vocab.txt").bufferedReader().use { it.readLines() },
        )
    }

    val news by lazy {
        NewsRepository(File(filesDir, "news.json"), scope) { source ->
            when (source) {
                Source.HACKER_NEWS -> fetcher.hackerNews().let { News(it, digest(it)) }
                Source.GUARDIAN -> News(fetcher.guardian())
                Source.TAGES_ANZEIGER -> News(fetcher.tagesAnzeiger())
                Source.DANAS -> News(fetcher.danas(), columns = fetcher.danasColumns())
                Source.VLAST -> News(fetcher.vlast())
                Source.EURASIANET -> News(fetcher.eurasianet())
                Source.CHILE -> fetcher.chile()
            }
        }
    }

    val comments by lazy {
        CommentRepository(File(filesDir, "comments.json"), scope) { postId ->
            val begin = System.currentTimeMillis()
            val sentences = sentences(fetcher.comments(postId))
            val fetched = System.currentTimeMillis()
            val vectors = try {
                model.embed(sentences.map { it.text })
            } catch (e: OrtException) {
                throw IOException("The language model failed", e)
            } catch (e: LinkageError) {
                throw IOException("The language model does not run on this phone", e)
            }
            withContext(Dispatchers.Default) { makeCommentDigest(sentences, vectors) }.also {
                Log.i(TAG, "comments: fetch ${fetched - begin} ms, ${sentences.size} sentences in ${System.currentTimeMillis() - fetched} ms")
            }
        }
    }

    private suspend fun digest(posts: List<NewsItem>): List<DigestBullet> {
        val begin = System.currentTimeMillis()
        return try {
            val vectors = model.embed(posts.map { titleForEmbedding(it.title) })
            makeDigest(posts, vectors).also {
                Log.i(TAG, "digest: ${posts.size} titles in ${System.currentTimeMillis() - begin} ms")
            }
        } catch (e: OrtException) {
            Log.w(TAG, "digest without model", e)
            makeSimpleDigest(posts)
        } catch (e: LinkageError) {
            Log.w(TAG, "digest without model", e)
            makeSimpleDigest(posts)
        }
    }

    private companion object {
        const val TAG = "MyNews"
    }
}
