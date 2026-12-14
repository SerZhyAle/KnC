import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Properties
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.w3c.dom.Element
import org.w3c.dom.Node

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
}

val propsFile = file("content-version.properties")
val contentProps = Properties().apply {
    propsFile.inputStream().use(::load)
}
val declaredContentVersion = contentProps.getProperty("contentVersion")?.toIntOrNull()
    ?: throw GradleException("content/content-version.properties must declare an integer contentVersion.")
val declaredManifestHash = contentProps.getProperty("manifestHash")?.trim()?.takeIf { it.isNotBlank() }
    ?: throw GradleException("content/content-version.properties must declare a non-blank manifestHash.")
if (!Regex("^[0-9a-f]{64}$").matches(declaredManifestHash)) {
    throw GradleException("content/content-version.properties manifestHash must be 64 lowercase hex chars: '$declaredManifestHash'")
}

val rootContentVersion = providers.gradleProperty("knc.contentVersion").orNull?.toIntOrNull()
if (rootContentVersion != null && rootContentVersion != declaredContentVersion) {
    throw GradleException(
        "knc.contentVersion ($rootContentVersion) disagrees with content/content-version.properties ($declaredContentVersion)."
    )
}

abstract class GenerateCanonicalContentTask : DefaultTask() {
    @get:Input
    abstract val contentVersion: Property<Int>

    @get:Input
    abstract val expectedManifestHash: Property<String>

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val stringsFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val helpMapFile: RegularFileProperty

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val svgDir: DirectoryProperty

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val modsDir: DirectoryProperty

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val legacyAssetsDir: DirectoryProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val legacyModesFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val legacySoundFile: RegularFileProperty

    @get:OutputDirectory
    abstract val kotlinCommonDir: DirectoryProperty

    @get:OutputDirectory
    abstract val androidResDir: DirectoryProperty

    @get:OutputDirectory
    abstract val androidAssetsDir: DirectoryProperty

    @get:OutputDirectory
    abstract val jvmResourcesDir: DirectoryProperty

    @get:OutputDirectory
    abstract val jsResourcesDir: DirectoryProperty

    private class SimpleJsonParser(private val text: String) {
        private var index = 0

        fun parse(): Any? {
            skipWhitespace()
            val value = parseValue()
            skipWhitespace()
            if (index != text.length) {
                throw GradleException("Unexpected trailing JSON content at index $index")
            }
            return value
        }

        private fun parseValue(): Any? {
            skipWhitespace()
            if (index >= text.length) throw GradleException("Unexpected end of JSON")
            return when (val ch = text[index]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't', 'f' -> parseBoolean()
                'n' -> parseNull()
                '-', in '0'..'9' -> parseNumber()
                else -> throw GradleException("Unexpected JSON char '$ch' at index $index")
            }
        }

        private fun parseObject(): Map<String, Any?> {
            index++
            val result = linkedMapOf<String, Any?>()
            skipWhitespace()
            if (index < text.length && text[index] == '}') {
                index++
                return result
            }
            while (true) {
                skipWhitespace()
                val key = parseString()
                skipWhitespace()
                expect(':')
                val value = parseValue()
                result[key] = value
                skipWhitespace()
                if (index >= text.length) throw GradleException("Unterminated JSON object")
                when (text[index]) {
                    ',' -> index++
                    '}' -> {
                        index++
                        return result
                    }
                    else -> throw GradleException("Expected ',' or '}' in JSON object at index $index")
                }
            }
        }

        private fun parseArray(): List<Any?> {
            index++
            val result = mutableListOf<Any?>()
            skipWhitespace()
            if (index < text.length && text[index] == ']') {
                index++
                return result
            }
            while (true) {
                result += parseValue()
                skipWhitespace()
                if (index >= text.length) throw GradleException("Unterminated JSON array")
                when (text[index]) {
                    ',' -> index++
                    ']' -> {
                        index++
                        return result
                    }
                    else -> throw GradleException("Expected ',' or ']' in JSON array at index $index")
                }
            }
        }

