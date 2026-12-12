package app.lowllm

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.*
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread
import kotlin.random.Random

private val BG = Color.rgb(39, 41, 52)
private val FG = Color.rgb(244, 224, 235)
private val DIM = Color.rgb(190, 151, 174)
private val PINK = Color.rgb(255, 105, 180)
private val HOT = Color.rgb(255, 64, 145)
private val SOFT = Color.rgb(255, 170, 205)
private val ERR = Color.rgb(255, 115, 145)
private const val API = "https://api.github.com/repos/kondrdevv/Low-LLM/releases?per_page=100"

class MainActivity : Activity() {
    private lateinit var log: TextView
    private lateinit var scroll: ScrollView
    private lateinit var input: EditText
    private lateinit var status: TextView
    private val timerHandler = Handler(Looper.getMainLooper())
    private var thinkingTick: Runnable? = null
    private var thinkingSecondsLeft = 0
    private val root by lazy { File(filesDir, "models") }
    private var model: Model? = null
    private var name = ""
    @Volatile private var busy = false
    @Volatile private var stop = false

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun mono(size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        typeface = Typeface.create("monospace", if (bold) Typeface.BOLD else Typeface.NORMAL)
        textSize = size
        setTextColor(color)
    }
    private fun line() = View(this).apply { setBackgroundColor(SOFT) }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.statusBarColor = BG
        window.navigationBarColor = BG
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val shell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG)
            setPadding(dp(16), dp(12), dp(16), dp(10))
        }

        // Compact terminal header.
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2), 0, dp(14))
        }
        val mascot = ImageView(this).apply {
            setImageResource(R.drawable.mascot_claude)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        header.addView(mascot, LinearLayout.LayoutParams(dp(58), dp(58)).apply { rightMargin = dp(14) })
        val heading = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        heading.addView(mono(17f, FG, true).apply { text = "low-llm" })
        heading.addView(mono(13f, DIM).apply { text = "local model runtime"; setPadding(0, dp(3), 0, 0) })
        heading.addView(mono(12f, DIM).apply { text = "~/low-llm"; setPadding(0, dp(2), 0, 0) })
        header.addView(heading, LinearLayout.LayoutParams(0, -2, 1f))
        shell.addView(header)

        shell.addView(line(), LinearLayout.LayoutParams(-1, dp(1)))
        log = mono(13f, FG).apply {
            setTextIsSelectable(true)
            setLineSpacing(dp(2).toFloat(), 1f)
        }
        scroll = ScrollView(this).apply {
            isFillViewport = false
            overScrollMode = ScrollView.OVER_SCROLL_NEVER
            setPadding(dp(1), dp(14), dp(1), dp(10))
            addView(log, FrameLayout.LayoutParams(-1, -2))
        }
        shell.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        status = mono(12f, PINK).apply {
            setPadding(dp(2), dp(8), dp(2), dp(8))
            text = "✻ запускаю…"
        }
        shell.addView(status)

        shell.addView(line(), LinearLayout.LayoutParams(-1, dp(1)))
        val prompt = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2), 0, dp(2))
        }
        prompt.addView(mono(19f, PINK, true).apply {
            text = ">"
            setPadding(dp(2), 0, dp(9), 0)
        })
        input = EditText(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 15f
            setTextColor(FG)
            setHintTextColor(DIM)
            hint = ""
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEND
            setPadding(dp(2), dp(12), dp(2), dp(12))
            background = null
            setSelectAllOnFocus(false)
            setOnEditorActionListener { _, _, _ -> submit(); true }
        }
        prompt.addView(input, LinearLayout.LayoutParams(0, -2, 1f))
        shell.addView(prompt)
        shell.addView(line(), LinearLayout.LayoutParams(-1, dp(1)))

        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(9), 0, 0)
        }
        footer.addView(mono(11f, DIM).apply { text = "esc to interrupt" }, LinearLayout.LayoutParams(0, -2, 1f))
        footer.addView(mono(11f, PINK).apply { text = "/model  /sync  /help" })
        shell.addView(footer)

        setContentView(shell)
        say("low-llm is ready.\n", PINK)
        say("Маленькая локальная модель. Работает прямо на устройстве.\n\n", DIM)
        say("  /model  выбрать модель\n", SOFT)
        say("  /sync   проверить и скачать релизы\n", SOFT)
        say("  /stop   остановить генерацию\n", SOFT)
        say("  /clear  очистить терминал\n\n", SOFT)
        updateStatus()
        sync()
    }

    private fun say(s: String, color: Int = FG) {
        val sp = SpannableString(s)
        sp.setSpan(ForegroundColorSpan(color), 0, s.length, 0)
        log.append(sp)
        scroll.post { scroll.fullScroll(ScrollView.FOCUS_DOWN) }
    }

    private fun ui(f: () -> Unit) = runOnUiThread(f)
    private fun updateStatus(extra: String = "") {
        status.text = extra.ifEmpty {
            if (name.isEmpty()) "✻ модель не выбрана  ·  /model"
            else "✻ $name  ·  ${model?.info ?: "подготовка"}"
        }
    }

    private fun submit() {
        val q = input.text.toString().trim()
        if (q.isEmpty()) return
        if (q.startsWith("/")) { input.setText(""); command(q); return }
        val m = model
        if (m == null) { say("Сначала выбери модель: /model\n", ERR); return }
        if (busy) return
        input.setText("")
        say("> $q\n", SOFT)
        say("✻ ", PINK)
        val thinkingSeconds = (2 + q.length / 14 + Random.nextInt(0, 7)).coerceIn(2, 50)
        job("✻ Думаю…") {
            val generated = StringBuilder()
            m.generate(q, 0.7f, { stop }) { piece -> generated.append(piece) }
            // Hold the generated text until the simulated thinking countdown ends.
            val minimumEnd = SystemClock.elapsedRealtime() + thinkingSeconds * 1000L
            while (!stop && SystemClock.elapsedRealtime() < minimumEnd) Thread.sleep(100L)
            ui {
                if (generated.isNotEmpty()) say(generated.toString())
                say("\n\n")
            }
        }
        startThinkingTimer(thinkingSeconds)
    }

    private fun startThinkingTimer(seconds: Int) {
        stopThinkingTimer()
        thinkingSecondsLeft = seconds
        val tick = object : Runnable {
            override fun run() {
                if (!busy) return
                status.text = "✻ Думаю… 00:${thinkingSecondsLeft.toString().padStart(2, '0')}"
                if (thinkingSecondsLeft > 0) {
                    thinkingSecondsLeft--
                    timerHandler.postDelayed(this, 1000L)
                } else {
                    status.text = "✻ Думаю…"
                    thinkingTick = null
                }
            }
        }
        thinkingTick = tick
        tick.run()
    }

    private fun stopThinkingTimer() {
        thinkingTick?.let { timerHandler.removeCallbacks(it) }
        thinkingTick = null
    }

    private fun command(c: String) {
        when (c.substringBefore(' ')) {
            "/model" -> pick()
            "/sync" -> sync()
            "/stop" -> { stop = true; say("✻ остановка запрошена\n", PINK) }
            "/clear" -> log.text = ""
            "/help" -> say("/model — выбрать модель\n/sync — скачать релизы\n/stop — прервать ответ\n/clear — очистить экран\n\n", SOFT)
            else -> say("Неизвестная команда. Напиши /help\n", ERR)
        }
    }

    private fun job(label: String, work: () -> Unit) {
        busy = true; stop = false
        updateStatus(label)
        thread {
            try { work() } catch (e: Throwable) { ui { say("\nОшибка: ${e.message}\n", ERR) } }
            ui { stopThinkingTimer(); busy = false; updateStatus() }
        }
    }

    private fun installed() = root.listFiles()?.filter { File(it, "ok").exists() }?.sortedByDescending { it.name } ?: emptyList()

    private fun pick() {
        if (busy) { say("Дождись окончания или нажми /stop\n", DIM); return }
        val list = installed()
        if (list.isEmpty()) { say("Моделей пока нет — нажми /sync\n", DIM); return }
        AlertDialog.Builder(this)
            .setTitle("Выбрать модель")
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
            say("✻ $name готова\n\n", PINK)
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
                    ui { say("✻ Скачиваю $tag\n", PINK) }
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
