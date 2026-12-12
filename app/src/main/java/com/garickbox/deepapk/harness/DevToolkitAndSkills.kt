package com.garickbox.deepapk.harness

import com.garickbox.deepapk.PromptPreset
import org.json.JSONArray
import org.json.JSONObject

object DevToolkitAndSkills {
    fun evalMath(expr: String): String {
        return try {
            val res = ExprParser(expr).parse()
            if (res % 1.0 == 0.0) res.toLong().toString() else "%.6f".format(res).trimEnd('0').trimEnd('.')
        } catch (e: Exception) {
            "Ошибка вычисления: ${e.message ?: "invalid"}"
        }
    }

    fun formatJson(raw: String): String {
        val t = raw.trim()
        return try {
            when {
                t.startsWith("{") -> JSONObject(t).toString(2)
                t.startsWith("[") -> JSONArray(t).toString(2)
                else -> "Не JSON-объект/массив"
            }
        } catch (e: Exception) {
            "JSON ошибка: ${e.message}"
        }
    }

    fun testRegex(pattern: String, text: String): String {
        return try {
            val rx = Regex(pattern)
            val matches = rx.findAll(text).mapIndexed { i, m -> "#${i + 1}: ${m.value}" }.take(20).toList()
            if (matches.isEmpty()) "Совпадений нет" else matches.joinToString("\n")
        } catch (e: Exception) {
            "Regex ошибка: ${e.message}"
        }
    }

    fun importExternalSkillMarkdown(rawText: String, fileName: String): PromptPreset? {
        val trimmed = rawText.trim()
        if (trimmed.isBlank()) return null
        var title = fileName.substringBeforeLast('.').ifBlank { "Imported Skill" }
        var body = trimmed
        if (trimmed.startsWith("---")) {
            val endFm = trimmed.indexOf("\n---", 3)
            if (endFm > 3) {
                val fm = trimmed.substring(3, endFm)
                Regex("""^name:\s*["']?(.+?)["']?$""", RegexOption.MULTILINE).find(fm)
                    ?.groupValues?.get(1)?.trim()?.takeIf { it.isNotBlank() }?.let { title = it }
                body = trimmed.substring(endFm + 4).trim()
            }
        }
        val slug = title.lowercase().replace(Regex("[^a-z0-9_]+"), "_").trim('_')
            .ifBlank { "ext_${System.currentTimeMillis()}" }
        return PromptPreset(
            id = slug,
            name = title.take(36),
            emoji = "🧩",
            prompt = body.take(12_000),
            isBuiltIn = false
        )
    }

    private class ExprParser(private val s: String) {
        private var pos = -1
        private var ch = 0
        private fun nextChar() { ch = if (++pos < s.length) s[pos].code else -1 }
        private fun eat(charToEat: Int): Boolean {
            while (ch == ' '.code) nextChar()
            if (ch == charToEat) { nextChar(); return true }
            return false
        }
        fun parse(): Double {
            nextChar()
            val x = parseExpr()
            if (pos < s.length) throw IllegalArgumentException("Unexpected '${ch.toChar()}'")
            return x
        }
        private fun parseExpr(): Double {
            var x = parseTerm()
            while (true) {
                x = when {
                    eat('+'.code) -> x + parseTerm()
                    eat('-'.code) -> x - parseTerm()
                    else -> return x
                }
            }
        }
        private fun parseTerm(): Double {
            var x = parseFactor()
            while (true) {
                x = when {
                    eat('*'.code) -> x * parseFactor()
                    eat('/'.code) -> x / parseFactor()
                    eat('%'.code) -> x % parseFactor()
                    else -> return x
                }
            }
        }
        private fun parseFactor(): Double {
            if (eat('+'.code)) return parseFactor()
            if (eat('-'.code)) return -parseFactor()
            val startPos = pos
            val x = when {
                eat('('.code) -> {
                    val v = parseExpr()
                    if (!eat(')'.code)) throw IllegalArgumentException("Missing ')'")
                    v
                }
                ch in '0'.code..'9'.code || ch == '.'.code -> {
                    while (ch in '0'.code..'9'.code || ch == '.'.code) nextChar()
                    s.substring(startPos, pos).toDouble()
                }
                else -> throw IllegalArgumentException("Unexpected '${ch.toChar()}'")
            }
            return if (eat('^'.code)) Math.pow(x, parseFactor()) else x
        }
    }
}