        private fun parseString(): String {
            expect('"')
            val sb = StringBuilder()
            while (index < text.length) {
                val ch = text[index++]
                when (ch) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (index >= text.length) throw GradleException("Unterminated JSON escape")
                        when (val esc = text[index++]) {
                            '"', '\\', '/' -> sb.append(esc)
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (index + 4 > text.length) throw GradleException("Invalid unicode escape in JSON")
                                val hex = text.substring(index, index + 4)
                                sb.append(hex.toInt(16).toChar())
                                index += 4
                            }
                            else -> throw GradleException("Unknown JSON escape '\\$esc'")
                        }
                    }
                    else -> sb.append(ch)
                }
            }
            throw GradleException("Unterminated JSON string")
        }

        private fun parseBoolean(): Boolean {
            return if (text.startsWith("true", index)) {
                index += 4
                true
            } else if (text.startsWith("false", index)) {
                index += 5
                false
            } else {
                throw GradleException("Invalid JSON boolean at index $index")
            }
        }

        private fun parseNull(): Any? {
            if (text.startsWith("null", index)) {
                index += 4
                return null
            }
            throw GradleException("Invalid JSON null at index $index")
        }

        private fun parseNumber(): Number {
            val start = index
            if (text[index] == '-') index++
            while (index < text.length && text[index] in '0'..'9') index++
            var isFloat = false
            if (index < text.length && text[index] == '.') {
                isFloat = true
                index++
                while (index < text.length && text[index] in '0'..'9') index++
            }
            if (index < text.length && (text[index] == 'e' || text[index] == 'E')) {
                isFloat = true
                index++
                if (index < text.length && (text[index] == '+' || text[index] == '-')) index++
                while (index < text.length && text[index] in '0'..'9') index++
            }
            val raw = text.substring(start, index)
            return if (isFloat) raw.toDouble() else raw.toLong()
        }

        private fun skipWhitespace() {
            while (index < text.length && text[index] in charArrayOf(' ', '\t', '\r', '\n')) {
                index++
            }
        }

        private fun expect(expected: Char) {
            if (index >= text.length || text[index] != expected) {
                throw GradleException("Expected '$expected' at JSON index $index")
            }
            index++
        }
    }

    private fun toJsonString(value: Any?, indent: Int = 0): String {
        val pad = "  ".repeat(indent)
        val childPad = "  ".repeat(indent + 1)
        return when (value) {
            null -> "null"
            is Boolean, is Int, is Long, is Double -> value.toString()
            is String -> buildString {
                append('"')
                for (ch in value) {
                    when (ch) {
                        '"' -> append("\\\"")
                        '\\' -> append("\\\\")
                        '\b' -> append("\\b")
                        '\u000C' -> append("\\f")
                        '\n' -> append("\\n")
                        '\r' -> append("\\r")
                        '\t' -> append("\\t")
                        else -> {
                            if (ch.code < 0x20) {
                                append("\\u%04x".format(ch.code))
                            } else {
                                append(ch)
                            }
                        }
                    }
                }
                append('"')
            }
            is Map<*, *> -> {
                if (value.isEmpty()) return "{}"
                val entries = value.entries.joinToString(",\n") { (k, v) ->
                    "$childPad${toJsonString(k.toString())}: ${toJsonString(v, indent + 1)}"
                }
                "{\n$entries\n$pad}"
            }
            is Iterable<*> -> {
                val list = value.toList()
                if (list.isEmpty()) return "[]"
                val items = list.joinToString(",\n") { item ->
                    "$childPad${toJsonString(item, indent + 1)}"
                }
                "[\n$items\n$pad]"
            }
            else -> toJsonString(value.toString(), indent)
        }
    }

    private fun normalizeLf(raw: String): String {
        val noBom = if (raw.startsWith("\uFEFF")) raw.substring(1) else raw
        return noBom.replace("\r\n", "\n").replace("\r", "\n")
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun escapeKotlinString(raw: String): String = buildString {
        for (ch in raw) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '$' -> append("\\$")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(ch)
            }
        }
    }

    private fun escapeAndroidXmlString(raw: String): String {
        val sb = StringBuilder()
        for (idx in raw.indices) {
            val ch = raw[idx]
            if (idx == 0 && (ch == '?' || ch == '@')) {
                sb.append('\\').append(ch)
                continue
            }
            when (ch) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '\\' -> sb.append("\\\\")
                '\'' -> sb.append("\\'")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\t' -> sb.append("\\t")
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun escapeXmlAttr(raw: String): String =
        raw.replace("&", "&amp;")
            .replace("\"", "&quot;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")

    private fun normalizeAndroidColor(raw: String): String {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("#")) {
            throw GradleException("Unsupported SVG color '$raw': expected #RGB, #RRGGBB, or #AARRGGBB")
        }
        val hex = trimmed.substring(1)
        return when (hex.length) {
            3 -> {
                val r = "${hex[0]}${hex[0]}"
                val g = "${hex[1]}${hex[1]}"
                val b = "${hex[2]}${hex[2]}"
                "#FF${r.uppercase()}${g.uppercase()}${b.uppercase()}"
            }
            6 -> "#FF${hex.uppercase()}"
            8 -> "#${hex.uppercase()}"
            else -> throw GradleException("Unsupported SVG hex color '$raw'")
        }
    }

    private fun fmtNum(v: Double): String {
        val asLong = v.toLong()
        return if (v == asLong.toDouble()) asLong.toString() else v.toString()
    }

    private fun convertSvgToVectorDrawable(svgFile: File, svgText: String): Triple<Int, Int, String> {
        val factory = DocumentBuilderFactory.newInstance().apply {
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            isNamespaceAware = false
        }
        val doc = factory.newDocumentBuilder().parse(svgText.byteInputStream(StandardCharsets.UTF_8))
        val root = doc.documentElement
            ?: throw GradleException("Missing root element in ${svgFile.name}")
        if (root.tagName != "svg") {
            throw GradleException("Root element in ${svgFile.name} must be <svg>, found <${root.tagName}>")
        }

        val viewBoxRaw = root.getAttribute("viewBox").trim()
        val viewBoxParts = viewBoxRaw.split(Regex("[\\s,]+")).filter { it.isNotEmpty() }
        if (viewBoxParts.size != 4) {
            throw GradleException("SVG ${svgFile.name} must specify 4-number viewBox, found '$viewBoxRaw'")
        }
        val vw = viewBoxParts[2]
        val vh = viewBoxParts[3]
        val widthPx = root.getAttribute("width").removeSuffix("dp").removeSuffix("px").trim().toIntOrNull()
            ?: vw.toDouble().toInt()
        val heightPx = root.getAttribute("height").removeSuffix("dp").removeSuffix("px").trim().toIntOrNull()
            ?: vh.toDouble().toInt()
        val monochrome = root.getAttribute("data-monochrome").equals("true", ignoreCase = true)
        val autoMirrored = root.getAttribute("data-auto-mirrored").equals("true", ignoreCase = true)

        val pathLines = mutableListOf<String>()

        fun checkSecurity(el: Element) {
            val tag = el.tagName.lowercase()
            if (tag == "script" || tag == "foreignobject") {
                throw GradleException("Forbidden <$tag> element in ${svgFile.name}")
            }
            val attrs = el.attributes
            for (i in 0 until attrs.length) {
                val attr = attrs.item(i)
                val attrName = attr.nodeName.lowercase()
                val attrVal = attr.nodeValue.lowercase()
                if (attrName.startsWith("on")) {
                    throw GradleException("Forbidden event handler '$attrName' in ${svgFile.name}")
                }
                if (attrVal.contains("javascript:") || attrVal.contains("data:text/html")) {
                    throw GradleException("Forbidden script URI in ${svgFile.name}")
                }
                if ((attrName == "href" || attrName == "xlink:href") &&
                    (attrVal.startsWith("http://") || attrVal.startsWith("https://"))
                ) {
                    throw GradleException("Forbidden external URL in ${svgFile.name}")
                }
            }
        }

        fun emitPath(pathData: String, el: Element) {
            val fillRaw = el.getAttribute("fill").trim()
            val strokeRaw = el.getAttribute("stroke").trim()
            val strokeWidthRaw = el.getAttribute("stroke-width").trim()
            val strokeCap = el.getAttribute("stroke-linecap").trim()
            val strokeJoin = el.getAttribute("stroke-linejoin").trim()

            val lines = mutableListOf<String>()
            lines += "    <path"
            if (!fillRaw.equals("none", ignoreCase = true)) {
                val effectiveFill = when {
                    monochrome -> "#FFFFFFFF"
                    fillRaw.isNotEmpty() -> normalizeAndroidColor(fillRaw)
                    else -> "#FF000000"
                }
                lines += "        android:fillColor=\"$effectiveFill\""
            }
            if (strokeRaw.isNotEmpty() && !strokeRaw.equals("none", ignoreCase = true)) {
                lines += "        android:strokeColor=\"${normalizeAndroidColor(strokeRaw)}\""
                if (strokeWidthRaw.isNotEmpty()) {
                    lines += "        android:strokeWidth=\"$strokeWidthRaw\""
                }
                if (strokeCap.isNotEmpty()) {
                    lines += "        android:strokeLineCap=\"$strokeCap\""
                }
                if (strokeJoin.isNotEmpty()) {
                    lines += "        android:strokeLineJoin=\"$strokeJoin\""
                }
            }
            lines += "        android:pathData=\"${escapeXmlAttr(pathData)}\" />"
            pathLines += lines.joinToString("\n")
        }

        fun walk(node: Node) {
            if (node !is Element) return
            checkSecurity(node)
            when (node.tagName.lowercase()) {
                "svg", "g" -> {
                    val children = node.childNodes
                    for (i in 0 until children.length) {
                        walk(children.item(i))
                    }
                }
                "path" -> {
                    val d = node.getAttribute("d").trim()
                    if (d.isEmpty()) throw GradleException("Empty path d in ${svgFile.name}")
                    emitPath(d, node)
                }
                "rect" -> {
                    val x = node.getAttribute("x").ifBlank { "0" }.toDouble()
                    val y = node.getAttribute("y").ifBlank { "0" }.toDouble()
                    val w = node.getAttribute("width").toDouble()
                    val h = node.getAttribute("height").toDouble()
                    val pathData = "M${fmtNum(x)},${fmtNum(y)} H${fmtNum(x + w)} V${fmtNum(y + h)} H${fmtNum(x)} Z"
                    emitPath(pathData, node)
                }
                "circle" -> {
                    val cx = node.getAttribute("cx").ifBlank { "0" }.toDouble()
                    val cy = node.getAttribute("cy").ifBlank { "0" }.toDouble()
                    val r = node.getAttribute("r").toDouble()
                    val pathData = "M${fmtNum(cx - r)},${fmtNum(cy)} " +
                        "a${fmtNum(r)},${fmtNum(r)} 0 1,0 ${fmtNum(2 * r)},0 " +
                        "a${fmtNum(r)},${fmtNum(r)} 0 1,0 ${fmtNum(-2 * r)},0"
                    emitPath(pathData, node)
                }
                "ellipse" -> {
                    val cx = node.getAttribute("cx").ifBlank { "0" }.toDouble()
                    val cy = node.getAttribute("cy").ifBlank { "0" }.toDouble()
                    val rx = node.getAttribute("rx").toDouble()
                    val ry = node.getAttribute("ry").toDouble()
                    val pathData = "M${fmtNum(cx - rx)},${fmtNum(cy)} " +
                        "a${fmtNum(rx)},${fmtNum(ry)} 0 1,0 ${fmtNum(2 * rx)},0 " +
                        "a${fmtNum(rx)},${fmtNum(ry)} 0 1,0 ${fmtNum(-2 * rx)},0"
                    emitPath(pathData, node)
                }
                "polygon", "polyline" -> {
                    val pts = node.getAttribute("points").trim().split(Regex("[\\s,]+")).filter { it.isNotEmpty() }
                    if (pts.size < 4 || pts.size % 2 != 0) {
                        throw GradleException("Invalid points in <${node.tagName}> of ${svgFile.name}")
                    }
                    val sb = StringBuilder("M${pts[0]},${pts[1]}")
                    var i = 2
                    while (i < pts.size) {
                        sb.append(" L${pts[i]},${pts[i + 1]}")
                        i += 2
                    }
                    if (node.tagName.equals("polygon", ignoreCase = true)) sb.append(" Z")
                    emitPath(sb.toString(), node)
                }
                else -> throw GradleException("Unsupported SVG element <${node.tagName}> in ${svgFile.name}")
            }
        }

        walk(root)
        if (pathLines.isEmpty()) {
            throw GradleException("SVG ${svgFile.name} contains zero vector paths")
        }

        val headerAttrs = mutableListOf(
            "xmlns:android=\"http://schemas.android.com/apk/res/android\"",
            "android:width=\"${widthPx}dp\"",
            "android:height=\"${heightPx}dp\"",
            "android:viewportWidth=\"$vw\"",
            "android:viewportHeight=\"$vh\"",
        )
        if (monochrome) {
            headerAttrs += "android:tint=\"?android:attr/colorControlNormal\""
        }
        if (autoMirrored) {
            headerAttrs += "android:autoMirrored=\"true\""
        }

        val xml = buildString {
            append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
            append("<vector\n")
            headerAttrs.forEachIndexed { idx, attr ->
                val tail = if (idx == headerAttrs.lastIndex) ">\n" else "\n"
                append("    ").append(attr).append(tail)
            }
            pathLines.forEach { line ->
                append(line).append('\n')
            }
            append("</vector>\n")
        }
        return Triple(widthPx, heightPx, xml)
    }

    private data class Tone(
        val offset: Double, val duration: Double, val startHz: Double, val endHz: Double,
        val startGain: Double, val endGain: Double = 0.002,
    )

    /**
     * Renders every GameCue as a short WAV file. The stomp follows the preserved KnC_26 recipe; the
     * other low cues carry an octave partial, because phone and watch speakers drop what is below 200 Hz.
     */
    private fun generateAudio(targetRoots: List<File>) {
        val recipe = SimpleJsonParser(legacySoundFile.get().asFile.readText()).parse() as Map<*, *>
        val frequency = recipe["frequencyHz"] as Map<*, *>
        val gain = recipe["gain"] as Map<*, *>
        fun Map<*, *>.number(key: String) = (this[key] as Number).toDouble()
        val cues = mapOf(
            "step" to listOf(Tone(0.0, 0.055, 420.0, 230.0, 0.12)),
            "push" to listOf(Tone(0.0, 0.12, 330.0, 165.0, 0.14), Tone(0.0, 0.11, 660.0, 330.0, 0.08)),
            "wall-break" to listOf(
                Tone(0.0, 0.04, 900.0, 300.0, 0.14),
                Tone(0.035, 0.11, 300.0, 110.0, 0.14),
                Tone(0.035, 0.09, 600.0, 220.0, 0.07),
            ),
            "crush" to listOf(Tone(0.0, 0.09, 523.0, 523.0, 0.15), Tone(0.06, 0.12, 784.0, 784.0, 0.13)),
            "blocked" to listOf(Tone(0.0, 0.07, 270.0, 160.0, 0.13), Tone(0.0, 0.06, 540.0, 320.0, 0.08)),
            "win" to listOf(
                Tone(0.0, 0.10, 523.0, 523.0, 0.15),
                Tone(0.08, 0.10, 659.0, 659.0, 0.15),
                Tone(0.16, 0.16, 1047.0, 1047.0, 0.13),
            ),
            "capture" to listOf(Tone(0.0, 0.13, 620.0, 400.0, 0.17), Tone(0.11, 0.16, 380.0, 160.0, 0.16)),
            "stomp" to List(recipe.number("repetitions").toInt()) { repetition ->
                Tone(
                    repetition * recipe.number("intervalSeconds"), recipe.number("durationSeconds"),
                    frequency.number("start"), frequency.number("end"), gain.number("start"), gain.number("end"),
                )
            },
        )
        val dirs = targetRoots.map { root -> root.resolve("knc-content/audio").apply { mkdirs() } }
        cues.forEach { (name, tones) ->
            val wav = renderWav(tones)
            dirs.forEach { it.resolve("$name.wav").writeBytes(wav) }
        }
    }

    private fun renderWav(tones: List<Tone>): ByteArray {
        val rate = 22050
        val samples = DoubleArray((tones.maxOf { it.offset + it.duration } * rate).toInt() + 1)
        for (tone in tones) {
            val start = (tone.offset * rate).toInt()
            val length = (tone.duration * rate).toInt()
            var phase = 0.0
            for (index in 0 until length) {
                val ratio = index.toDouble() / length
                val frequency = tone.startHz * (tone.endHz / tone.startHz).pow(ratio)
                val level = tone.startGain * (tone.endGain / tone.startGain).pow(ratio)
                val fade = minOf(1.0, index / (rate * 0.003), (length - index) / (rate * 0.004))
                samples[start + index] += sin(phase) * level * fade
                phase += 2 * PI * frequency / rate
            }
        }
        val size = samples.size * 2
        return ByteBuffer.allocate(44 + size).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray())
            putInt(36 + size)
            put("WAVEfmt ".toByteArray())
            putInt(16)
            putShort(1)
            putShort(1)
            putInt(rate)
            putInt(rate * 2)
            putShort(2)
            putShort(16)
            put("data".toByteArray())
            putInt(size)
            samples.forEach { putShort((it.coerceIn(-1.0, 1.0) * Short.MAX_VALUE).toInt().toShort()) }
        }.array()
    }

    private fun generateHelpMap(pkgDir: File) {
        val source = SimpleJsonParser(helpMapFile.get().asFile.readText(StandardCharsets.UTF_8)).parse() as Map<*, *>
        require(source["schemaVersion"] == 1L) { "Unsupported help map schema version" }
        fun literal(value: Any?): String =
            if (value is String) "\"${escapeKotlinString(value)}\"" else "null"

        val entries = (source["surfaces"] as List<*>).map { it as Map<*, *> }
        val ids = mutableSetOf<String>()
        val code = buildString {
            appendLine("package com.sza.knc.content")
            appendLine()
            appendLine("internal val helpMapEntries = mapOf(")
            for (row in entries) {
                val id = row["id"] as String
                require(ids.add(id)) { "Duplicate help surface: $id" }
                val anchors = (row["anchors"] as? List<*>).orEmpty().joinToString(", ", transform = ::literal)
                appendLine("    ${literal(id)} to HelpMapEntry(${literal(row["help"])}, ${literal(row["parent"])}, ${literal(row["anchor"])}, setOf($anchors)),")
                for (page in (row["pages"] as? List<*>).orEmpty()) {
                    val fields = page as Map<*, *>
                    val pageId = fields["id"] as String
                    require(ids.add(pageId)) { "Duplicate help surface: $pageId" }
                    appendLine("    ${literal(pageId)} to HelpMapEntry(null, ${literal(id)}, ${literal(fields["anchor"])}),")
                }
            }
            appendLine(")")
        }
        pkgDir.resolve("HelpMapData.kt").writeText(code, StandardCharsets.UTF_8)
    }

    @TaskAction
    fun generate() {
        val cVersion = contentVersion.get()
        val expectedHash = expectedManifestHash.get()

        val svgRoot = svgDir.get().asFile
        val modsRoot = modsDir.get().asFile
        val stringsJsonFile = stringsFile.get().asFile

        val nonSvg = svgRoot.listFiles()?.filter { it.isFile && !it.name.endsWith(".svg") }.orEmpty()
        if (nonSvg.isNotEmpty()) {
            throw GradleException("content/svg must contain only .svg files, found: ${nonSvg.map { it.name }}")
        }
        val nonJsonMods = modsRoot.listFiles()?.filter { it.isFile && !it.name.endsWith(".json") }.orEmpty()
        if (nonJsonMods.isNotEmpty()) {
            throw GradleException("content/mods must contain only data-only .json files, found: ${nonJsonMods.map { it.name }}")
        }

        val svgFiles = svgRoot.listFiles()?.filter { it.isFile && it.name.endsWith(".svg") }?.sortedBy { it.name }.orEmpty()
        val modFiles = modsRoot.listFiles()?.filter { it.isFile && it.name.endsWith(".json") }?.sortedBy { it.name }.orEmpty()
        if (svgFiles.isEmpty()) throw GradleException("No SVG files found in ${svgRoot.absolutePath}")
        if (modFiles.isEmpty()) throw GradleException("No mod JSON files found in ${modsRoot.absolutePath}")
        if (!stringsJsonFile.isFile) throw GradleException("Missing strings file: ${stringsJsonFile.absolutePath}")

        val canonicalEntries = mutableListOf<Pair<String, String>>()
        val legacyRoot = legacyAssetsDir.get().asFile
        val legacyFiles = legacyRoot.walkTopDown().filter { it.isFile }.map { file ->
            "knc26/assets/" + file.relativeTo(legacyRoot).invariantSeparatorsPath to file
        }.toList() + listOf(
            "knc26/visual-modes.json" to legacyModesFile.get().asFile,
            "knc26/stomp-sound.json" to legacySoundFile.get().asFile,
        )
        legacyFiles.forEach { (rel, file) -> canonicalEntries += rel to sha256Hex(file.readBytes()) }

        data class ParsedSvg(
            val id: String,
            val relPath: String,
            val normalizedText: String,
            val sha256: String,
            val width: Int,
            val height: Int,
            val monochrome: Boolean,
            val autoMirrored: Boolean,
            val vectorXml: String,
        )

        val parsedSvgs = svgFiles.map { file ->
            val id = file.nameWithoutExtension
            val normText = normalizeLf(file.readText(StandardCharsets.UTF_8))
            val sha = sha256Hex(normText.toByteArray(StandardCharsets.UTF_8))
            val rel = "svg/${file.name}"
            canonicalEntries += rel to sha
            val (w, h, vectorXml) = convertSvgToVectorDrawable(file, normText)
            val mono = Regex("data-monochrome=\"true\"", RegexOption.IGNORE_CASE).containsMatchIn(normText)
            val autoMir = Regex("data-auto-mirrored=\"true\"", RegexOption.IGNORE_CASE).containsMatchIn(normText)
            ParsedSvg(id, rel, normText, sha, w, h, mono, autoMir, vectorXml)
        }
        val svgById = parsedSvgs.associateBy { it.id }

        val stringsNorm = normalizeLf(stringsJsonFile.readText(StandardCharsets.UTF_8))
        val stringsSha = sha256Hex(stringsNorm.toByteArray(StandardCharsets.UTF_8))
        canonicalEntries += "strings/strings.json" to stringsSha

        @Suppress("UNCHECKED_CAST")
        val stringsRoot = SimpleJsonParser(stringsNorm).parse() as? Map<String, Any?>
            ?: throw GradleException("content/strings/strings.json root must be an object")
        val schemaVer = (stringsRoot["schemaVersion"] as? Number)?.toInt()
            ?: throw GradleException("strings.json missing integer schemaVersion")
        if (schemaVer != 1) throw GradleException("Unsupported strings.json schemaVersion $schemaVer")
        val defaultLocale = stringsRoot["defaultLocale"] as? String
            ?: throw GradleException("strings.json missing defaultLocale")
        @Suppress("UNCHECKED_CAST")
        val localeListRaw = stringsRoot["locales"] as? List<Map<String, Any?>>
            ?: throw GradleException("strings.json missing locales array")
        data class LocaleEntry(val code: String, val ogLocale: String, val androidQualifier: String)
        val locales = localeListRaw.map { obj ->
            LocaleEntry(
                code = obj["code"] as? String ?: throw GradleException("Locale missing code"),
                ogLocale = obj["ogLocale"] as? String ?: throw GradleException("Locale missing ogLocale"),
                androidQualifier = obj["androidQualifier"] as? String
                    ?: throw GradleException("Locale missing androidQualifier"),
            )
        }
        val requiredCoreLocales = setOf("en", "ru", "uk")
        val localeCodes = locales.map { it.code }.toSet()
        if (!localeCodes.containsAll(requiredCoreLocales)) {
            throw GradleException("strings.json missing required locales from $requiredCoreLocales")
        }
        if (defaultLocale !in localeCodes) {
            throw GradleException("defaultLocale '$defaultLocale' not declared in locales")
        }

        @Suppress("UNCHECKED_CAST")
        val stringsObj = stringsRoot["strings"] as? Map<String, Map<String, Any?>>
            ?: throw GradleException("strings.json missing strings object")
        val sortedStringKeys = stringsObj.keys.sorted()
        val placeholderRegex = Regex("%\\d+\\$[sd]")
        val parsedStrings = linkedMapOf<String, Map<String, String>>()

        for (key in sortedStringKeys) {
            val perLocale = stringsObj[key]
                ?: throw GradleException("String key '$key' must map to a locale object")
            val resolvedMap = linkedMapOf<String, String>()
            for (loc in locales) {
                val raw = perLocale[loc.code] as? String
                if (raw.isNullOrBlank()) {
                    throw GradleException("String '$key' missing or blank for locale '${loc.code}'")
                }
                resolvedMap[loc.code] = raw
            }
            val basePlaceholders = placeholderRegex.findAll(resolvedMap[defaultLocale]!!).map { it.value }.sorted().toList()
            for (loc in locales) {
                val locPlaceholders = placeholderRegex.findAll(resolvedMap[loc.code]!!).map { it.value }.sorted().toList()
                if (locPlaceholders != basePlaceholders) {
                    throw GradleException(
                        "Placeholder mismatch for string '$key' locale '${loc.code}': expected $basePlaceholders, got $locPlaceholders"
                    )
                }
            }
            parsedStrings[key] = resolvedMap
        }

        val allowedTopKeys = setOf(
            "schemaVersion", "id", "kind", "official", "affectsRules",
            "gameMode", "nameKey", "descriptionKey", "theme", "assets", "helpStringKeys", "provenance"
        )
        val forbiddenKeys = setOf(
            "code", "script", "eval", "command", "exec", "wasm",
            "js", "kotlin", "class", "jar", "dex", "plugin", "hook", "handler"
        )
        val forbiddenTokens = listOf("<script", "javascript:", "data:text/html")
        val forbiddenSuffixes = listOf(
            ".kt", ".java", ".js", ".mjs", ".cjs", ".wasm", ".jar", ".dex",
            ".class", ".exe", ".dll", ".so", ".ps1", ".sh", ".bat", ".cmd"
        )

        fun scanModNode(node: Any?, fileName: String) {
            when (node) {
                is Map<*, *> -> {
                    for ((k, v) in node) {
                        val keyStr = k.toString()
                        if (keyStr.lowercase() in forbiddenKeys) {
                            throw GradleException("Forbidden code/script key '$keyStr' in mod $fileName")
                        }
                        scanModNode(v, fileName)
                    }
                }
                is Iterable<*> -> node.forEach { scanModNode(it, fileName) }
                is String -> {
                    val low = node.lowercase()
                    forbiddenTokens.forEach { tok ->
                        if (low.contains(tok)) throw GradleException("Forbidden token '$tok' in mod $fileName")
                    }
                    forbiddenSuffixes.forEach { suf ->
                        if (low.endsWith(suf)) throw GradleException("Forbidden executable reference '$node' in mod $fileName")
                    }
                }
            }
        }

        data class ParsedMod(
            val fileName: String,
            val relPath: String,
            val normText: String,
            val sha256: String,
            val schemaVersion: Int,
            val id: String,
            val kind: String,
            val official: Boolean,
            val affectsRules: Boolean,
            val gameMode: String,
            val nameKey: String,
            val descriptionKey: String,
            val floorColor: String,
            val wallColor: String,
            val exitColor: String,
            val playerColor: String,
            val kryvavitsaColor: String,
            val shadowColor: String,
            val stompAnimation: Boolean,
            val filledActors: Boolean,
            val steppedMove: Boolean,
            val assetPlayer: String?,
            val assetKryvavitsa: String?,
            val assetShadow: String?,
            val assetExit: String?,
            val assetWall: String?,
            val legendPlayer: String,
            val legendKryvavitsa: String,
            val legendShadow: String,
            val legendExit: String,
            val legendWall: String,
            val helpIntro: String,
            val helpRules: String,
            val helpLegendPlayer: String,
            val helpLegendKryvavitsa: String,
            val helpLegendShadow: String,
            val helpLegendExit: String,
            val helpLegendWall: String,
            val provSource: String,
            val provLicense: String,
            val provNotes: String,
        )

        val parsedMods = modFiles.map { file ->
            val normText = normalizeLf(file.readText(StandardCharsets.UTF_8))
            val sha = sha256Hex(normText.toByteArray(StandardCharsets.UTF_8))
            val rel = "mods/${file.name}"
            canonicalEntries += rel to sha

            @Suppress("UNCHECKED_CAST")
            val obj = SimpleJsonParser(normText).parse() as? Map<String, Any?>
                ?: throw GradleException("Mod ${file.name} must be a JSON object")
            val extraKeys = obj.keys - allowedTopKeys
            if (extraKeys.isNotEmpty()) {
                throw GradleException("Unsupported top-level keys $extraKeys in mod ${file.name}")
            }
            scanModNode(obj, file.name)

            val mSchema = (obj["schemaVersion"] as? Number)?.toInt()
                ?: throw GradleException("Mod ${file.name} missing schemaVersion")
            if (mSchema != 1) throw GradleException("Mod ${file.name} unsupported schemaVersion $mSchema")
            val id = obj["id"] as? String ?: throw GradleException("Mod ${file.name} missing id")
            if (id != file.nameWithoutExtension) {
                throw GradleException("Mod ${file.name} id '$id' must match filename")
            }
            val kind = obj["kind"] as? String ?: throw GradleException("Mod ${file.name} missing kind")
            val official = obj["official"] as? Boolean ?: throw GradleException("Mod ${file.name} missing official")
            val affectsRules = obj["affectsRules"] as? Boolean
                ?: throw GradleException("Mod ${file.name} missing affectsRules")
            val gameMode = obj["gameMode"] as? String ?: throw GradleException("Mod ${file.name} missing gameMode")
            val nameKey = obj["nameKey"] as? String ?: throw GradleException("Mod ${file.name} missing nameKey")
            val descriptionKey = obj["descriptionKey"] as? String
                ?: throw GradleException("Mod ${file.name} missing descriptionKey")

            @Suppress("UNCHECKED_CAST")
            val theme = obj["theme"] as? Map<String, Any?> ?: throw GradleException("Mod ${file.name} missing theme")
            @Suppress("UNCHECKED_CAST")
            val assets = obj["assets"] as? Map<String, Any?> ?: throw GradleException("Mod ${file.name} missing assets")
            @Suppress("UNCHECKED_CAST")
            val helpKeys = obj["helpStringKeys"] as? Map<String, Any?>
                ?: throw GradleException("Mod ${file.name} missing helpStringKeys")
            @Suppress("UNCHECKED_CAST")
            val prov = obj["provenance"] as? Map<String, Any?>
                ?: throw GradleException("Mod ${file.name} missing provenance")

            fun reqStr(m: Map<String, Any?>, k: String): String =
                m[k] as? String ?: throw GradleException("Mod ${file.name} missing string '$k'")
            fun optStr(m: Map<String, Any?>, k: String): String? = m[k] as? String
            fun reqBool(m: Map<String, Any?>, k: String): Boolean =
                m[k] as? Boolean ?: throw GradleException("Mod ${file.name} missing boolean '$k'")

            val parsed = ParsedMod(
                fileName = file.name,
                relPath = rel,
                normText = normText,
                sha256 = sha,
                schemaVersion = mSchema,
                id = id,
                kind = kind,
                official = official,
                affectsRules = affectsRules,
                gameMode = gameMode,
                nameKey = nameKey,
                descriptionKey = descriptionKey,
                floorColor = reqStr(theme, "floorColor"),
                wallColor = reqStr(theme, "wallColor"),
                exitColor = reqStr(theme, "exitColor"),
                playerColor = reqStr(theme, "playerColor"),
                kryvavitsaColor = reqStr(theme, "kryvavitsaColor"),
                shadowColor = reqStr(theme, "shadowColor"),
                stompAnimation = reqBool(theme, "stompAnimation"),
                filledActors = reqBool(theme, "filledActors"),
                steppedMove = reqBool(theme, "steppedMove"),
                assetPlayer = optStr(assets, "player"),
                assetKryvavitsa = optStr(assets, "kryvavitsa"),
                assetShadow = optStr(assets, "shadow"),
                assetExit = optStr(assets, "exit"),
                assetWall = optStr(assets, "wall"),
                legendPlayer = reqStr(assets, "legendPlayer"),
                legendKryvavitsa = reqStr(assets, "legendKryvavitsa"),
                legendShadow = reqStr(assets, "legendShadow"),
                legendExit = reqStr(assets, "legendExit"),
                legendWall = reqStr(assets, "legendWall"),
                helpIntro = reqStr(helpKeys, "intro"),
                helpRules = reqStr(helpKeys, "rules"),
                helpLegendPlayer = reqStr(helpKeys, "legendPlayer"),
                helpLegendKryvavitsa = reqStr(helpKeys, "legendKryvavitsa"),
                helpLegendShadow = reqStr(helpKeys, "legendShadow"),
                helpLegendExit = reqStr(helpKeys, "legendExit"),
                helpLegendWall = reqStr(helpKeys, "legendWall"),
                provSource = reqStr(prov, "source"),
                provLicense = reqStr(prov, "license"),
                provNotes = reqStr(prov, "notes"),
            )

            listOfNotNull(
                parsed.assetPlayer, parsed.assetKryvavitsa, parsed.assetShadow,
                parsed.assetExit, parsed.assetWall,
                parsed.legendPlayer, parsed.legendKryvavitsa, parsed.legendShadow,
                parsed.legendExit, parsed.legendWall
            ).forEach { refId ->
                if (refId !in svgById) {
                    throw GradleException("Mod ${file.name} references missing SVG asset '$refId'")
                }
            }
            listOf(
                parsed.nameKey, parsed.descriptionKey,
                parsed.helpIntro, parsed.helpRules,
                parsed.helpLegendPlayer, parsed.helpLegendKryvavitsa,
                parsed.helpLegendShadow, parsed.helpLegendExit, parsed.helpLegendWall
            ).forEach { keyRef ->
                if (keyRef !in parsedStrings) {
                    throw GradleException("Mod ${file.name} references missing string key '$keyRef'")
                }
            }
            parsed
        }

        val sortedEntries = canonicalEntries.sortedBy { it.first }
        val preimage = buildString {
            append("knc-content-manifest/1\n")
            append("contentVersion=").append(cVersion).append('\n')
            sortedEntries.forEach { (rel, sha) ->
                append(rel).append(' ').append(sha).append('\n')
            }
        }
        val computedManifestHash = sha256Hex(preimage.toByteArray(StandardCharsets.UTF_8))
        if (computedManifestHash != expectedHash) {
            throw GradleException(
                "Content manifest hash mismatch: content/content-version.properties has '$expectedHash', " +
                    "but canonical content hashes to '$computedManifestHash'. Run check-content-pipeline.ps1 -UpdateHash."
            )
        }

        val ruleAffectingMods = parsedMods.filter { it.affectsRules }.sortedBy { it.relPath }
        val rulesPreimage = buildString {
            append("knc-rules-content/1\n")
            append("contentVersion=").append(cVersion).append('\n')
            if (ruleAffectingMods.isEmpty()) {
                append("rulesMods=none\n")
            } else {
                ruleAffectingMods.forEach { mod ->
                    append(mod.relPath).append(' ').append(mod.sha256).append('\n')
                }
            }
        }
        val computedRulesContentHash = sha256Hex(rulesPreimage.toByteArray(StandardCharsets.UTF_8))

        fun prepareDir(dir: File): File {
            if (dir.exists()) {
                dir.listFiles()?.forEach { it.deleteRecursively() }
            }
            dir.mkdirs()
            return dir
        }

        val ktRoot = prepareDir(kotlinCommonDir.get().asFile)
        val aResRoot = prepareDir(androidResDir.get().asFile)
        val historicalDrawables = aResRoot.resolve("drawable-nodpi").apply { mkdirs() }
        val historicalPieces = Regex("knc26/assets/(original-1999|windows-2003)/(monster|kryvavitsa|shadow(?:-[1-5])?|exit|wall)\\.(png|gif)")
        legacyFiles.filter { (path, _) -> historicalPieces.matches(path) }.forEach { (path, file) ->
            val name = path.removePrefix("knc26/assets/").substringBeforeLast('.').replace('/', '_').replace('-', '_')
            val output = historicalDrawables.resolve("knc_$name.png")
            if (file.extension == "png") {
                file.copyTo(output)
            } else {
                val frame = javax.imageio.ImageIO.read(file) ?: throw GradleException("Cannot decode $path")
                check(javax.imageio.ImageIO.write(frame, "png", output)) { "Cannot encode $path" }
            }
        }
        val aAssetsRoot = prepareDir(androidAssetsDir.get().asFile)
        val jvmResRoot = prepareDir(jvmResourcesDir.get().asFile)
        val jsResRoot = prepareDir(jsResourcesDir.get().asFile)
        generateAudio(listOf(aAssetsRoot, jvmResRoot, jsResRoot))

        val pkgDir = ktRoot.resolve("com/sza/knc/content").apply { mkdirs() }
        generateHelpMap(pkgDir)
        pkgDir.resolve("ContentBuildInfo.kt").writeText(
            """
            package com.sza.knc.content

            object ContentBuildInfo {
                const val CONTENT_VERSION: Int = $cVersion
                const val CONTENT_MANIFEST_HASH: String = "$computedManifestHash"
                const val RULES_CONTENT_HASH: String = "$computedRulesContentHash"
            }
            """.trimIndent() + "\n",
            StandardCharsets.UTF_8
        )

        val catalogKt = buildString {
            append("package com.sza.knc.content\n\n")
            append("object ContentCatalog {\n")
            append("    const val DEFAULT_LOCALE: String = \"${escapeKotlinString(defaultLocale)}\"\n\n")
            append("    val LOCALES: List<ContentLocaleDescriptor> = listOf(\n")
            locales.forEach { loc ->
                append("        ContentLocaleDescriptor(\"${escapeKotlinString(loc.code)}\", \"${escapeKotlinString(loc.ogLocale)}\", \"${escapeKotlinString(loc.androidQualifier)}\"),\n")
            }
            append("    )\n\n")
            append("    val ASSETS: List<ContentAssetDescriptor> = listOf(\n")
            parsedSvgs.forEach { svg ->
                append("        ContentAssetDescriptor(\"${escapeKotlinString(svg.id)}\", \"${escapeKotlinString(svg.relPath)}\", ${svg.width}, ${svg.height}, ${svg.monochrome}, ${svg.autoMirrored}, \"${svg.sha256}\"),\n")
            }
            append("    )\n\n")
            append("    private val assetsById: Map<String, ContentAssetDescriptor> = ASSETS.associateBy { it.id }\n\n")
            append("    fun assetById(id: String): ContentAssetDescriptor? = assetsById[id]\n\n")
            append("    fun snapshot(): ContentManifestSnapshot = ContentManifestSnapshot(\n")
            append("        contentVersion = ContentBuildInfo.CONTENT_VERSION,\n")
            append("        manifestHash = ContentBuildInfo.CONTENT_MANIFEST_HASH,\n")
            append("        rulesContentHash = ContentBuildInfo.RULES_CONTENT_HASH,\n")
            append("        defaultLocale = DEFAULT_LOCALE,\n")
            append("        locales = LOCALES,\n")
            append("        assets = ASSETS,\n")
            append("        mods = ContentMods.ALL,\n")
            append("        stringKeys = ContentStrings.KEYS,\n")
            append("    )\n")
            append("}\n")
        }
        pkgDir.resolve("ContentCatalog.kt").writeText(catalogKt, StandardCharsets.UTF_8)

        val stringsKt = buildString {
            append("package com.sza.knc.content\n\n")
            append("object ContentStrings {\n")
            append("    val KEYS: Set<String> = setOf(\n")
            sortedStringKeys.forEach { key ->
                append("        \"${escapeKotlinString(key)}\",\n")
            }
            append("    )\n\n")
            locales.forEach { loc ->
                val fnName = "locale_${loc.code.replace(Regex("[^a-zA-Z0-9]"), "_")}"
                append("    private fun $fnName(): Map<String, String> = mapOf(\n")
                sortedStringKeys.forEach { key ->
                    val text = parsedStrings[key]!![loc.code]!!
                    append("        \"${escapeKotlinString(key)}\" to \"${escapeKotlinString(text)}\",\n")
                }
                append("    )\n\n")
            }
            append("    private val byLocale: Map<String, Map<String, String>> = mapOf(\n")
            locales.forEach { loc ->
                val fnName = "locale_${loc.code.replace(Regex("[^a-zA-Z0-9]"), "_")}"
                append("        \"${escapeKotlinString(loc.code)}\" to $fnName(),\n")
            }
            append("    )\n\n")
            append("    fun allForLocale(locale: String = ContentCatalog.DEFAULT_LOCALE): Map<String, String> =\n")
            append("        byLocale[locale.lowercase()] ?: byLocale.getValue(ContentCatalog.DEFAULT_LOCALE)\n\n")
            append("    fun get(key: String, locale: String = ContentCatalog.DEFAULT_LOCALE): String? =\n")
            append("        byLocale[locale.lowercase()]?.get(key) ?: byLocale[ContentCatalog.DEFAULT_LOCALE]?.get(key)\n\n")
            append("    fun getOrKey(key: String, locale: String = ContentCatalog.DEFAULT_LOCALE): String =\n")
            append("        get(key, locale) ?: key\n\n")
            append("    fun format(key: String, locale: String = ContentCatalog.DEFAULT_LOCALE, vararg args: Any): String =\n")
            append("        ContentStringFormatter.format(getOrKey(key, locale), *args)\n")
            append("}\n")
        }
        pkgDir.resolve("ContentStrings.kt").writeText(stringsKt, StandardCharsets.UTF_8)

        val modsKt = buildString {
            append("package com.sza.knc.content\n\n")
            append("object ContentMods {\n")
            append("    val ALL: List<ContentModDescriptor> = listOf(\n")
            parsedMods.forEach { m ->
                fun nullableKt(v: String?): String = if (v == null) "null" else "\"${escapeKotlinString(v)}\""
                append("        ContentModDescriptor(\n")
                append("            schemaVersion = ${m.schemaVersion},\n")
                append("            id = \"${escapeKotlinString(m.id)}\",\n")
                append("            kind = \"${escapeKotlinString(m.kind)}\",\n")
                append("            official = ${m.official},\n")
                append("            affectsRules = ${m.affectsRules},\n")
                append("            gameMode = \"${escapeKotlinString(m.gameMode)}\",\n")
                append("            nameKey = \"${escapeKotlinString(m.nameKey)}\",\n")
                append("            descriptionKey = \"${escapeKotlinString(m.descriptionKey)}\",\n")
                append("            sha256 = \"${m.sha256}\",\n")
                append("            theme = ContentModTheme(\n")
                append("                floorColor = \"${escapeKotlinString(m.floorColor)}\",\n")
                append("                wallColor = \"${escapeKotlinString(m.wallColor)}\",\n")
                append("                exitColor = \"${escapeKotlinString(m.exitColor)}\",\n")
                append("                playerColor = \"${escapeKotlinString(m.playerColor)}\",\n")
                append("                kryvavitsaColor = \"${escapeKotlinString(m.kryvavitsaColor)}\",\n")
                append("                shadowColor = \"${escapeKotlinString(m.shadowColor)}\",\n")
                append("                stompAnimation = ${m.stompAnimation},\n")
                append("                filledActors = ${m.filledActors},\n")
                append("                steppedMove = ${m.steppedMove},\n")
                append("            ),\n")
                append("            assets = ContentModAssets(\n")
                append("                player = ${nullableKt(m.assetPlayer)},\n")
                append("                kryvavitsa = ${nullableKt(m.assetKryvavitsa)},\n")
                append("                shadow = ${nullableKt(m.assetShadow)},\n")
                append("                exit = ${nullableKt(m.assetExit)},\n")
                append("                wall = ${nullableKt(m.assetWall)},\n")
                append("                legendPlayer = \"${escapeKotlinString(m.legendPlayer)}\",\n")
                append("                legendKryvavitsa = \"${escapeKotlinString(m.legendKryvavitsa)}\",\n")
                append("                legendShadow = \"${escapeKotlinString(m.legendShadow)}\",\n")
                append("                legendExit = \"${escapeKotlinString(m.legendExit)}\",\n")
                append("                legendWall = \"${escapeKotlinString(m.legendWall)}\",\n")
                append("            ),\n")
                append("            helpStringKeys = ContentModHelpKeys(\n")
                append("                intro = \"${escapeKotlinString(m.helpIntro)}\",\n")
                append("                rules = \"${escapeKotlinString(m.helpRules)}\",\n")
                append("                legendPlayer = \"${escapeKotlinString(m.helpLegendPlayer)}\",\n")
                append("                legendKryvavitsa = \"${escapeKotlinString(m.helpLegendKryvavitsa)}\",\n")
                append("                legendShadow = \"${escapeKotlinString(m.helpLegendShadow)}\",\n")
                append("                legendExit = \"${escapeKotlinString(m.helpLegendExit)}\",\n")
                append("                legendWall = \"${escapeKotlinString(m.helpLegendWall)}\",\n")
                append("            ),\n")
                append("            provenance = ContentModProvenance(\n")
                append("                source = \"${escapeKotlinString(m.provSource)}\",\n")
                append("                license = \"${escapeKotlinString(m.provLicense)}\",\n")
                append("                notes = \"${escapeKotlinString(m.provNotes)}\",\n")
                append("            ),\n")
                append("        ),\n")
            }
            append("    )\n\n")
            append("    private val byIdMap: Map<String, ContentModDescriptor> = ALL.associateBy { it.id }\n")
            append("    private val byGameModeMap: Map<String, ContentModDescriptor> = ALL.associateBy { it.gameMode }\n\n")
            append("    fun byId(id: String): ContentModDescriptor? = byIdMap[id]\n\n")
            append("    fun byGameMode(gameMode: String): ContentModDescriptor? = byGameModeMap[gameMode]\n")
            append("}\n")
        }
        pkgDir.resolve("ContentMods.kt").writeText(modsKt, StandardCharsets.UTF_8)

        val drawableOut = aResRoot.resolve("drawable").apply { mkdirs() }
        parsedSvgs.forEach { svg ->
            drawableOut.resolve("${svg.id}.xml").writeText(svg.vectorXml, StandardCharsets.UTF_8)
        }
        locales.forEach { loc ->
            val valuesDirName = if (loc.androidQualifier.isBlank()) "values" else "values-${loc.androidQualifier}"
            val valuesDir = aResRoot.resolve(valuesDirName).apply { mkdirs() }
            val xml = buildString {
                append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
                append("<resources>\n")
                sortedStringKeys.forEach { key ->
                    val rawVal = parsedStrings[key]!![loc.code]!!
                    append("    <string name=\"$key\">${escapeAndroidXmlString(rawVal)}</string>\n")
                }
                append("</resources>\n")
            }
            valuesDir.resolve("strings_knc_content.xml").writeText(xml, StandardCharsets.UTF_8)
        }

        val manifestObj = linkedMapOf(
            "schema" to "knc-content-manifest/1",
            "contentVersion" to cVersion,
            "manifestHash" to computedManifestHash,
            "rulesContentHash" to computedRulesContentHash,
            "defaultLocale" to defaultLocale,
            "locales" to locales.map {
                linkedMapOf("code" to it.code, "ogLocale" to it.ogLocale, "androidQualifier" to it.androidQualifier)
            },
            "assets" to parsedSvgs.map {
                linkedMapOf(
                    "id" to it.id,
                    "path" to it.relPath,
                    "width" to it.width,
                    "height" to it.height,
                    "monochrome" to it.monochrome,
                    "autoMirrored" to it.autoMirrored,
                    "sha256" to it.sha256,
                )
            },
            "mods" to parsedMods.map {
                linkedMapOf(
                    "id" to it.id,
                    "path" to it.relPath,
                    "gameMode" to it.gameMode,
                    "official" to it.official,
                    "affectsRules" to it.affectsRules,
                    "sha256" to it.sha256,
                )
            },
            "stringCount" to sortedStringKeys.size,
            "files" to sortedEntries.map { (rel, sha) ->
                linkedMapOf("path" to rel, "sha256" to sha)
            },
        )
        val manifestJson = toJsonString(manifestObj) + "\n"

        listOf(aAssetsRoot, jvmResRoot, jsResRoot).forEach { targetRoot ->
            legacyFiles.forEach { (rel, file) ->
                val output = targetRoot.resolve("knc-content/$rel")
                output.parentFile.mkdirs()
                file.copyTo(output, overwrite = true)
            }
        }
        val aKncDir = aAssetsRoot.resolve("knc-content").apply { mkdirs() }
        aKncDir.resolve("manifest.json").writeText(manifestJson, StandardCharsets.UTF_8)
        val aModsDir = aKncDir.resolve("mods").apply { mkdirs() }
        parsedMods.forEach { mod ->
            aModsDir.resolve(mod.fileName).writeText(mod.normText, StandardCharsets.UTF_8)
        }

        listOf(jvmResRoot, jsResRoot).forEach { targetRoot ->
            val kncDir = targetRoot.resolve("knc-content").apply { mkdirs() }
            kncDir.resolve("manifest.json").writeText(manifestJson, StandardCharsets.UTF_8)

            val outSvg = kncDir.resolve("svg").apply { mkdirs() }
            parsedSvgs.forEach { svg ->
                outSvg.resolve("${svg.id}.svg").writeText(svg.normalizedText, StandardCharsets.UTF_8)
            }

            val outStrings = kncDir.resolve("strings").apply { mkdirs() }
            locales.forEach { loc ->
                val locMap = linkedMapOf<String, String>()
                sortedStringKeys.forEach { key ->
                    locMap[key] = parsedStrings[key]!![loc.code]!!
                }
                val locObj = linkedMapOf(
                    "locale" to loc.code,
                    "ogLocale" to loc.ogLocale,
                    "contentVersion" to cVersion,
                    "strings" to locMap,
                )
                outStrings.resolve("${loc.code}.json").writeText(toJsonString(locObj) + "\n", StandardCharsets.UTF_8)
            }

            val outMods = kncDir.resolve("mods").apply { mkdirs() }
            parsedMods.forEach { mod ->
                outMods.resolve(mod.fileName).writeText(mod.normText, StandardCharsets.UTF_8)
            }
        }
    }
}

