package app.lowllm

import android.util.Half
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.zip.ZipFile

class Tensor(val buf: ByteBuffer, val off: Int, val shape: List<Int>)

/** Reads a PyTorch .pt (zip + pickle) without PyTorch. */
object Pt {
    private class Global(val name: String)
    private class Storage(val type: String, val key: String)
    private class Meta(val st: Storage, val off: Int, val shape: List<Int>)
    private object Mark

    /** Unpacks the zip so that weights can be memory-mapped. */
    fun unpack(pt: File, dir: File) {
        ZipFile(pt).use { zip ->
            for (e in zip.entries()) {
                val n = e.name.substringAfter('/')
                if (n != "data.pkl" && !n.startsWith("data/")) continue
                val out = File(dir, n).apply { parentFile!!.mkdirs() }
                zip.getInputStream(e).use { i -> out.outputStream().use { i.copyTo(it) } }
            }
        }
    }

    fun load(dir: File): Pair<Map<String, Tensor>, Int?> {
        val root = unpickle(ByteBuffer.wrap(File(dir, "data.pkl").readBytes()).order(ByteOrder.LITTLE_ENDIAN)) as Map<*, *>
        val sd = (root["state_dict"] ?: root) as Map<*, *>
        val tensors = HashMap<String, Tensor>()
        for ((k, v) in sd) if (v is Meta) tensors[k as String] = map(dir, v)
        val heads = ((root["config"] as? Map<*, *>)?.get("n_head") as? Number)?.toInt()
        return tensors to heads
    }

    private fun map(dir: File, m: Meta): Tensor {
        var file = File(dir, "data/${m.st.key}")
        if (m.st.type.endsWith("HalfStorage")) {
            val f32 = File(dir, "data/${m.st.key}.f32")
            if (!f32.exists()) {
                val src = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                val dst = ByteBuffer.allocate(src.capacity() * 4).order(ByteOrder.LITTLE_ENDIAN)
                for (i in 0 until src.capacity()) dst.putFloat(Half.toFloat(src.get(i)))
                f32.writeBytes(dst.array())
            }
            file = f32
        } else require(m.st.type.endsWith("FloatStorage")) { "неподдерживаемый тип весов ${m.st.type}" }
        val buf = RandomAccessFile(file, "r").use {
            it.channel.map(FileChannel.MapMode.READ_ONLY, 0, it.length())
        }.order(ByteOrder.LITTLE_ENDIAN)
        return Tensor(buf, m.off, m.shape)
    }

    private fun unpickle(b: ByteBuffer): Any? {
        val s = ArrayList<Any?>()
        val memo = HashMap<Int, Any?>()
        var memoized = 0
        fun pop() = s.removeAt(s.lastIndex)
        fun popMark(): List<Any?> {
            val i = s.indexOfLast { it === Mark }
            val items = ArrayList(s.subList(i + 1, s.size))
            while (s.size > i) pop()
            return items
        }
        fun str(n: Int) = String(ByteArray(n).also { b.get(it) }, Charsets.UTF_8)
        fun line(): String {
            val sb = StringBuilder()
            while (true) { val c = b.get().toInt().toChar(); if (c == '\n') return sb.toString(); sb.append(c) }
        }
        fun u8() = b.get().toInt() and 255
        @Suppress("UNCHECKED_CAST")
        fun dict() = s.last() as MutableMap<Any?, Any?>
        @Suppress("UNCHECKED_CAST")
        fun list() = s.last() as MutableList<Any?>
        while (true) {
            when (val op = u8()) {
                0x80 -> u8()
                0x95 -> b.long
                '.'.code -> return pop()
                '('.code -> s.add(Mark)
                '}'.code -> s.add(LinkedHashMap<Any?, Any?>())
                ']'.code -> s.add(ArrayList<Any?>())
                ')'.code -> s.add(emptyList<Any?>())
                'q'.code -> memo[u8()] = s.last()
                'r'.code -> memo[b.int] = s.last()
                0x94 -> memo[memoized++] = s.last()
                'h'.code -> s.add(memo[u8()])
                'j'.code -> s.add(memo[b.int])
                'X'.code -> s.add(str(b.int))
                0x8c -> s.add(str(u8()))
                'J'.code -> s.add(b.int.toLong())
                'K'.code -> s.add(u8().toLong())
                'M'.code -> s.add((b.short.toInt() and 0xffff).toLong())
                0x8a -> { var v = 0L; for (i in 0 until u8()) v = v or (u8().toLong() shl (8 * i)); s.add(v) }
                'G'.code -> { b.order(ByteOrder.BIG_ENDIAN); s.add(b.double); b.order(ByteOrder.LITTLE_ENDIAN) }
                'N'.code -> s.add(null)
                0x88 -> s.add(true)
                0x89 -> s.add(false)
                'c'.code -> s.add(Global("${line()}.${line()}"))
                0x93 -> { val n = pop(); val m = pop(); s.add(Global("$m.$n")) }
                't'.code -> s.add(popMark())
                0x85 -> s.add(listOf(pop()))
                0x86 -> { val y = pop(); val x = pop(); s.add(listOf(x, y)) }
                0x87 -> { val z = pop(); val y = pop(); val x = pop(); s.add(listOf(x, y, z)) }
                'Q'.code -> { val t = pop() as List<*>; s.add(Storage((t[1] as Global).name, t[2] as String)) }
                'R'.code, 0x81 -> {
                    val a = pop() as List<*>
                    val f = (pop() as Global).name
                    s.add(when {
                        f.endsWith("_rebuild_tensor_v2") -> Meta(a[0] as Storage, (a[1] as Long).toInt(),
                            (a[2] as List<*>).map { (it as Long).toInt() })
                        f.endsWith("_rebuild_parameter") -> a[0]
                        f.endsWith("OrderedDict") -> LinkedHashMap<Any?, Any?>()
                        else -> null
                    })
                }
                'b'.code -> pop()
                's'.code -> { val v = pop(); val k = pop(); dict()[k] = v }
                'u'.code -> { val it = popMark(); val d = dict(); for (i in it.indices step 2) d[it[i]] = it[i + 1] }
                'a'.code -> { val v = pop(); list().add(v) }
                'e'.code -> { val it = popMark(); list().addAll(it) }
                else -> error("pickle: неизвестный код $op")
            }
        }
    }
}
