package app.lowllm

import java.io.File
import kotlin.math.*
import kotlin.random.Random

object Llama {
    init { System.loadLibrary("llm") }
    external fun load(path: String): Long
    external fun free(model: Long)
    external fun newContext(model: Long, n: Int, threads: Int): Long
    external fun freeContext(ctx: Long)
    external fun decode(ctx: Long, ids: IntArray): FloatArray?
}

/** GGUF через llama.cpp. Токенизация своя (bpe.json): встроенная в llama.cpp этой модели не подходит. */
class GgufModel(dir: File) : Llm {
    private val bpe = Bpe(File(dir, "bpe.json"))
    private var handle = Llama.load(File(dir, "model.gguf").absolutePath)
        .also { check(it != 0L) { "llama.cpp не смог открыть модель" } }
    private val ctxSize = 1024
    override val info = "GGUF · контекст $ctxSize"

    @Synchronized
    override fun close() {
        if (handle != 0L) Llama.free(handle)
        handle = 0L
    }

    @Synchronized
    override fun generate(prompt: String, temp: Float, maxNew: Int, stop: () -> Boolean, out: (String) -> Unit) {
        check(handle != 0L) { "модель выгружена" }
        val threads = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4)
        val ctx = Llama.newContext(handle, ctxSize, threads)
        check(ctx != 0L) { "не хватило памяти" }
        try {
            val first = bpe.encode("<вопрос>$prompt\n<ответ>").takeLast(ctxSize - maxNew)
            val history = first.toMutableList()
            var used = first.size
            var logits = Llama.decode(ctx, first.toIntArray()) ?: error("ошибка llama_decode")
            val raw = StringBuilder()
            var shown = 0
            var result: String? = null
            var calls = 0
            var scanned = 0

            for (step in 0 until maxNew) {
                if (stop() || used >= ctxSize) break
                val next = sample(logits, history, temp)
                if (bpe.token(next) == "\n") break
                history.add(next)
                raw.append(bpe.token(next).replace('\u2581', ' '))
                var feed = listOf(next)

                val call = Tools.closed.find(raw, scanned)
                if (call != null && calls < 4) {
                    calls++
                    scanned = call.range.last + 1
                    result = Tools.run(call.groupValues[1], call.groupValues[2])
                    val inject = bpe.encode("<результат>$result</результат>")
                    history.addAll(inject)
                    feed = feed + inject
                }

                val visible = Tools.visible(raw.toString())
                if (visible.length > shown) {
                    out(visible.substring(shown))
                    shown = visible.length
                }
                if (used + feed.size > ctxSize) break
                logits = Llama.decode(ctx, feed.toIntArray()) ?: error("ошибка llama_decode")
                used += feed.size
            }
            // модель вызвала инструмент, но не повторила ответ текстом
            if (result != null && Tools.visible(raw.toString()).isBlank()) out(result)
        } finally {
            Llama.freeContext(ctx)
        }
    }

    private fun sample(logits: FloatArray, history: List<Int>, temp: Float): Int {
        for (i in history.takeLast(64)) if (i < logits.size) logits[i] -= 0.6f
        val top = logits.indices.sortedByDescending { logits[it] }.take(40)
        val p = FloatArray(top.size) { exp((logits[top[it]] - logits[top[0]]) / temp) }
        var r = Random.nextFloat() * p.sum()
        var k = 0
        while (k < p.size - 1 && r >= p[k]) { r -= p[k]; k++ }
        return top[k]
    }
}