val generateCanonicalContent = tasks.register<GenerateCanonicalContentTask>("generateCanonicalContent") {
    contentVersion.set(declaredContentVersion)
    expectedManifestHash.set(declaredManifestHash)
    stringsFile.set(layout.projectDirectory.file("strings/strings.json"))
    helpMapFile.set(rootProject.layout.projectDirectory.file("assets/help/help-map.json"))
    svgDir.set(layout.projectDirectory.dir("svg"))
    modsDir.set(layout.projectDirectory.dir("mods"))
    legacyAssetsDir.set(layout.projectDirectory.dir("knc26/public/assets"))
    legacyModesFile.set(layout.projectDirectory.file("knc26/visual-modes.json"))
    legacySoundFile.set(layout.projectDirectory.file("knc26/stomp-sound.json"))
    kotlinCommonDir.set(layout.buildDirectory.dir("generated/kncContent/commonMain/kotlin"))
    androidResDir.convention(layout.buildDirectory.dir("generated/kncContent/android/res"))
    androidAssetsDir.convention(layout.buildDirectory.dir("generated/kncContent/android/assets"))
    jvmResourcesDir.set(layout.buildDirectory.dir("generated/kncContent/jvm/resources"))
    jsResourcesDir.set(layout.buildDirectory.dir("generated/kncContent/js/resources"))
}

