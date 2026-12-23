package com.dualcam.core.text

/**
 * Recognisers write numbers and symbols as spoken words, scripts usually do not. This expands
 * the written form ("$25", "2024", "40%") into the words a recogniser will most likely return.
 *
 * English only: other languages keep their digits, which the tracker treats as skippable words.
 */
object SpokenForms {
    private val ones = arrayOf(
        "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten",
        "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen",
    )
    private val tens = arrayOf("", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety")

    private val number = Regex("""^([$€£₹]?)(\d[\d,]*)(\.\d+)?(%?)$""")
    private val ordinal = Regex("""^(\d+)(st|nd|rd|th)$""", RegexOption.IGNORE_CASE)
    private val ordinals = mapOf(
        "one" to "first", "two" to "second", "three" to "third", "five" to "fifth", "eight" to "eighth",
        "nine" to "ninth", "twelve" to "twelfth",
    )

    fun expand(raw: String): List<String> {
        if (raw == "&") return listOf("and")
        number.matchEntire(raw)?.let { m ->
            val (currency, whole, fraction, percent) = m.destructured
            val value = whole.replace(",", "").toLongOrNull() ?: return listOf(TextNormalizer.word(raw))
            val out = ArrayList<String>()
            val isYear = currency.isEmpty() && percent.isEmpty() && fraction.isEmpty() && ',' !in whole && value in 1100..2099
            out += if (isYear) year(value.toInt()) else cardinal(value)
            if (fraction.isNotEmpty()) {
                out += "point"
                fraction.drop(1).forEach { out += ones[it.digitToInt()] }
            }
            when (currency) {
                "$" -> out += "dollars"
                "€" -> out += "euros"
                "£" -> out += "pounds"
                "₹" -> out += "rupees"
            }
            if (percent.isNotEmpty()) out += "percent"
            return out
        }
        ordinal.matchEntire(raw)?.let { m ->
            val words = cardinal(m.groupValues[1].toLongOrNull() ?: return listOf(TextNormalizer.word(raw))).toMutableList()
            val last = words.removeAt(words.lastIndex)
            words += ordinals[last] ?: if (last.endsWith("y")) last.dropLast(1) + "ieth" else last + "th"
            return words
        }
        val w = TextNormalizer.word(raw)
        return if (w.isEmpty()) emptyList() else listOf(w)
    }

    private fun year(v: Int): List<String> {
        val hi = v / 100
        val lo = v % 100
        return when {
            v in 2000..2009 -> cardinal(v.toLong())
            lo == 0 -> cardinal(hi.toLong()) + "hundred"
            lo < 10 -> cardinal(hi.toLong()) + "oh" + ones[lo]
            else -> cardinal(hi.toLong()) + cardinal(lo.toLong())
        }
    }

    fun cardinal(v: Long): List<String> {
        if (v < 0 || v >= 1_000_000_000_000L) return v.toString().filter(Char::isDigit).map { ones[it.digitToInt()] }
        if (v < 20) return listOf(ones[v.toInt()])
        val out = ArrayList<String>()
        var rest = v
        for ((scale, name) in listOf(1_000_000_000L to "billion", 1_000_000L to "million", 1000L to "thousand", 100L to "hundred")) {
            if (rest >= scale) {
                out += cardinal(rest / scale)
                out += name
                rest %= scale
            }
        }
        if (rest >= 20) {
            out += tens[(rest / 10).toInt()]
            rest %= 10
        }
        if (rest > 0) out += ones[rest.toInt()]
        return out
    }
}
