package app.voxly.engine

/**
 * Splits input text into the units we hand to the model one at a time.
 *
 * Pocket TTS (via sherpa-onnx) delivers audio only when a whole segment is done,
 * so segment length directly sets latency:
 *  - the FIRST segment is kept short (first clause) → first word plays sooner;
 *  - later segments are full sentences (better prosody), long ones split at , ; :
 *  - tiny fragments are merged so we don't pay the per-segment overhead for "Hi."
 */
object TextSegmenter {

    private val sentenceEnd = Regex("""(?<=[.!?…。！？])["'”’)\]]*\s+""")
    private val clauseBreak = Regex("""(?<=[,;:—–])\s+""")
    private val spaces = Regex("""[ \t ]+""")

    fun split(
        text: String,
        firstMax: Int = 48,
        maxLen: Int = 220,
        minLen: Int = 20,
    ): List<String> {
        val paragraphs = text.replace("\r", "").split(Regex("\n+"))
            .map { it.replace(spaces, " ").trim() }
            .filter { it.isNotEmpty() }

        val sentences = mutableListOf<String>()
        for (p in paragraphs) {
            for (s in p.split(sentenceEnd)) {
                val t = s.trim()
                if (t.isEmpty()) continue
                if (t.length <= maxLen) sentences += t else sentences += splitLong(t, maxLen)
            }
        }

        // Merge very short sentences into the following one.
        val merged = mutableListOf<String>()
        var carry = ""
        for (s in sentences) {
            val joined = if (carry.isEmpty()) s else "$carry $s"
            val min = minLen
            if (joined.length < min) carry = joined else { merged += joined; carry = "" }
        }
        if (carry.isNotEmpty()) {
            if (merged.isNotEmpty() && merged.last().length + carry.length < maxLen) {
                merged[merged.lastIndex] = merged.last() + " " + carry
            } else merged += carry
        }
        if (merged.isEmpty()) return emptyList()

        // Shorten the first segment to its first clause for faster time-to-first-audio.
        val first = merged[0]
        if (first.length > firstMax) {
            val parts = first.split(clauseBreak)
            var head = ""
            var i = 0
            while (i < parts.size && (head.isEmpty() || head.length + parts[i].length + 1 <= firstMax)) {
                head = if (head.isEmpty()) parts[i] else "$head ${parts[i]}"
                i++
                if (head.length >= 18) break
            }
            if (i < parts.size && head.length >= 12) {
                val tail = parts.drop(i).joinToString(" ")
                merged[0] = head
                merged.add(1, tail)
            }
        }
        return merged
    }

    private fun splitLong(s: String, maxLen: Int): List<String> {
        val out = mutableListOf<String>()
        var cur = ""
        for (part in s.split(clauseBreak)) {
            if (part.length > maxLen) {
                if (cur.isNotEmpty()) { out += cur; cur = "" }
                out += splitWords(part, maxLen)
                continue
            }
            cur = if (cur.isEmpty()) part else if (cur.length + part.length + 1 <= maxLen) "$cur $part" else { out += cur; part }
        }
        if (cur.isNotEmpty()) out += cur
        return out
    }

    private fun splitWords(s: String, maxLen: Int): List<String> {
        val out = mutableListOf<String>()
        var cur = StringBuilder()
        for (w in s.split(' ')) {
            if (cur.isNotEmpty() && cur.length + w.length + 1 > maxLen) { out += cur.toString(); cur = StringBuilder() }
            if (cur.isNotEmpty()) cur.append(' ')
            cur.append(w)
        }
        if (cur.isNotEmpty()) out += cur.toString()
        return out
    }
}