val kncWebContentResources by configurations.creating {
    isCanBeConsumed = true
    isCanBeResolved = false
}

artifacts {
    add("kncWebContentResources", generateCanonicalContent.flatMap { it.jsResourcesDir }) {
        builtBy(generateCanonicalContent)
    }
}

kotlin {
    android {
        namespace = "com.sza.knc.content"
        compileSdk = libs.versions.compileSdk.get().toInt()
        minSdk = libs.versions.minSdkAndroid.get().toInt()
        withHostTest {}
        androidResources {
            enable = true
        }

        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    jvm {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    js {
        browser()
    }

    sourceSets {
        commonMain {
            kotlin.srcDir(generateCanonicalContent.flatMap { it.kotlinCommonDir })
        }
        jvmMain {
            resources.srcDir(generateCanonicalContent.flatMap { it.jvmResourcesDir })
        }
        jsMain {
            resources.srcDir(generateCanonicalContent.flatMap { it.jsResourcesDir })
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}

extensions.configure<com.android.build.api.variant.KotlinMultiplatformAndroidComponentsExtension> {
    onVariants { variant ->
        variant.sources.res?.addGeneratedSourceDirectory(
            generateCanonicalContent,
            GenerateCanonicalContentTask::androidResDir
        )
        variant.sources.assets?.addGeneratedSourceDirectory(
            generateCanonicalContent,
            GenerateCanonicalContentTask::androidAssetsDir
        )
    }
}
