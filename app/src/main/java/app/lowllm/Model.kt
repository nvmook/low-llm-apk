package app.lowllm

import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.*
import kotlin.random.Random

object Native {
    init { System.loadLibrary("llm") }
    external fun matvec(w: ByteBuffer, off: Int, from: Int, rows: Int, cols: Int,
                        x: FloatArray, xo: Int, y: FloatArray, yo: Int)
}

class Bpe(file: File) {
    private val vocab: List<String>
    private val ids = HashMap<String, Int>()
    private val merges = HashMap<Pair<String, String>, Pair<Int, String>>()
    private val re = Regex("\\n|\\p{L}+|\\p{Nd}+|[^\\s\\p{L}\\p{Nd}_]")

    init {
        val j = JSONObject(file.readText())
        val v = j.getJSONArray("vocab")
        vocab = List(v.length()) { v.getString(it) }
        vocab.forEachIndexed { i, s -> ids[s] = i }
        val m = j.getJSONArray("merges")
        for (i in 0 until m.length()) {
            val e = m.getJSONArray(i)
            val p = e.getJSONArray(0)
            merges[p.getString(0) to p.getString(1)] = i to e.getString(1)
        }
    }

    private fun word(w: String): List<Int> {
        ids[w]?.let { return listOf(it) }
        val t = w.map { if (ids.containsKey(it.toString())) it.toString() else "_" }.toMutableList()
        while (t.size > 1) {
            val i = (0 until t.size - 1).minByOrNull { merges[t[it] to t[it + 1]]?.first ?: Int.MAX_VALUE }!!
            val m = merges[t[i] to t[i + 1]] ?: break
            t[i] = m.second
            t.removeAt(i + 1)
        }
        return t.map { ids[it] ?: ids["_"] ?: 0 }
    }

    fun encode(text: String): List<Int> = re.findAll(text).flatMap {
        val t = it.value
        if (t != "\n" && t[0].isLetterOrDigit()) word("\u2581$t") else listOf(ids[t] ?: 0)
    }.toList()

    fun token(i: Int) = vocab.getOrElse(i) { "" }
}

interface Llm {
    val info: String
    fun generate(prompt: String, temp: Float, maxNew: Int = 120, stop: () -> Boolean, out: (String) -> Unit)
    fun close() {}
}

fun openModel(dir: File): Llm = if (File(dir, "model.gguf").exists()) GgufModel(dir) else Model(dir)

class Model(dir: File) : Llm {
    val bpe = Bpe(File(dir, "bpe.json"))
    private val loaded = Pt.load(dir)
    private val w = loaded.first
    private fun t(n: String) = w[n] ?: error("в модели нет слоя $n")
    private val dim = t("tok.weight").shape[1]
    private val vocab = t("tok.weight").shape[0]
    private val ctx = t("pos.weight").shape[0]
    private val layers = generateSequence(0) { it + 1 }.takeWhile { "blocks.$it.ln1.weight" in w }.count()
    private val heads = loaded.second ?: run {
        var h = max(1, (dim / 64.0).roundToInt())
        while (h > 1 && dim % h != 0) h--
        h
    }
    override val info = "${layers}×$dim · контекст $ctx"

    private fun floats(n: String): FloatArray {
        val x = t(n)
        val a = FloatArray(x.shape.fold(1, Int::times))
        val f = x.buf.duplicate().order(x.buf.order()).asFloatBuffer()
        f.position(x.off); f.get(a)
        return a
    }

    private fun linear(name: String, x: FloatArray, rows: Int, out: FloatArray = FloatArray(rows), bias: Boolean = true): FloatArray {
        val m = t("$name.weight")
        Native.matvec(m.buf, m.off, 0, rows, x.size, x, 0, out, 0)
        if (bias) floats("$name.bias").forEachIndexed { i, b -> out[i] += b }
        return out
    }

    private fun norm(name: String, x: FloatArray): FloatArray {
        val g = floats("$name.weight"); val b = floats("$name.bias")
        val mean = x.sum() / x.size
        var v = 0f
        for (e in x) v += (e - mean) * (e - mean)
        val k = 1f / sqrt(v / x.size + 1e-5f)
        return FloatArray(x.size) { (x[it] - mean) * k * g[it] + b[it] }
    }

