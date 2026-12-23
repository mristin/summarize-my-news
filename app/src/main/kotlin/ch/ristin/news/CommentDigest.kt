package ch.ristin.news

import kotlinx.serialization.Serializable
import org.jsoup.Jsoup

private const val SENTENCES_PER_COMMENT = 3
private const val MIN_BULLETS = 5
private const val MAX_BULLETS = 15
private const val COMMENTS_PER_BULLET = 10

/** Below this similarity a sentence says nothing about another comment. */
private const val RELATED = 0.3f

/** From this similarity on, a comment is counted as making a similar point. */
private const val SIMILAR = 0.5f

/** Weight of sentences that are hard to understand alone. */
private const val NEEDS_CONTEXT = 0.6f

private val SENTENCE_END = Regex("(?<=[.!?])\\s+(?=[\\p{Lu}\"'“‘])")
private val CONTEXT_START =
    Regex("^(And|Also|But|He|It|Or|She|So|That|Then|There|These|They|This|Those|Which|Yes|No|You)\\b.*")

data class Comment(val id: Long, val html: String)

data class Sentence(val text: String, val commentId: Long)

/** A sentence from a comment, and how many other comments say something similar. */
@Serializable
data class CommentBullet(val text: String, val commentId: Long, val similar: Int)

/** Complete sentences of readable length, without quotes of other comments, code and links. */
fun sentences(comments: List<Comment>): List<Sentence> = comments.flatMap { comment ->
    val body = Jsoup.parse(comment.html).body()
    body.select("pre").remove()
    // Hacker News separates paragraphs with <p> and leaves the first one without a tag.
    body.select("p").before("\n")
    body.wholeText().lines().map { it.trim() }.filterNot { it.startsWith(">") }
        .flatMap { it.split(SENTENCE_END) }.map { it.trim() }
        .filter { it.length in 50..280 && it.first().isUpperCase() && it.last() in ".!?" && "http" !in it }
        .take(SENTENCES_PER_COMMENT)
        .map { Sentence(it, comment.id) }
}

/**
 * Picks sentences one by one. Each time it takes the one that is most similar to the comments
 * not yet represented by an earlier pick, so common points come first and repeats are avoided.
 */
fun makeCommentDigest(sentences: List<Sentence>, vectors: List<FloatArray>): List<CommentBullet> {
    val commentIds = sentences.map { it.commentId }.distinct()
    val index = commentIds.withIndex().associate { it.value to it.index }
    val owner = IntArray(sentences.size) { index.getValue(sentences[it].commentId) }
    // For every sentence, its best similarity with each comment.
    val similarity = vectors.map { a ->
        FloatArray(commentIds.size).also { best ->
            vectors.forEachIndexed { j, b -> best[owner[j]] = maxOf(best[owner[j]], dot(a, b)) }
        }
    }
    val covered = FloatArray(commentIds.size) { RELATED }
    val bullets = mutableListOf<CommentBullet>()
    val wanted = (commentIds.size / COMMENTS_PER_BULLET).coerceIn(MIN_BULLETS, MAX_BULLETS)
    while (bullets.size < wanted) {
        fun gain(i: Int): Float {
            var sum = 0f
            for (c in covered.indices) sum += maxOf(0f, similarity[i][c] - covered[c])
            val text = sentences[i].text
            return if (CONTEXT_START.matches(text) || text.endsWith("?")) sum * NEEDS_CONTEXT else sum
        }
        val best = sentences.indices.maxByOrNull(::gain) ?: break
        if (gain(best) < 0.01f) break
        val similar = similarity[best].indices.count { it != owner[best] && similarity[best][it] >= SIMILAR }
        bullets += CommentBullet(sentences[best].text, sentences[best].commentId, similar)
        for (c in covered.indices) covered[c] = maxOf(covered[c], similarity[best][c])
    }
    return bullets
}

internal fun dot(a: FloatArray, b: FloatArray): Float {
    var sum = 0f
    for (i in a.indices) sum += a[i] * b[i]
    return sum
}
