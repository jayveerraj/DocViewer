package com.jayveerraj.docviewer

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.pow

/**
 * Shows spreadsheet numbers the way their number format asks: Excel's built-in formats and simple
 * custom ones (decimals, thousands separators, percentages, scientific, dates and times).
 * Anything it doesn't understand falls back to the plain value.
 */
object NumberFormat {
    private val BUILT_IN = mapOf(
        0 to "General", 1 to "0", 2 to "0.00", 3 to "#,##0", 4 to "#,##0.00", 9 to "0%", 10 to "0.00%", 11 to "0.00E+00",
        12 to "# ?/?", 13 to "# ??/??", 14 to "m/d/yyyy", 15 to "d-mmm-yy", 16 to "d-mmm", 17 to "mmm-yy", 18 to "h:mm AM/PM",
        19 to "h:mm:ss AM/PM", 20 to "h:mm", 21 to "h:mm:ss", 22 to "m/d/yyyy h:mm", 37 to "#,##0 ;(#,##0)",
        38 to "#,##0 ;[Red](#,##0)", 39 to "#,##0.00;(#,##0.00)", 40 to "#,##0.00;[Red](#,##0.00)", 45 to "mm:ss",
        46 to "[h]:mm:ss", 47 to "mm:ss.0", 48 to "##0.0E+0", 49 to "@",
    )
    private val MONTHS = listOf("January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December")
    private val DAYS = listOf("Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday")
    private val elapsed = Regex("(?i)h+|m+|s+")

    /** The format code for [id]: the file's own, or a built-in one. */
    fun code(id: Int, custom: Map<Int, String>): String = custom[id] ?: BUILT_IN[id] ?: "General"

    fun format(value: Double, code: String, date1904: Boolean): String = try {
        formatOrNull(value, code, date1904) ?: general(value)
    } catch (e: Exception) {
        general(value)
    }

    private fun formatOrNull(value: Double, code: String, date1904: Boolean): String? {
        if (value.isNaN() || value.isInfinite()) return null
        val sections = sections(code)
        var section = sections[0]
        var number = value
        var signInFormat = false
        if (value < 0 && sections.size > 1 && sections[1].isNotBlank()) {
            section = sections[1]
            number = -value
            signInFormat = true
        } else if (value == 0.0 && sections.size > 2 && sections[2].isNotBlank()) {
            section = sections[2]
        }
        val tokens = tokenize(section)
        val codeText = tokens.filter { !it.literal }.joinToString("") { it.text }
        if (codeText.isBlank() && tokens.none { it.literal }) return general(number)
        if (codeText.equals("General", ignoreCase = true) || '@' in codeText) return general(number)
        if (isDate(tokens)) return date(value, tokens, date1904)
        return number(number, tokens, signInFormat)
    }

    /** Excel's "General" format: whole numbers as they are, others with up to 10 significant digits. */
    fun general(value: Double): String {
        if (value.isNaN() || value.isInfinite()) return value.toString()
        if (value == floor(value) && abs(value) < 1e15) return value.toLong().toString()
        val size = abs(value)
        if (size >= 1e11 || size < 1e-9) {
            val text = String.format(Locale.ROOT, "%.5E", value)
            val mantissa = text.substringBefore('E').trimEnd('0').trimEnd('.')
            return mantissa + "E" + text.substringAfter('E')
        }
        return BigDecimal.valueOf(value).round(MathContext(10)).stripTrailingZeros().toPlainString()
    }

    private class Token(val text: String, val literal: Boolean)

    /** Splits a format into its positive; negative; zero; text sections. */
    private fun sections(code: String): List<String> {
        val result = ArrayList<String>()
        val current = StringBuilder()
        var quoted = false
        var i = 0
        while (i < code.length) {
            val c = code[i]
            when {
                c == '"' -> {
                    quoted = !quoted
                    current.append(c)
                }
                c == '\\' && !quoted && i + 1 < code.length -> {
                    current.append(c).append(code[i + 1])
                    i++
                }
                c == ';' && !quoted -> {
                    result += current.toString()
                    current.clear()
                }
                else -> current.append(c)
            }
            i++
        }
        result += current.toString()
        return result
    }

