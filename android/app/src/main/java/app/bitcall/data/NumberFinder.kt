package app.bitcall.data

/** Finds the phone numbers in a piece of text, such as a whole message you copied. */
object NumberFinder {
    private const val MAX = 6
    /** What people put between the parts of one number. Never a line break: that starts another number. */
    private const val SEP = """[ .\-/]{0,3}"""
    private val NUMBER = Regex(
        """(?<![\d+*#])(?:""" +
            // Canada and US: 403-555-0123, (403) 555 0123, +1 403.555.0123
            """(?:\+?1$SEP)?(?:\([2-9]\d{2}\)|[2-9]\d{2})$SEP[2-9]\d{2}$SEP\d{4}""" +
            // Anywhere else, written with its + code: +44 20 7946 0958, +44 (0)20 7946 0958
            """|\+\d(?:$SEP(?:\(0\)$SEP)?\(?\d\)?){6,14}""" +
            // Local, without an area code: 555-0123
            """|[2-9]\d{2}[ .\-]\d{4}""" +
            // Written in one piece
            """|\d{7,15}""" +
            """)(?!\d)(?![\-.]\d)(?:[ ,]*(?:ext\.?|extension|x)[ .:]*(\d{1,6})(?!\d))?""",
        RegexOption.IGNORE_CASE,
    )
    /** Nothing but a number or a code, as in "611", "*86" or "403-555-0123,,42#". */
    private val WHOLE = Regex("""[+\d*#(][\d*#,;() .\-/]*""")

    /** Copied on their own, these are an internet address or a date. */
    private val NOT_A_NUMBER = Regex("""\d{1,3}(\.\d{1,3}){3}|\d{1,4}([\-/.])\d{1,2}\2\d{1,4}""")

    /** Ready-to-dial numbers in the order they appear, each once; empty if there are none. */
    fun find(text: String): List<String> {
        val t = plain(text)
        val found = NUMBER.findAll(t).map { m ->
            val ext = m.groupValues[1]
            // The extension is dialled after a pause; the words and commas before it are dropped.
            if (ext.isEmpty()) dialable(m.value) else dialable(m.value.removeSuffix(ext)).trimEnd(',') + ",$ext"
        }.distinctBy { Phone.key(it.substringBefore(',')) + it.substringAfter(',', "") }.take(MAX).toList()
        if (found.size > 1) return found
        val whole = t.trim().removePrefix("tel:")
        if (WHOLE.matches(whole) && !NOT_A_NUMBER.matches(whole)) dialable(whole).let { if (it.count(Char::isDigit) in 2..15 || (found.isNotEmpty() && it.length <= 40)) return listOf(it) }
        return found
    }

    private fun dialable(s: String): String {
        // "+44 (0)20…": the bracketed 0 is only for callers inside the country.
        val t = if (s.startsWith("+")) s.replace("(0)", "") else s
        return t.filterIndexed { i, c -> c in '0'..'9' || c in "*#,;" || (c == '+' && i == 0) }
    }

    /** Copied text hides surprises: other alphabets' digits, fancy dashes and spaces, invisible direction marks. */
    private fun plain(text: String) = buildString {
        for (c in text.take(20_000)) when {
            c.isDigit() -> append(Character.getNumericValue(c))
            c == '\uFF0B' -> append('+')
            c in '\u2010'..'\u2015' || c == '\u2212' -> append('-')
            c == '\n' || c == '\r' -> append('\n')
            c == '\t' || Character.isSpaceChar(c) -> append(' ')
            c.category == CharCategory.FORMAT -> {}
            else -> append(c)
        }
    }
}
