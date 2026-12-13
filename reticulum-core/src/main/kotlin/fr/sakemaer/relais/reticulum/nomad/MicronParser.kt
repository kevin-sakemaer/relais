package fr.sakemaer.relais.reticulum.nomad

/**
 * Pure Kotlin parser for Reticulum NomadNet `.mu` (Micron) markup pages.
 *
 * Supports:
 * - Section headers `>`, `>>`, `>>>`
 * - Dividers `-` or `-<char>`
 * - Formatting escapes `` `! `` bold, `` `* `` italic, `` `_ `` underline, `` `` `` reset
 * - Foreground/background color tags `` `Fxxx `` / `` `Bxxx `` / `` `f `` / `` `b ``
 * - Alignment tags `` `c `` / `` `r `` / `` `l `` / `` `a ``
 * - Links `` `[label`destOrPath`field1|field2] ``
 * - Form inputs `` `<size|fieldName`defaultValue> ``
 * - Escaped literals `\`
 */
object MicronParser {

    enum class Align { LEFT, CENTER, RIGHT }

    data class TextStyle(
        val bold: Boolean = false,
        val italic: Boolean = false,
        val underline: Boolean = false,
        val fgHex: String? = null,
        val bgHex: String? = null,
        val align: Align = Align.LEFT,
    )

    sealed class Span {
        data class Text(val text: String, val style: TextStyle) : Span()
        data class Link(val label: String, val target: String, val fields: List<String>, val style: TextStyle) : Span()
        data class InputField(val fieldName: String, val defaultValue: String, val widthChars: Int, val style: TextStyle) : Span()
    }

    sealed class Node {
        data class Heading(val level: Int, val spans: List<Span>) : Node()
        data class Divider(val ch: Char = '─') : Node()
        data class Paragraph(val spans: List<Span>, val align: Align) : Node()
    }

    fun parse(markup: String): List<Node> {
        val nodes = ArrayList<Node>()
        var style = TextStyle()

        for (rawLine in markup.lines()) {
            val line = rawLine.trimEnd('\r')
            if (line.startsWith("#") && !line.startsWith("#!")) {
                // Micron comment
                continue
            }
            if (line == "-" || (line.length == 2 && line.startsWith("-"))) {
                val divChar = if (line.length == 2) line[1] else '─'
                nodes.add(Node.Divider(divChar))
                continue
            }
            if (line.startsWith(">")) {
                var level = 0
                while (level < line.length && line[level] == '>') level++
                val content = line.substring(level).trimStart()
                val (spans, nextStyle) = parseInlineSpans(content, style)
                style = nextStyle
                nodes.add(Node.Heading(level.coerceIn(1, 6), spans))
                continue
            }
            val (spans, nextStyle) = parseInlineSpans(line, style)
            style = nextStyle
            nodes.add(Node.Paragraph(spans, style.align))
        }
        return nodes
    }

    private fun parseInlineSpans(line: String, initialStyle: TextStyle): Pair<List<Span>, TextStyle> {
        val spans = ArrayList<Span>()
        val buf = StringBuilder()
        var style = initialStyle
        var i = 0

        fun flushBuf() {
            if (buf.isNotEmpty()) {
                spans.add(Span.Text(buf.toString(), style))
                buf.clear()
            }
        }

        while (i < line.length) {
            val c = line[i]
            if (c == '\\' && i + 1 < line.length) {
                buf.append(line[i + 1])
                i += 2
                continue
            }
            if (c == '`' && i + 1 < line.length) {
                val next = line[i + 1]
                when (next) {
                    '`' -> {
                        flushBuf()
                        style = TextStyle(align = style.align)
                        i += 2
                        continue
                    }
                    '!' -> {
                        flushBuf()
                        style = style.copy(bold = !style.bold)
                        i += 2
                        continue
                    }
                    '*' -> {
                        flushBuf()
                        style = style.copy(italic = !style.italic)
                        i += 2
                        continue
                    }
                    '_' -> {
                        flushBuf()
                        style = style.copy(underline = !style.underline)
                        i += 2
                        continue
                    }
                    'c' -> {
                        flushBuf()
                        style = style.copy(align = Align.CENTER)
                        i += 2
                        continue
                    }
                    'r' -> {
                        flushBuf()
                        style = style.copy(align = Align.RIGHT)
                        i += 2
                        continue
                    }
                    'l', 'a' -> {
                        flushBuf()
                        style = style.copy(align = Align.LEFT)
                        i += 2
                        continue
                    }
                    'f' -> {
                        flushBuf()
                        style = style.copy(fgHex = null)
                        i += 2
                        continue
                    }
                    'b' -> {
                        flushBuf()
                        style = style.copy(bgHex = null)
                        i += 2
                        continue
                    }
                    'F' -> {
                        if (i + 4 < line.length) {
                            val code = line.substring(i + 2, i + 5)
                            flushBuf()
                            style = style.copy(fgHex = expandRgb3(code))
                            i += 5
                            continue
                        }
                    }
                    'B' -> {
                        if (i + 4 < line.length) {
                            val code = line.substring(i + 2, i + 5)
                            flushBuf()
                            style = style.copy(bgHex = expandRgb3(code))
                            i += 5
                            continue
                        }
                    }
                    '[' -> {
                        val endIdx = line.indexOf(']', i + 2)
                        if (endIdx > i + 2) {
                            flushBuf()
                            val inner = line.substring(i + 2, endIdx)
                            val parts = inner.split('`')
                            val (label, target, fieldSpecs) = when {
                                parts.size >= 3 -> Triple(parts[0], parts[1], parts[2].split('|').filter { it.isNotBlank() })
                                parts.size == 2 -> Triple(parts[0], parts[1], emptyList())
                                else -> Triple(inner, inner, emptyList())
                            }
                            spans.add(
                                Span.Link(
                                    label = label.ifBlank { target },
                                    target = target.trim(),
                                    fields = fieldSpecs,
                                    style = style,
                                ),
                            )
                            i = endIdx + 1
                            continue
                        }
                    }
                    '<' -> {
                        val endIdx = line.indexOf('>', i + 2)
                        if (endIdx > i + 2) {
                            flushBuf()
                            val inner = line.substring(i + 2, endIdx)
                            val backtickParts = inner.split('`')
                            val metaPart = backtickParts[0]
                            val defaultVal = backtickParts.getOrNull(1) ?: ""
                            val pipeParts = metaPart.split('|')
                            val (width, name) = if (pipeParts.size >= 2) {
                                (pipeParts[0].toIntOrNull() ?: 24).coerceIn(4, 128) to pipeParts[1].trim()
                            } else {
                                24 to metaPart.trim()
                            }
                            if (name.isNotEmpty()) {
                                spans.add(Span.InputField(name, defaultVal, width, style))
                            }
                            i = endIdx + 1
                            continue
                        }
                    }
                }
            }
            buf.append(c)
            i++
        }
        flushBuf()
        return spans to style
    }

    private fun expandRgb3(code: String): String? {
        if (code.length != 3 || code.any { it !in '0'..'9' && it !in 'a'..'f' && it !in 'A'..'F' }) {
            return null
        }
        val r = "${code[0]}${code[0]}"
        val g = "${code[1]}${code[1]}"
        val b = "${code[2]}${code[2]}"
        return "#$r$g$b".lowercase()
    }
}