    private fun tokenize(section: String): List<Token> {
        val tokens = ArrayList<Token>()
        var i = 0
        while (i < section.length) {
            val c = section[i]
            when {
                c == '"' -> {
                    val end = section.indexOf('"', i + 1).let { if (it < 0) section.length else it }
                    tokens += Token(section.substring(i + 1, end), true)
                    i = end + 1
                }
                c == '\\' && i + 1 < section.length -> {
                    tokens += Token(section[i + 1].toString(), true)
                    i += 2
                }
                c == '_' && i + 1 < section.length -> {
                    tokens += Token(" ", true)
                    i += 2
                }
                c == '*' && i + 1 < section.length -> i += 2
                c == '[' -> {
                    val end = section.indexOf(']', i).let { if (it < 0) section.length else it }
                    val inner = section.substring(i + 1, minOf(end, section.length))
                    // Colours, conditions and locales are left out; elapsed time like [h] is kept.
                    if (elapsed.matches(inner)) tokens += Token("[" + inner.lowercase(Locale.ROOT) + "]", false)
                    i = end + 1
                }
                section.regionMatches(i, "AM/PM", 0, 5, ignoreCase = true) -> {
                    tokens += Token("AM/PM", false)
                    i += 5
                }
                section.regionMatches(i, "A/P", 0, 3, ignoreCase = true) -> {
                    tokens += Token("A/P", false)
                    i += 3
                }
                else -> {
                    tokens += Token(c.toString(), false)
                    i++
                }
            }
        }
        return tokens
    }

    private fun isDate(tokens: List<Token>): Boolean = tokens.any {
        !it.literal && (it.text.startsWith("[") || it.text == "AM/PM" || it.text == "A/P" || it.text.lowercase(Locale.ROOT) in setOf("d", "m", "y", "h", "s"))
    }

    // ---- Numbers ----

    private fun number(value: Double, tokens: List<Token>, signInFormat: Boolean): String {
        fun isPlaceholder(t: Token) = !t.literal && t.text.length == 1 && t.text[0] in "0#?"
        val first = tokens.indexOfFirst(::isPlaceholder)
        if (first < 0) return tokens.joinToString("") { it.text }
        val last = tokens.indexOfLast(::isPlaceholder)
        val span = tokens.subList(first, last + 1).filter { !it.literal }.joinToString("") { it.text }
        if ('/' in span) return general(if (signInFormat) -value else value)
        val after = tokens.subList(last + 1, tokens.size)
        // Commas right after the last digit divide by 1000 each.
        val scaleCommas = after.takeWhile { !it.literal && it.text == "," }.size
        val percents = tokens.count { !it.literal && it.text == "%" }
        val scaled = value * 100.0.pow(percents) / 1000.0.pow(scaleCommas)

        val exponent = span.indexOfFirst { it == 'E' || it == 'e' }
        val mantissa = if (exponent >= 0) span.substring(0, exponent) else span
        val dot = mantissa.indexOf('.')
        val intPart = if (dot >= 0) mantissa.substring(0, dot) else mantissa
        val fracPart = if (dot >= 0) mantissa.substring(dot + 1) else ""
        val decimals = fracPart.count { it in "0#?" }
        val minDecimals = fracPart.count { it == '0' || it == '?' }
        val digits = if (exponent >= 0) {
            String.format(Locale.ROOT, "%.${decimals}E", abs(scaled))
        } else {
            val rounded = BigDecimal.valueOf(abs(scaled)).setScale(decimals, RoundingMode.HALF_UP).toPlainString()
            var whole = rounded.substringBefore('.')
            var fraction = if ('.' in rounded) rounded.substringAfter('.') else ""
            while (fraction.length > minDecimals && fraction.endsWith('0')) fraction = fraction.dropLast(1)
            val minWhole = intPart.count { it == '0' }
            if (whole == "0" && minWhole == 0) whole = ""
            whole = whole.padStart(minWhole, '0')
            if (',' in intPart && whole.length > 3) whole = whole.reversed().chunked(3).joinToString(",").reversed()
            if (fraction.isEmpty()) whole else "$whole.$fraction"
        }
        val negative = scaled < 0 && !signInFormat && digits.any { it in '1'..'9' }
        val prefix = tokens.subList(0, first).joinToString("") { it.text }
        val suffix = after.drop(scaleCommas).joinToString("") { it.text }
        return (if (negative) "-" else "") + prefix + digits + suffix
    }

    // ---- Dates and times ----

    /** A date and time of day from a spreadsheet date number. */
    class DateParts(val year: Int, val month: Int, val day: Int, val weekday: Int, val hour: Int, val minute: Int, val second: Int)

    /**
     * Converts a date number: days since 1900 (with Excel's made-up 29 February 1900)
     * or since 1904, plus the time of day as a fraction. Null for negative numbers.
     */
    fun dateParts(value: Double, date1904: Boolean): DateParts? {
        if (value < 0 || value > 2_958_466) return null
        var days = floor(value).toLong()
        var seconds = Math.round((value - days) * 86_400)
        if (seconds >= 86_400) {
            days++
            seconds -= 86_400
        }
        val hour = (seconds / 3600).toInt()
        val minute = (seconds / 60 % 60).toInt()
        val second = (seconds % 60).toInt()
        if (!date1904 && days == 60L) return DateParts(1900, 2, 29, 3, hour, minute, second)
        val epochDay = when {
            date1904 -> daysFromCivil(1904, 1, 1) + days
            days < 60 -> daysFromCivil(1899, 12, 31) + days
            else -> daysFromCivil(1899, 12, 30) + days
        }
        val (year, month, day) = civilFromDays(epochDay)
        return DateParts(year, month, day, Math.floorMod(epochDay + 4, 7L).toInt(), hour, minute, second)
    }

