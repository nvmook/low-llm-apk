package app.lowllm

import java.math.BigDecimal
import java.math.MathContext
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** Инструменты <calc> и <date>. Токенизатор вставляет пробелы внутрь тегов, поэтому \s* везде. */
object Tools {
    val closed = Regex("<\\s*(calc|date)\\s*>(.*?)<\\s*/\\s*(?:calc|date)\\s*>")
    private val result = Regex("<\\s*результат\\s*>.*?<\\s*/\\s*результат\\s*>")

    /** Текст без служебных тегов; незаконченный тег в конце придерживается. */
    fun visible(raw: String): String {
        var s = raw.replace(closed, "").replace(result, "")
        val open = Regex("<\\s*(calc|date|результат)\\s*>").find(s)
        val cut = open?.range?.first
            ?: s.lastIndexOf('<').takeIf { it >= 0 && s.length - it < 14 && '>' !in s.substring(it) }
        if (cut != null) s = s.substring(0, cut)
        return s.trimStart().trimEnd()
    }

    fun run(tool: String, arg: String): String =
        if (tool == "date") LocalDate.now().format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))
        else runCatching { calc(arg) }.getOrDefault("ошибка")

    private fun calc(expr: String): String {
        val s = expr.replace(Regex("\\s"), "").replace(',', '.').replace('×', '*')
            .replace('·', '*').replace('÷', '/').replace('−', '-')
        require(s.length <= 200)
        var i = 0
        fun eat(c: Char): Boolean = (i < s.length && s[i] == c).also { if (it) i++ }
        fun sum(): BigDecimal {
            fun atom(): BigDecimal {
                if (eat('-')) return atom().negate()
                if (eat('(')) return sum().also { require(eat(')')) }
                val start = i
                while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
                return BigDecimal(s.substring(start, i))
            }
            fun product(): BigDecimal {
                var v = atom()
                while (true) v = when {
                    eat('*') -> v.multiply(atom(), MathContext.DECIMAL64)
                    eat('/') -> v.divide(atom(), MathContext.DECIMAL64)
                    else -> return v
                }
            }
            var v = product()
            while (true) v = when {
                eat('+') -> v.add(product())
                eat('-') -> v.subtract(product())
                else -> return v
            }
        }
        val v = sum()
        require(i == s.length)
        return v.stripTrailingZeros().toPlainString()
    }
}
