package app.lowllm

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.*
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

private const val API = "https://api.github.com/repos/kondrdevv/Low-LLM/releases?per_page=100"
private val BG = Color.rgb(24, 27, 34)
private val FG = Color.rgb(226, 230, 236)
private val DIM = Color.rgb(128, 138, 153)
private val ACC = Color.rgb(86, 204, 186)
private val ERR = Color.rgb(240, 113, 120)

class MainActivity : Activity() {
    private lateinit var log: TextView
    private lateinit var scroll: ScrollView
    private lateinit var input: EditText
    private lateinit var status: TextView
    private val root by lazy { File(filesDir, "models") }
    private var model: Model? = null
    private var name = ""
    @Volatile private var busy = false
    @Volatile private var stop = false

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun text(size: Float, color: Int) = TextView(this).apply {
        typeface = Typeface.MONOSPACE; textSize = size; setTextColor(color)
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.statusBarColor = BG
        window.navigationBarColor = BG
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(BG); setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        log = text(14f, FG).apply { setTextIsSelectable(true) }
        scroll = ScrollView(this).apply { addView(log) }
        status = text(12f, DIM).apply { setPadding(0, dp(6), 0, dp(6)) }
        input = EditText(this).apply {
            typeface = Typeface.MONOSPACE; textSize = 15f; setTextColor(FG); setHintTextColor(DIM)
            hint = "> спроси что-нибудь"
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEND
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = GradientDrawable().apply { setStroke(dp(1), DIM); cornerRadius = dp(8).toFloat() }
            setOnEditorActionListener { _, _, _ -> submit(); true }
        }
        val chips = LinearLayout(this)
        for (c in listOf("/model", "/sync", "/stop", "/clear", "/help")) {
            chips.addView(text(14f, ACC).apply {
                text = c; setPadding(0, dp(10), dp(18), dp(4)); setOnClickListener { command(c) }
            })
        }
        box.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        box.addView(status)
        box.addView(input)
        box.addView(HorizontalScrollView(this).apply { addView(chips) })
        setContentView(box)
        say("✦ low-llm\n", ACC)
        say("  маленький ИИ, который работает без интернета\n\n", DIM)
        updateStatus()
        sync()
    }

    private fun say(s: String, color: Int = FG) {
        val sp = SpannableString(s)
        sp.setSpan(ForegroundColorSpan(color), 0, s.length, 0)
        log.append(sp)
        scroll.post { scroll.fullScroll(ScrollView.FOCUS_DOWN) }
        input.post { if (input.isEnabled) input.requestFocus() }
    }

    private fun ui(f: () -> Unit) = runOnUiThread(f)
    private fun updateStatus(extra: String = "") {
        status.text = extra.ifEmpty { if (name.isEmpty()) "модель не выбрана · /model" else "● $name · ${model?.info}" }
    }

    private fun submit() {
        val q = input.text.toString().trim()
        if (q.isEmpty()) return
        if (q.startsWith("/")) { input.setText(""); command(q); return }
        val m = model
        if (m == null) { say("Сначала выбери модель: /model\n", ERR); return }
        if (busy) return
        input.setText("")
        say("> $q\n", DIM)
        say("● ", ACC)
        job("✻ думаю… (/stop — прервать)") {
            m.generate(q, 0.7f, { stop }) { piece -> ui { say(piece) } }
            ui { say("\n\n") }
        }
    }

    private fun command(c: String) {
        when (c) {
            "/model" -> pick()
            "/sync" -> sync()
            "/stop" -> stop = true
            "/clear" -> log.text = ""
            else -> say("/model — выбрать модель\n/sync — скачать новые релизы\n/stop — прервать ответ\n/clear — очистить экран\n\n", DIM)
        }
    }

    private fun job(label: String, work: () -> Unit) {
        busy = true; stop = false
        updateStatus(label)
        thread {
            try { work() } catch (e: Throwable) { ui { say("\nОшибка: ${e.message}\n", ERR) } }
            ui { busy = false; updateStatus() }
        }
    }

    private fun installed() = root.listFiles()?.filter { File(it, "ok").exists() }?.sortedByDescending { it.name } ?: emptyList()

    private fun pick() {
        if (busy) { say("Дождись окончания или нажми /stop\n", DIM); return }
        val list = installed()
        if (list.isEmpty()) { say("Моделей пока нет — нажми /sync\n", DIM); return }
        AlertDialog.Builder(this).setTitle("Модель")
            .setItems(list.map { "low-llm ${it.name.removePrefix("v")}" }.toTypedArray()) { _, i -> open(list[i]) }
            .show()
    }

    private fun open(dir: File) = job("✻ загружаю модель…") {
        model = null
        val m = Model(dir)
        ui {
            model = m
            name = "low-llm ${dir.name.removePrefix("v")}"
            getPreferences(0).edit().putString("model", dir.name).apply()
            say("● $name готова\n\n", ACC)
        }
    }

    private fun sync() {
        if (busy) return
        job("✻ проверяю релизы…") {
            try {
                val c = URL(API).openConnection() as HttpURLConnection
                c.connectTimeout = 15000; c.readTimeout = 30000
                val releases = JSONArray(c.inputStream.bufferedReader().readText())
                for (i in 0 until releases.length()) {
                    if (stop) break
                    val r = releases.getJSONObject(i)
                    val tag = r.getString("tag_name")
                    val assets = r.getJSONArray("assets")
                    val urls = (0 until assets.length()).map { assets.getJSONObject(it) }
                        .associate { it.getString("name") to it.getString("browser_download_url") }
                    val pt = urls.keys.firstOrNull { it.endsWith(".pt") }
                    val bpe = urls["bpe.json"]
                    if (pt == null || bpe == null) {
                        ui { say("  $tag: нет .pt + bpe.json, пропускаю\n", DIM) }
                        continue
                    }
                    val dir = File(root, tag).apply { mkdirs() }
                    if (File(dir, "ok").exists()) continue
                    ui { say("● Скачиваю $tag\n", ACC) }
                    download(urls.getValue(pt), File(dir, "model.pt"), tag)
                    download(bpe, File(dir, "bpe.json"), tag)
                    ui { updateStatus("✻ распаковываю $tag…") }
                    Pt.unpack(File(dir, "model.pt"), dir)
                    File(dir, "model.pt").delete()
                    File(dir, "ok").createNewFile()
                    ui { say("  └ $tag сохранена на устройстве\n", DIM) }
                }
            } catch (e: Exception) {
                ui { say("Не удалось скачать: ${e.message}. Повтори через /sync\n", ERR) }
            }
            ui {
                val list = installed()
                val last = getPreferences(0).getString("model", null)
                val dir = list.find { it.name == last } ?: list.firstOrNull()
                if (dir != null && model == null) window.decorView.post { if (!busy) open(dir) }
            }
        }
    }

    private fun download(url: String, to: File, tag: String) {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 30000
        val total = c.contentLengthLong
        val part = File(to.path + ".part")
        c.inputStream.use { inp ->
            part.outputStream().use { out ->
                val buf = ByteArray(1 shl 16)
                var done = 0L
                var shown = 0L
                while (true) {
                    if (stop) error("остановлено")
                    val n = inp.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    done += n
                    if (done - shown > 2_000_000) {
                        shown = done
                        ui { updateStatus("↓ $tag ${to.name}: ${done / 1_000_000} из ${total / 1_000_000} МБ") }
                    }
                }
                check(total < 0 || done == total) { "файл скачан не полностью" }
            }
        }
        part.renameTo(to)
    }
}