    private fun date(value: Double, tokens: List<Token>, date1904: Boolean): String? {
        val parts = dateParts(value, date1904) ?: return null
        // Runs of the same letter, like "yyyy" or "mm", become one token.
        val runs = ArrayList<Token>()
        for (token in tokens) {
            val previous = runs.lastOrNull()
            val letter = !token.literal && token.text.length == 1 && token.text[0].isLetter()
            if (letter && previous != null && !previous.literal && previous.text.all { it.equals(token.text[0], ignoreCase = true) }) {
                runs[runs.lastIndex] = Token(previous.text + token.text, false)
            } else {
                runs += token
            }
        }
        val twelveHour = runs.any { !it.literal && (it.text == "AM/PM" || it.text == "A/P") }
        val out = StringBuilder()
        for ((index, token) in runs.withIndex()) {
            if (token.literal) {
                out.append(token.text)
                continue
            }
            val text = token.text.lowercase(Locale.ROOT)
            val length = text.length
            when {
                text == "am/pm" -> out.append(if (parts.hour < 12) "AM" else "PM")
                text == "a/p" -> out.append(if (parts.hour < 12) "A" else "P")
                text.startsWith("[") -> {
                    val unit = text[1]
                    val total = when (unit) {
                        'h' -> floor(value * 24).toLong()
                        'm' -> floor(value * 1440).toLong()
                        else -> Math.round(value * 86_400)
                    }
                    out.append(total.toString().padStart(length - 2, '0'))
                }
                text[0] == 'y' -> out.append(if (length <= 2) (parts.year % 100).toString().padStart(2, '0') else parts.year.toString())
                text[0] == 'm' && isMinute(runs, index) -> out.append(parts.minute.toString().padStart(minOf(length, 2), '0'))
                text[0] == 'm' -> out.append(
                    when (length) {
                        1 -> parts.month.toString()
                        2 -> parts.month.toString().padStart(2, '0')
                        3 -> MONTHS[parts.month - 1].take(3)
                        5 -> MONTHS[parts.month - 1].take(1)
                        else -> MONTHS[parts.month - 1]
                    },
                )
                text[0] == 'd' -> out.append(
                    when (length) {
                        1 -> parts.day.toString()
                        2 -> parts.day.toString().padStart(2, '0')
                        3 -> DAYS[parts.weekday].take(3)
                        else -> DAYS[parts.weekday]
                    },
                )
                text[0] == 'h' -> {
                    val hour = if (twelveHour) (parts.hour + 11) % 12 + 1 else parts.hour
                    out.append(hour.toString().padStart(minOf(length, 2), '0'))
                }
                text[0] == 's' -> out.append(parts.second.toString().padStart(minOf(length, 2), '0'))
                else -> out.append(token.text)
            }
        }
        return out.toString()
    }

    /** "m" means minutes right after hours or right before seconds; otherwise it is the month. */
    private fun isMinute(runs: List<Token>, index: Int): Boolean {
        fun isLetters(t: Token) = !t.literal && (t.text[0].isLetter() || t.text.startsWith("["))
        val before = runs.subList(0, index).lastOrNull(::isLetters)?.text?.lowercase(Locale.ROOT)
        val after = runs.subList(index + 1, runs.size).firstOrNull(::isLetters)?.text?.lowercase(Locale.ROOT)
        return before?.let { it.startsWith("h") || it.startsWith("[h") } == true || after?.let { it.startsWith("s") || it.startsWith("[s") } == true
    }

    // Howard Hinnant's civil calendar algorithms; days are counted from 1970-01-01.
    private fun daysFromCivil(year: Int, month: Int, day: Int): Long {
        val y = (if (month <= 2) year - 1 else year).toLong()
        val era = Math.floorDiv(y, 400L)
        val yoe = y - era * 400
        val mp = (month + 9) % 12
        val doy = (153 * mp + 2) / 5 + day - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era * 146_097 + doe - 719_468
    }

    private fun civilFromDays(days: Long): Triple<Int, Int, Int> {
        val z = days + 719_468
        val era = Math.floorDiv(z, 146_097L)
        val doe = z - era * 146_097
        val yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        val day = (doy - (153 * mp + 2) / 5 + 1).toInt()
        val month = (if (mp < 10) mp + 3 else mp - 9).toInt()
        val year = (yoe + era * 400 + if (month <= 2) 1 else 0).toInt()
        return Triple(year, month, day)
    }
}