    private fun step(id: Int, pos: Int, keys: Array<FloatArray>, vals: Array<FloatArray>): FloatArray {
        val x = FloatArray(dim)
        for (name in listOf("tok.weight" to id, "pos.weight" to pos)) {
            val m = t(name.first)
            val f = m.buf.duplicate().order(m.buf.order()).asFloatBuffer()
            for (i in 0 until dim) x[i] += f.get(m.off + name.second * dim + i)
        }
        val hd = dim / heads
        for (l in 0 until layers) {
            val p = "blocks.$l"
            val h = norm("$p.ln1", x)
            val qkvW = t("$p.attn.in_proj_weight")
            val qkv = FloatArray(dim * 3)
            Native.matvec(qkvW.buf, qkvW.off, 0, dim * 3, dim, h, 0, qkv, 0)
            floats("$p.attn.in_proj_bias").forEachIndexed { i, b -> qkv[i] += b }
            qkv.copyInto(keys[l], pos * dim, dim, dim * 2)
            qkv.copyInto(vals[l], pos * dim, dim * 2, dim * 3)
            val a = FloatArray(dim)
            val sc = FloatArray(pos + 1)
            for (n in 0 until heads) {
                val o = n * hd
                for (j in 0..pos) {
                    var s = 0f
                    for (i in 0 until hd) s += qkv[o + i] * keys[l][j * dim + o + i]
                    sc[j] = s / sqrt(hd.toFloat())
                }
                softmax(sc)
                for (j in 0..pos) for (i in 0 until hd) a[o + i] += sc[j] * vals[l][j * dim + o + i]
            }
            linear("$p.attn.out_proj", a, dim).forEachIndexed { i, v -> x[i] += v }
            val u = linear("$p.ff.0", norm("$p.ln2", x), dim * 4)
            for (i in u.indices) u[i] = 0.5f * u[i] * (1f + tanh(0.7978846f * (u[i] + 0.044715f * u[i] * u[i] * u[i])))
            linear("$p.ff.3", u, dim).forEachIndexed { i, v -> x[i] += v }
        }
        return linear("head", norm("ln", x), vocab, bias = false)
    }

    private fun softmax(a: FloatArray) {
        var mx = a[0]; for (v in a) mx = max(mx, v)
        var s = 0f
        for (i in a.indices) { a[i] = exp(a[i] - mx); s += a[i] }
        for (i in a.indices) a[i] /= s
    }

    override fun generate(prompt: String, temp: Float, maxNew: Int, stop: () -> Boolean, out: (String) -> Unit) {
        val safeMaxNew = maxNew.coerceAtMost((ctx - 24).coerceAtLeast(16))
        val keepPrompt = (ctx - safeMaxNew).coerceAtLeast(16)
        val ids = bpe.encode("<вопрос>$prompt\n<ответ>").takeLast(keepPrompt).toMutableList()
        if (ids.isEmpty()) return
        val keys = Array(layers) { FloatArray(ctx * dim) }
        val vals = Array(layers) { FloatArray(ctx * dim) }
        var logits = FloatArray(0)
        for (i in ids.indices) {
            if (stop()) return
            logits = step(ids[i], i, keys, vals)
        }
        repeat(safeMaxNew) {
            if (ids.size >= ctx) return
            for (i in ids.takeLast(64)) logits[i] -= 0.6f
            val top = logits.indices.sortedByDescending { logits[it] }.take(40)
            val p = FloatArray(top.size) { logits[top[it]] / temp }
            softmax(p)
            var r = Random.nextFloat(); var k = 0
            while (k < p.size - 1 && r >= p[k]) { r -= p[k]; k++ }
            val next = top[k]
            if (bpe.token(next) == "\n" || stop()) return
            out(bpe.token(next).replace('\u2581', ' '))
            ids.add(next)
            logits = step(next, ids.size - 1, keys, vals)
        }
    }
}
