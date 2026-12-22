package ch.ristin.news

import kotlinx.serialization.Serializable

private const val BULLETS = 15

/** Average similarity from which two groups of titles count as the same topic. */
private const val SAME_TOPIC = 0.45f

private val HN_PREFIX = Regex("^(Show|Ask|Tell|Launch) HN:\\s*", RegexOption.IGNORE_CASE)

/** [title] is the title of the most central post; [postIds] starts with that post. */
@Serializable
data class DigestBullet(val title: String, val postIds: List<Long>)

/** Without its prefix, a "Show HN" title is not similar to every other "Show HN" title. */
fun titleForEmbedding(title: String) = title.replace(HN_PREFIX, "")

/** The topics with the most points. [vectors] has one normalized vector per post. */
fun makeDigest(
    posts: List<NewsItem>, vectors: List<FloatArray>, sameTopic: Float = SAME_TOPIC,
): List<DigestBullet> {
    val similarity = vectors.map { a -> FloatArray(vectors.size) { dot(a, vectors[it]) } }
    return bullets(posts, group(similarity, sameTopic)) { post, group -> group.sumOf { similarity[post][it].toDouble() } }
}

/** Used when the model does not work: every post is its own topic. */
fun makeSimpleDigest(posts: List<NewsItem>) = bullets(posts, posts.indices.map { listOf(it) }) { _, _ -> 0.0 }

private fun bullets(
    posts: List<NewsItem>, groups: List<List<Int>>, centrality: (Int, List<Int>) -> Double,
): List<DigestBullet> =
    groups.sortedByDescending { group -> group.sumOf { posts[it].hn!!.points } }
        .take(BULLETS)
        .map { group ->
            val sorted = group.sortedByDescending { centrality(it, group) }
            DigestBullet(posts[sorted.first()].title, sorted.map { posts[it].hn!!.id })
        }

/** Average-link clustering: joins the two most similar groups until none are similar enough. */
private fun group(similarity: List<FloatArray>, sameTopic: Float): List<List<Int>> {
    val groups = similarity.indices.map { mutableListOf(it) }.toMutableList()
    while (true) {
        var best = sameTopic
        var pair: Pair<Int, Int>? = null
        for (i in groups.indices) for (j in i + 1 until groups.size) {
            var sum = 0f
            for (a in groups[i]) for (b in groups[j]) sum += similarity[a][b]
            val average = sum / (groups[i].size * groups[j].size)
            if (average >= best) {
                best = average
                pair = i to j
            }
        }
        val (i, j) = pair ?: return groups
        groups[i] += groups.removeAt(j)
    }
}

internal fun dot(a: FloatArray, b: FloatArray): Float {
    var sum = 0f
    for (i in a.indices) sum += a[i] * b[i]
    return sum
}
