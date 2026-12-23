package ch.ristin.news

import java.text.Normalizer

private const val MAX_WORD_LENGTH = 100
private const val MAX_TOKENS = 128

/** The lower-casing BERT tokenizer that all-MiniLM-L6-v2 was trained with. */
class WordPieceTokenizer(vocabulary: List<String>) {
    private val ids = vocabulary.withIndex().associate { (index, token) -> token to index.toLong() }
    private val unknown = ids.getValue("[UNK]")
    private val start = ids.getValue("[CLS]")
    private val end = ids.getValue("[SEP]")

    fun encode(text: String): LongArray {
        val pieces = words(text).flatMap(::split).take(MAX_TOKENS - 2)
        return (listOf(start) + pieces + end).toLongArray()
    }

    /** Splits at white space; punctuation and Chinese characters become words of their own. */
    private fun words(text: String): List<String> {
        val spaced = StringBuilder()
        val plain = Normalizer.normalize(text, Normalizer.Form.NFD).lowercase()
        plain.codePoints().forEach { c ->
            when {
                Character.isWhitespace(c) || Character.isSpaceChar(c) -> spaced.append(' ')
                Character.getType(c) == Character.NON_SPACING_MARK.toInt() || isControl(c) -> Unit
                isPunctuation(c) || isChinese(c) -> spaced.append(' ').appendCodePoint(c).append(' ')
                else -> spaced.appendCodePoint(c)
            }
        }
        return spaced.split(' ').filter { it.isNotEmpty() }
    }

    /** Greedily takes the longest known piece; a word with an unknown part is unknown as a whole. */
    private fun split(word: String): List<Long> {
        if (word.codePointCount(0, word.length) > MAX_WORD_LENGTH) return listOf(unknown)
        val pieces = mutableListOf<Long>()
        var from = 0
        while (from < word.length) {
            val prefix = if (from == 0) "" else "##"
            val to = (word.length downTo from + 1).firstOrNull { prefix + word.substring(from, it) in ids }
                ?: return listOf(unknown)
            pieces += ids.getValue(prefix + word.substring(from, to))
            from = to
        }
        return pieces
    }

    private fun isControl(c: Int) = c == 0xFFFD || when (Character.getType(c).toByte()) {
        Character.CONTROL, Character.FORMAT, Character.PRIVATE_USE, Character.SURROGATE -> true
        else -> false
    }

    private fun isPunctuation(c: Int) =
        c in 33..47 || c in 58..64 || c in 91..96 || c in 123..126 ||
            when (Character.getType(c).toByte()) {
                Character.CONNECTOR_PUNCTUATION, Character.DASH_PUNCTUATION, Character.START_PUNCTUATION,
                Character.END_PUNCTUATION, Character.INITIAL_QUOTE_PUNCTUATION,
                Character.FINAL_QUOTE_PUNCTUATION, Character.OTHER_PUNCTUATION -> true
                else -> false
            }

    private fun isChinese(c: Int) =
        c in 0x4E00..0x9FFF || c in 0x3400..0x4DBF || c in 0x20000..0x2A6DF || c in 0x2A700..0x2CEAF ||
            c in 0xF900..0xFAFF || c in 0x2F800..0x2FA1F
}
