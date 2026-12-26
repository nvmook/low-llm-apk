package app.lowllm

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.*
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

private const val API = "https://api.github.com/repos/kondrdevv/Low-LLM/releases?per_page=100"
private const val HF = "https://huggingface.co"
private const val HF_AUTHOR = "bykondr"
private const val AUTO_DOWNLOAD_LIMIT = 500_000_000L

class MainActivity : Activity() {
    private enum class Screen { CHAT, PROJECTS, SETTINGS }

    private lateinit var store: AppStore
    private lateinit var monoRegular: Typeface
    private lateinit var monoBold: Typeface
    private val serifRegular: Typeface = Typeface.SERIF
    private val serifBold: Typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
    private val sansRegular: Typeface = Typeface.SANS_SERIF
    private val sansBold: Typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)

    private val modelsRoot by lazy { File(filesDir, "models") }
    private var model: Llm? = null
    private var activeModelTag: String = ""
    private var remoteReleases: List<RemoteRelease> = emptyList()

    @Volatile private var busy = false
    @Volatile private var stop = false
    @Volatile private var syncing = false

    private var currentScreen = Screen.CHAT
    private var currentChat: ChatSession? = null
    private var activeProjectId: String? = null
    private var incognitoMode = false
    private var showArchivedProjects = false
    private var projectSearchQuery = ""

    private var statusBannerText: String? = null
    private var statusBannerAction: String? = null

    // Основные контейнеры
    private lateinit var rootFrame: FrameLayout
    private lateinit var screenContainer: FrameLayout

    // Элементы экрана чата
    private var chatMessagesContainer: LinearLayout? = null
    private var chatScroll: ScrollView? = null
    private var chatEmptyState: LinearLayout? = null
    private var chatInput: EditText? = null
    private var chatModelPillText: TextView? = null
    private var chatActionBtn: ImageView? = null
    private var chatBannerRow: LinearLayout? = null
    private var chatBannerLabel: TextView? = null
    private var chatBannerBtn: TextView? = null
    private var topRightContainer: LinearLayout? = null
    private var streamingTextView: TextView? = null
    private var streamingSparkle: ImageView? = null
    private var sparkleAnimator: ObjectAnimator? = null

    // Drawer
    private var drawerOpen = false
    private lateinit var drawerScrim: View
    private lateinit var drawerPanel: LinearLayout
    private lateinit var drawerRecentsList: LinearLayout

    // Bottom sheet выбора модели
    private var sheetOpen = false
    private lateinit var sheetScrim: View
    private lateinit var sheetPanel: LinearLayout
    private lateinit var sheetContent: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = AppStore(this)
        monoRegular = Typeface.createFromAsset(assets, "fonts/Go-Mono.ttf")
        monoBold = Typeface.createFromAsset(assets, "fonts/Go-Mono-Bold.ttf")

        window.statusBarColor = Palette.BG
        window.navigationBarColor = Palette.BG
        applyScreenOnFlag()

        rootFrame = FrameLayout(this).apply { setBackgroundColor(Palette.BG) }
        screenContainer = FrameLayout(this)
        rootFrame.addView(screenContainer, FrameLayout.LayoutParams(-1, -1))

        buildDrawerOverlay()
        buildModelSheetOverlay()
        setContentView(rootFrame)

        renderScreen(Screen.CHAT)
        bootstrapModels()
    }

    private fun applyScreenOnFlag() {
        if (store.keepScreenOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    @Suppress("DEPRECATION")
    private fun hapticTap() {
        if (!store.haptics) return
        runCatching {
            val v = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
            v.vibrate(VibrationEffect.createOneShot(14L, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }

    private fun replyTypeface(): Typeface = when (store.fontStyle) {
        FontStyle.SERIF -> serifRegular
        FontStyle.DEFAULT -> sansRegular
        FontStyle.MONO -> monoRegular
    }

    private fun ui(block: () -> Unit) = runOnUiThread(block)

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        currentFocus?.let { imm?.hideSoftInputFromWindow(it.windowToken, 0) }
    }

    /** "v0.0.6" и "Low-LLM-0.1" -> строка, которая сортируется по номеру версии. */
    private fun versionKey(tag: String): String =
        Regex("\\d+").findAll(tag.replace(Regex("(?i)low-llm"), "")).joinToString(".") { it.value.padStart(4, '0') }

    private fun installedModels(): List<File> =
        modelsRoot.listFiles()?.filter { File(it, "ok").exists() }?.sortedByDescending { versionKey(it.name) } ?: emptyList()

    private fun displayModelName(tag: String): String =
        if (tag.isEmpty()) "Выбрать модель" else "low-llm ${tag.removePrefix("v").replace(Regex("(?i)^low-llm[-_ ]?"), "")}"

    // =========================================================================
    // ПЕРЕКЛЮЧЕНИЕ ЭКРАНОВ
    // =========================================================================

    private fun renderScreen(screen: Screen) {
        currentScreen = screen
        screenContainer.removeAllViews()
        when (screen) {
            Screen.CHAT -> screenContainer.addView(buildChatScreen(), FrameLayout.LayoutParams(-1, -1))
            Screen.PROJECTS -> screenContainer.addView(buildProjectsScreen(), FrameLayout.LayoutParams(-1, -1))
            Screen.SETTINGS -> screenContainer.addView(buildSettingsScreen(), FrameLayout.LayoutParams(-1, -1))
        }
    }

    // =========================================================================
    // ЭКРАН ЧАТА
    // =========================================================================

    private fun buildChatScreen(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Palette.BG)
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(8))
        }

        val menuBtn = iconButton(Icons.menu(Palette.FG), 42) {
            hapticTap()
            hideKeyboard()
            openDrawer()
        }
        topBar.addView(menuBtn)

        val titleArea = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), 0, dp(8), 0)
        }
        val activeProj = activeProjectId?.let { id -> store.projects.find { it.id == id } }
        if (activeProj != null) {
            titleArea.addView(TextView(this).apply {
                text = activeProj.name
                typeface = sansBold
                textSize = 14f
                setTextColor(Palette.PINK)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
        } else if (incognitoMode) {
            titleArea.addView(TextView(this).apply {
                text = "Временный чат"
                typeface = sansBold
                textSize = 13f
                setTextColor(Palette.PINK)
            })
        }
        topBar.addView(titleArea, LinearLayout.LayoutParams(0, -2, 1f))

        topRightContainer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topBar.addView(topRightContainer)
        root.addView(topBar, LinearLayout.LayoutParams(-1, -2))

        val centerFrame = FrameLayout(this)

        chatEmptyState = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(28), 0, dp(28), dp(48))
        }
        val logo = ImageView(this).apply {
            setImageDrawable(Icons.sparkle(Palette.PINK))
        }
        chatEmptyState!!.addView(logo, LinearLayout.LayoutParams(dp(44), dp(44)))

        val greeting = TextView(this).apply {
            text = when {
                incognitoMode -> "Временный чат"
                activeProj != null -> activeProj.name
                else -> "Чем займёмся?"
            }
            typeface = serifRegular
            textSize = 26f
            setTextColor(Palette.FG)
            gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, 0)
        }
        chatEmptyState!!.addView(greeting)

        val subGreeting = TextView(this).apply {
            text = when {
                incognitoMode -> "Сообщения не сохранятся в истории"
                activeProj != null && activeProj.instructions.isNotBlank() -> activeProj.instructions
                else -> "Локальная мини-модель на твоём устройстве"
            }
            typeface = sansRegular
            textSize = 13f
            setTextColor(Palette.DIM)
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(6), 0, 0)
        }
        chatEmptyState!!.addView(subGreeting)
        centerFrame.addView(chatEmptyState, FrameLayout.LayoutParams(-1, -1))

        chatMessagesContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(16))
        }
        chatScroll = ScrollView(this).apply {
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(chatMessagesContainer, FrameLayout.LayoutParams(-1, -2))
        }
        centerFrame.addView(chatScroll, FrameLayout.LayoutParams(-1, -1))
        root.addView(centerFrame, LinearLayout.LayoutParams(-1, 0, 1f))

        // Нижняя карточка ввода
        val composerWrap = FrameLayout(this).apply {
            setPadding(dp(12), dp(4), dp(12), dp(12))
        }
        val composerCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(Palette.SURFACE, dpF(24f), Palette.BORDER, dp(1))
            setPadding(dp(12), dp(8), dp(12), dp(10))
        }

        chatBannerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBg(Palette.SURFACE_ALT, dpF(14f))
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        chatBannerLabel = TextView(this).apply {
            typeface = sansRegular
            textSize = 12.5f
            setTextColor(Palette.DIM)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        chatBannerRow!!.addView(chatBannerLabel, LinearLayout.LayoutParams(0, -2, 1f))

        chatBannerBtn = TextView(this).apply {
            typeface = sansBold
            textSize = 12.5f
            setTextColor(Palette.PINK)
            setPadding(dp(10), dp(2), dp(2), dp(2))
            setOnClickListener {
                hapticTap()
                if (syncing) {
                    stop = true
                } else if (installedModels().isEmpty()) {
                    syncReleases(autoDownloadFirst = true)
                } else {
                    openModelSheet()
                }
            }
        }
        chatBannerRow!!.addView(chatBannerBtn)
        composerCard.addView(
            chatBannerRow,
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) }
        )

        chatInput = EditText(this).apply {
            typeface = sansRegular
            textSize = 16f
            setTextColor(Palette.FG)
            setHintTextColor(Palette.DIM)
            hint = if (currentChat?.messages?.isNotEmpty() == true) "Ответить low-llm…" else "Написать low-llm…"
            background = null
            maxLines = 5
            minLines = 1
            imeOptions = EditorInfo.IME_ACTION_SEND
            setPadding(dp(6), dp(8), dp(6), dp(12))
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEND) {
                    onSendOrStop()
                    true
                } else false
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) { updateComposerControls() }
            })
        }
        composerCard.addView(chatInput, LinearLayout.LayoutParams(-1, -2))

        val bottomTools = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val plusBtn = ImageView(this).apply {
            setImageDrawable(Icons.plus(Palette.FG))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(9), dp(9), dp(9), dp(9))
            background = circleRipple(Palette.SURFACE_ALT)
            setOnClickListener {
                hapticTap()
                showQuickActionsMenu(this)
            }
        }
        bottomTools.addView(plusBtn, LinearLayout.LayoutParams(dp(38), dp(38)).apply { rightMargin = dp(8) })

        val modelPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rippleBg(Palette.SURFACE_ALT, dpF(19f))
            setPadding(dp(14), dp(8), dp(14), dp(8))
            setOnClickListener {
                hapticTap()
                hideKeyboard()
                openModelSheet()
            }
        }
        chatModelPillText = TextView(this).apply {
            typeface = sansRegular
            textSize = 13.5f
            setTextColor(Palette.FG)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        modelPill.addView(chatModelPillText)
        bottomTools.addView(modelPill, LinearLayout.LayoutParams(-2, dp(38)))

        bottomTools.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))

        chatActionBtn = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(9), dp(9), dp(9), dp(9))
            setOnClickListener {
                hapticTap()
                onSendOrStop()
            }
        }
        bottomTools.addView(chatActionBtn, LinearLayout.LayoutParams(dp(38), dp(38)))

        composerCard.addView(bottomTools, LinearLayout.LayoutParams(-1, -2))
        composerWrap.addView(composerCard, FrameLayout.LayoutParams(-1, -2))
        root.addView(composerWrap, LinearLayout.LayoutParams(-1, -2))

        refreshChatView()
        return root
    }

    private fun refreshChatView() {
        if (currentScreen != Screen.CHAT) return
        val chat = currentChat
        val hasMessages = chat != null && chat.messages.isNotEmpty()

        topRightContainer?.apply {
            removeAllViews()
            if (!hasMessages) {
                val ghostColor = if (incognitoMode) Palette.PINK else Palette.FG
                addView(iconButton(Icons.ghost(ghostColor), 42) {
                    hapticTap()
                    incognitoMode = !incognitoMode
                    renderScreen(Screen.CHAT)
                })
            } else {
                addView(iconButton(Icons.newChatBubble(Palette.FG), 40) {
                    hapticTap()
                    startNewChat(projectId = activeProjectId)
                })
                addView(iconButton(Icons.dotsVertical(Palette.FG), 40) {
                    hapticTap()
                    showChatOverflowMenu(it)
                })
            }
        }

        chatEmptyState?.visibility = if (hasMessages) View.GONE else View.VISIBLE
        chatScroll?.visibility = if (hasMessages) View.VISIBLE else View.GONE
        chatInput?.hint = if (busy) "Генерация…" else if (hasMessages) "Ответить low-llm…" else "Написать low-llm…"

        chatMessagesContainer?.let { list ->
            list.removeAllViews()
            if (chat != null) {
                chat.messages.forEachIndexed { index, msg ->
                    val isLast = index == chat.messages.lastIndex
                    if (msg.role == "user") {
                        list.addView(buildUserBubble(msg.text))
                    } else {
                        list.addView(buildAssistantBlock(msg, index, isLast && busy))
                    }
                }
                if (!busy && chat.messages.lastOrNull()?.role == "assistant") {
                    list.addView(TextView(this).apply {
                        text = "low-llm — локальная мини-модель и может ошибаться."
                        typeface = sansRegular
                        textSize = 12f
                        setTextColor(Palette.DIM)
                        setPadding(dp(2), dp(14), dp(2), dp(8))
                    })
                }
            }
        }

        updateBanner()
        updateComposerControls()
        scrollToBottom()
    }

    private fun buildUserBubble(text: String): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(dp(48), dp(6), 0, dp(10))
        }
        val bubble = TextView(this).apply {
            this.text = text
            typeface = sansRegular
            textSize = 15.5f
            setTextColor(Palette.FG)
            setTextIsSelectable(true)
            background = roundedBg(Palette.SURFACE, dpF(18f), Palette.BORDER, dp(1))
            setPadding(dp(15), dp(10), dp(15), dp(10))
        }
        row.addView(bubble, LinearLayout.LayoutParams(-2, -2))
        return row
    }

    private fun buildAssistantBlock(msg: ChatMessage, msgIndex: Int, isStreaming: Boolean): View {
        val block = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), dp(8), dp(10))
        }

        if (isStreaming) {
            val sparkle = ImageView(this).apply {
                setImageDrawable(Icons.sparkle(Palette.PINK))
            }
            streamingSparkle = sparkle
            block.addView(sparkle, LinearLayout.LayoutParams(dp(26), dp(26)).apply { bottomMargin = dp(8) })
            startSparkleAnimation(sparkle)
        }

        val tv = TextView(this).apply {
            text = msg.text
            typeface = replyTypeface()
            textSize = 16.5f
            setLineSpacing(dpF(3f), 1.05f)
            setTextColor(Palette.FG)
            setTextIsSelectable(true)
            visibility = if (msg.text.isEmpty() && isStreaming) View.GONE else View.VISIBLE
        }
        if (isStreaming) streamingTextView = tv
        block.addView(tv, LinearLayout.LayoutParams(-1, -2))

        if (!isStreaming && msg.text.isNotEmpty()) {
            val actions = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(8), 0, 0)
            }
            actions.addView(smallActionIcon(Icons.copy(Palette.DIM)) {
                copyToClipboard(msg.text)
            })
            actions.addView(smallActionIcon(Icons.share(Palette.DIM)) {
                shareText(msg.text)
            })
            actions.addView(smallActionIcon(Icons.thumbUp(if (msg.feedback == 1) Palette.PINK else Palette.DIM)) {
                msg.feedback = if (msg.feedback == 1) 0 else 1
                if (!incognitoMode) store.saveChats()
                refreshChatView()
            })
            actions.addView(smallActionIcon(Icons.thumbDown(if (msg.feedback == -1) Palette.ERR else Palette.DIM)) {
                msg.feedback = if (msg.feedback == -1) 0 else -1
                if (!incognitoMode) store.saveChats()
                refreshChatView()
            })
            actions.addView(smallActionIcon(Icons.refresh(Palette.DIM)) {
                regenerateAt(msgIndex)
            })
            block.addView(actions)
        }

        return block
    }

    private fun startSparkleAnimation(view: ImageView) {
        sparkleAnimator?.cancel()
        sparkleAnimator = ObjectAnimator.ofFloat(view, View.ROTATION, 0f, 360f).apply {
            duration = 2200L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            start()
        }
    }

    private fun stopSparkleAnimation() {
        sparkleAnimator?.cancel()
        sparkleAnimator = null
        streamingSparkle = null
        streamingTextView = null
    }

    private fun updateBanner() {
        val row = chatBannerRow ?: return
        val label = chatBannerLabel ?: return
        val btn = chatBannerBtn ?: return

        val text = statusBannerText ?: when {
            model == null && installedModels().isEmpty() -> "Нет загруженных моделей на устройстве"
            model == null -> "Модель не выбрана"
            else -> null
        }

        if (text == null) {
            row.visibility = View.GONE
        } else {
            row.visibility = View.VISIBLE
            label.text = text
            btn.text = statusBannerAction ?: when {
                syncing -> "Стоп"
                installedModels().isEmpty() -> "Скачать"
                else -> "Выбрать"
            }
        }
    }

    private fun updateComposerControls() {
        chatModelPillText?.text = "${displayModelName(activeModelTag)} · ${store.effort.shortLabel}"
        val btn = chatActionBtn ?: return
        val hasText = !chatInput?.text.isNullOrBlank()
        when {
            busy -> {
                btn.setImageDrawable(Icons.stopSquare(Palette.FG))
                btn.background = circleRipple(Palette.SURFACE_ALT, Palette.BORDER, dp(1))
                btn.alpha = 1f
            }
            hasText -> {
                btn.setImageDrawable(Icons.sendArrow(Palette.BG))
                btn.background = circleRipple(Palette.PINK)
                btn.alpha = 1f
            }
            else -> {
                btn.setImageDrawable(Icons.sendArrow(Palette.DIM))
                btn.background = circleRipple(Palette.SURFACE_ALT)
                btn.alpha = 0.6f
            }
        }
    }

    private fun scrollToBottom() {
        chatScroll?.post { chatScroll?.fullScroll(ScrollView.FOCUS_DOWN) }
    }

    private fun onSendOrStop() {
        if (busy) {
            stop = true
            return
        }
        val prompt = chatInput?.text?.toString()?.trim().orEmpty()
        if (prompt.isEmpty()) return

        val m = model
        if (m == null) {
            Toast.makeText(this, "Сначала выбери или скачай модель", Toast.LENGTH_SHORT).show()
            openModelSheet()
            return
        }

        chatInput?.setText("")
        hideKeyboard()

        val chat = currentChat ?: ChatSession(
            title = prompt.take(36),
            projectId = activeProjectId
        ).also {
            currentChat = it
            if (!incognitoMode) {
                store.chats.add(0, it)
                store.saveChats()
            }
        }

        if (chat.messages.isEmpty()) {
            chat.title = prompt.take(38)
        }
        chat.messages.add(ChatMessage(role = "user", text = prompt))
        val assistantMsg = ChatMessage(role = "assistant", text = "")
        chat.messages.add(assistantMsg)
        chat.updatedAt = System.currentTimeMillis()
        if (!incognitoMode) store.saveChats()

        runGeneration(m, chat, prompt, assistantMsg)
    }

    private fun regenerateAt(assistantIndex: Int) {
        if (busy) return
        val m = model ?: run { openModelSheet(); return }
        val chat = currentChat ?: return
        val userMsg = chat.messages.subList(0, assistantIndex).lastOrNull { it.role == "user" } ?: return

        val assistantMsg = chat.messages[assistantIndex]
        assistantMsg.text = ""
        assistantMsg.feedback = 0
        chat.updatedAt = System.currentTimeMillis()
        if (!incognitoMode) store.saveChats()

        runGeneration(m, chat, userMsg.text, assistantMsg)
    }

    private fun runGeneration(m: Llm, chat: ChatSession, rawPrompt: String, target: ChatMessage) {
        busy = true
        stop = false
        refreshChatView()

        val projectInstructions = chat.projectId
            ?.let { id -> store.projects.find { it.id == id }?.instructions?.trim() }
            .orEmpty()
        val effectivePrompt = if (projectInstructions.isNotEmpty()) "$projectInstructions\n$rawPrompt" else rawPrompt
        val effort = store.effort

        thread {
            val sb = StringBuilder()
            try {
                m.generate(effectivePrompt, effort.temp, effort.maxTokens, { stop }) { piece ->
                    for (ch in piece) {
                        if (stop) break
                        sb.append(ch)
                        val snap = sb.toString().trimStart()
                        target.text = snap
                        ui {
                            streamingTextView?.let { tv ->
                                if (tv.visibility != View.VISIBLE) tv.visibility = View.VISIBLE
                                tv.text = snap
                            }
                            scrollToBottom()
                        }
                        Thread.sleep(10L)
                    }
                }
            } catch (e: Throwable) {
                target.text = "Ошибка генерации: ${e.message}"
            }

            if (target.text.isBlank()) {
                target.text = if (stop) "Генерация остановлена." else "…"
            }
            chat.updatedAt = System.currentTimeMillis()
            if (!incognitoMode) store.saveChats()

            ui {
                busy = false
                stop = false
                stopSparkleAnimation()
                refreshChatView()
                refreshDrawerRecents()
            }
        }
    }

    private fun startNewChat(projectId: String? = null) {
        if (busy) stop = true
        currentChat = null
        activeProjectId = projectId
        incognitoMode = false
        renderScreen(Screen.CHAT)
    }

    private fun openChat(chat: ChatSession) {
        if (busy) stop = true
        incognitoMode = false
        currentChat = chat
        activeProjectId = chat.projectId
        renderScreen(Screen.CHAT)
    }

    private fun showQuickActionsMenu(anchor: View) {
        val entries = listOf(
            MenuEntry("Проверить новые модели", Icons.refresh(Palette.PINK)) {
                syncReleases(autoDownloadFirst = false)
            },
            MenuEntry("Выбрать модель и режим", Icons.models(Palette.FG)) {
                openModelSheet()
            },
            MenuEntry("Новый чат", Icons.plus(Palette.FG)) {
                startNewChat(projectId = activeProjectId)
            }
        )
        showPopupMenu(anchor, null, entries, alignRight = false)
    }

    private fun showChatOverflowMenu(anchor: View) {
        val chat = currentChat ?: return
        val entries = listOf(
            MenuEntry("Поделиться", Icons.share(Palette.FG)) {
                val transcript = chat.messages.joinToString("\n\n") {
                    (if (it.role == "user") "Вы: " else "low-llm: ") + it.text
                }
                shareText(transcript)
            },
            MenuEntry("Переименовать", Icons.edit(Palette.FG)) {
                showRenameChatDialog(chat)
            },
            MenuEntry(if (chat.pinned) "Открепить" else "Закрепить", Icons.pin(if (chat.pinned) Palette.PINK else Palette.FG)) {
                chat.pinned = !chat.pinned
                if (!incognitoMode) store.saveChats()
                refreshDrawerRecents()
            },
            MenuEntry("Добавить в проект", Icons.projects(Palette.FG)) {
                showAssignProjectDialog(chat)
            },
            MenuEntry("Удалить", Icons.trash(Palette.ERR), danger = true) {
                store.chats.removeAll { it.id == chat.id }
                store.saveChats()
                startNewChat()
                refreshDrawerRecents()
            }
        )
        showPopupMenu(anchor, chat.title, entries)
    }

    // =========================================================================
    // ЭКРАН ПРОЕКТОВ
    // =========================================================================

    private fun buildProjectsScreen(): View {
        val frame = FrameLayout(this).apply { setBackgroundColor(Palette.BG) }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(8))
        }
        topBar.addView(iconButton(Icons.menu(Palette.FG), 42) { hapticTap(); openDrawer() })
        topBar.addView(TextView(this).apply {
            text = "Проекты"
            typeface = serifBold
            textSize = 20f
            setTextColor(Palette.FG)
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(0, -2, 1f))
        topBar.addView(iconButton(Icons.sliders(Palette.FG), 42) { anchor ->
            hapticTap()
            showProjectsFilterMenu(anchor)
        })
        root.addView(topBar)

        val listContainer = FrameLayout(this)

        fun renderProjectsList() {
            listContainer.removeAllViews()
            val filtered = store.projects.filter {
                it.archived == showArchivedProjects &&
                    (projectSearchQuery.isBlank() || it.name.contains(projectSearchQuery, ignoreCase = true))
            }.sortedByDescending { it.updatedAt }

            if (filtered.isEmpty()) {
                val empty = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setPadding(dp(36), 0, dp(36), dp(80))
                }
                empty.addView(ImageView(this).apply {
                    setImageDrawable(Icons.projects(Palette.DIM))
                }, LinearLayout.LayoutParams(dp(64), dp(64)))
                empty.addView(TextView(this).apply {
                    text = if (showArchivedProjects) "В архиве пока нет проектов."
                    else "Создай проект, чтобы объединить чаты с low-llm по одной теме и задать общий контекст."
                    typeface = sansRegular
                    textSize = 15f
                    setTextColor(Palette.DIM)
                    gravity = Gravity.CENTER
                    setPadding(0, dp(16), 0, 0)
                })
                listContainer.addView(empty, FrameLayout.LayoutParams(-1, -1))
            } else {
                val scroll = ScrollView(this)
                val list = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(16), dp(4), dp(16), dp(90))
                }
                for (p in filtered) {
                    val chatCount = store.chats.count { it.projectId == p.id }
                    val card = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        background = rippleBg(Palette.SURFACE, dpF(16f), Palette.BORDER, dp(1))
                        setPadding(dp(16), dp(14), dp(16), dp(14))
                        setOnClickListener {
                            hapticTap()
                            startNewChat(projectId = p.id)
                        }
                        setOnLongClickListener {
                            hapticTap()
                            showProjectItemDialog(p)
                            true
                        }
                    }
                    card.addView(TextView(this).apply {
                        text = p.name
                        typeface = sansBold
                        textSize = 16f
                        setTextColor(Palette.FG)
                    })
                    if (p.instructions.isNotBlank()) {
                        card.addView(TextView(this).apply {
                            text = p.instructions
                            typeface = sansRegular
                            textSize = 13f
                            setTextColor(Palette.DIM)
                            maxLines = 2
                            ellipsize = TextUtils.TruncateAt.END
                            setPadding(0, dp(4), 0, 0)
                        })
                    }
                    card.addView(TextView(this).apply {
                        text = "Чатов: $chatCount · Нажми, чтобы начать чат"
                        typeface = sansRegular
                        textSize = 12f
                        setTextColor(Palette.SOFT)
                        setPadding(0, dp(8), 0, 0)
                    })
                    list.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
                }
                scroll.addView(list)
                listContainer.addView(scroll, FrameLayout.LayoutParams(-1, -1))
            }
        }

        val searchBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBg(Palette.BG, dpF(12f), Palette.BORDER, dp(1))
            setPadding(dp(12), dp(4), dp(12), dp(4))
        }
        searchBox.addView(ImageView(this).apply {
            setImageDrawable(Icons.search(Palette.DIM))
        }, LinearLayout.LayoutParams(dp(20), dp(20)).apply { rightMargin = dp(10) })

        val searchInput = EditText(this).apply {
            setText(projectSearchQuery)
            hint = "Поиск проектов"
            typeface = sansRegular
            textSize = 15f
            setTextColor(Palette.FG)
            setHintTextColor(Palette.DIM)
            background = null
            isSingleLine = true
            setPadding(0, dp(8), 0, dp(8))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    projectSearchQuery = s?.toString().orEmpty()
                    renderProjectsList()
                }
            })
        }
        searchBox.addView(searchInput, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(searchBox, LinearLayout.LayoutParams(-1, -2).apply {
            setMargins(dp(16), dp(6), dp(16), dp(12))
        })

        renderProjectsList()
        root.addView(listContainer, LinearLayout.LayoutParams(-1, 0, 1f))
        frame.addView(root, FrameLayout.LayoutParams(-1, -1))

        val fab = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rippleBg(Palette.FG, dpF(26f))
            setPadding(dp(18), dp(12), dp(20), dp(12))
            elevation = dpF(6f)
            setOnClickListener {
                hapticTap()
                showCreateProjectDialog()
            }
        }
        fab.addView(ImageView(this).apply {
            setImageDrawable(Icons.plus(Palette.BG))
        }, LinearLayout.LayoutParams(dp(18), dp(18)).apply { rightMargin = dp(8) })
        fab.addView(TextView(this).apply {
            text = "Новый проект"
            typeface = sansBold
            textSize = 15f
            setTextColor(Palette.BG)
        })
        frame.addView(fab, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply {
            setMargins(0, 0, dp(18), dp(22))
        })

        return frame
    }

    private fun showProjectsFilterMenu(anchor: View) {
        val entries = listOf(
            MenuEntry(
                title = "Мои",
                icon = Icons.user(if (!showArchivedProjects) Palette.PINK else Palette.FG),
                selected = !showArchivedProjects
            ) {
                showArchivedProjects = false
                renderScreen(Screen.PROJECTS)
            },
            MenuEntry(
                title = "Архив",
                icon = Icons.archive(if (showArchivedProjects) Palette.PINK else Palette.FG),
                selected = showArchivedProjects
            ) {
                showArchivedProjects = true
                renderScreen(Screen.PROJECTS)
            }
        )
        showPopupMenu(anchor, null, entries)
    }

    // =========================================================================
    // ЭКРАН НАСТРОЕК
    // =========================================================================

    private fun buildSettingsScreen(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Palette.BG)
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(8))
        }
        topBar.addView(iconButton(Icons.menu(Palette.FG), 42) { hapticTap(); openDrawer() })
        topBar.addView(TextView(this).apply {
            text = "Настройки"
            typeface = serifBold
            textSize = 20f
            setTextColor(Palette.FG)
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(0, -2, 1f))
        topBar.addView(iconButton(Icons.info(Palette.FG), 42) { hapticTap(); showAboutDialog() })
        root.addView(topBar)

        val scroll = ScrollView(this).apply { overScrollMode = View.OVER_SCROLL_NEVER }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(32))
        }

        val accountCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBg(Palette.SURFACE, dpF(16f))
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        accountCard.addView(TextView(this).apply {
            text = "low-llm · локальный рантайм"
            typeface = sansBold
            textSize = 15.5f
            setTextColor(Palette.FG)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        accountCard.addView(TextView(this).apply {
            text = "Offline"
            typeface = sansBold
            textSize = 12f
            setTextColor(Palette.BG)
            background = roundedBg(Palette.FG, dpF(14f))
            setPadding(dp(12), dp(5), dp(12), dp(5))
        })
        content.addView(accountCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        val modelCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(Palette.SURFACE, dpF(16f), Palette.BORDER, dp(1))
            setPadding(dp(18), dp(18), dp(18), dp(18))
        }
        modelCard.addView(TextView(this).apply {
            text = if (model != null) displayModelName(activeModelTag) else "Модели low-llm"
            typeface = sansBold
            textSize = 17f
            setTextColor(Palette.FG)
        })
        modelCard.addView(TextView(this).apply {
            text = model?.info ?: "Скачай веса модели для работы без интернета."
            typeface = sansRegular
            textSize = 14f
            setTextColor(Palette.DIM)
            setPadding(0, dp(6), 0, dp(14))
        })
        val syncPill = TextView(this).apply {
            text = "Управление моделями"
            typeface = sansBold
            textSize = 14f
            setTextColor(Palette.BG)
            background = rippleBg(Palette.FG, dpF(20f))
            setPadding(dp(18), dp(10), dp(18), dp(10))
            setOnClickListener { hapticTap(); openModelSheet() }
        }
        modelCard.addView(syncPill, LinearLayout.LayoutParams(-2, -2))
        content.addView(modelCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })

        content.addView(settingsGroup(
            settingsRow(Icons.clock(Palette.FG), "Режим генерации (Effort)", "${store.effort.title} · ${store.effort.desc}") {
                showEffortDialog()
            },
            settingsRow(Icons.models(Palette.FG), "Проверить новые модели", "Установлено моделей: ${installedModels().size}") {
                syncReleases(autoDownloadFirst = false)
                Toast.makeText(this, "Проверяю релизы…", Toast.LENGTH_SHORT).show()
            }
        ), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })

        content.addView(settingsGroup(
            settingsRow(Icons.font(Palette.FG), "Шрифт ответов", store.fontStyle.title) {
                showFontDialog()
            }
        ), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })

        content.addView(settingsGroup(
            settingsSwitchRow(Icons.haptic(Palette.FG), "Виброотклик", store.haptics) { checked ->
                store.haptics = checked
                if (checked) hapticTap()
            },
            settingsSwitchRow(Icons.screen(Palette.FG), "Не выключать экран", store.keepScreenOn) { checked ->
                store.keepScreenOn = checked
                applyScreenOnFlag()
            }
        ), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })

        content.addView(settingsGroup(
            settingsRow(Icons.trash(Palette.ERR), "Очистить все чаты", null, titleColor = Palette.ERR) {
                AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                    .setTitle("Удалить все чаты?")
                    .setMessage("История переписок будет удалена с устройства. Скачанные модели останутся.")
                    .setPositiveButton("Удалить") { _, _ ->
                        store.chats.clear()
                        store.saveChats()
                        currentChat = null
                        refreshDrawerRecents()
                        Toast.makeText(this, "История очищена", Toast.LENGTH_SHORT).show()
                    }
                    .setNegativeButton("Отмена", null)
                    .show()
            }
        ))

        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        return root
    }

    private fun settingsGroup(vararg rows: View): View {
        val group = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(Palette.SURFACE, dpF(16f))
        }
        rows.forEachIndexed { i, row ->
            group.addView(row, LinearLayout.LayoutParams(-1, -2))
            if (i < rows.lastIndex) {
                group.addView(View(this).apply { setBackgroundColor(Palette.DIVIDER) }, LinearLayout.LayoutParams(-1, dp(1)))
            }
        }
        return group
    }

    private fun settingsRow(
        icon: android.graphics.drawable.Drawable,
        title: String,
        subtitle: String?,
        titleColor: Int = Palette.FG,
        onClick: () -> Unit
    ): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rippleBg(Color.TRANSPARENT, dpF(16f))
            setPadding(dp(16), dp(15), dp(16), dp(15))
            setOnClickListener { hapticTap(); onClick() }
        }
        row.addView(ImageView(this).apply { setImageDrawable(icon) }, LinearLayout.LayoutParams(dp(22), dp(22)).apply { rightMargin = dp(14) })
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(TextView(this).apply {
            text = title
            typeface = sansRegular
            textSize = 15.5f
            setTextColor(titleColor)
        })
        if (!subtitle.isNullOrEmpty()) {
            texts.addView(TextView(this).apply {
                text = subtitle
                typeface = sansRegular
                textSize = 13f
                setTextColor(Palette.DIM)
                setPadding(0, dp(2), 0, 0)
            })
        }
        row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        return row
    }

    private fun settingsSwitchRow(
        icon: android.graphics.drawable.Drawable,
        title: String,
        checked: Boolean,
        onChange: (Boolean) -> Unit
    ): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        row.addView(ImageView(this).apply { setImageDrawable(icon) }, LinearLayout.LayoutParams(dp(22), dp(22)).apply { rightMargin = dp(14) })
        row.addView(TextView(this).apply {
            text = title
            typeface = sansRegular
            textSize = 15.5f
            setTextColor(Palette.FG)
        }, LinearLayout.LayoutParams(0, -2, 1f))

        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        val sw = Switch(this).apply {
            isChecked = checked
            thumbTintList = ColorStateList(states, intArrayOf(Palette.FG, Palette.DIM))
            trackTintList = ColorStateList(states, intArrayOf(Palette.PINK, Palette.BORDER))
            setOnCheckedChangeListener { _, isChecked -> onChange(isChecked) }
        }
        row.addView(sw)
        return row
    }

    // =========================================================================
    // ШТОРКА НАВИГАЦИИ / DRAWER
    // =========================================================================

    private fun buildDrawerOverlay() {
        drawerScrim = View(this).apply {
            setBackgroundColor(Palette.SCRIM)
            visibility = View.GONE
            alpha = 0f
            setOnClickListener { closeDrawer() }
        }
        rootFrame.addView(drawerScrim, FrameLayout.LayoutParams(-1, -1))

        val drawerWidth = (resources.displayMetrics.widthPixels * 0.82f).toInt().coerceAtMost(dp(330))
        drawerPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Palette.DRAWER_BG)
            visibility = View.GONE
            translationX = -drawerWidth.toFloat()
            isClickable = true
            setPadding(dp(18), dp(20), dp(18), dp(18))
        }

        val brandRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(18))
        }
        brandRow.addView(TextView(this).apply {
            text = "low-llm"
            typeface = serifBold
            textSize = 28f
            setTextColor(Palette.FG)
        })
        brandRow.addView(ImageView(this).apply {
            setImageDrawable(Icons.sparkle(Palette.PINK))
        }, LinearLayout.LayoutParams(dp(18), dp(18)).apply { leftMargin = dp(8) })
        drawerPanel.addView(brandRow)

        drawerPanel.addView(drawerNavItem(Icons.chats(Palette.FG), "Чаты") {
            closeDrawer()
            renderScreen(Screen.CHAT)
        })
        drawerPanel.addView(drawerNavItem(Icons.projects(Palette.FG), "Проекты") {
            closeDrawer()
            renderScreen(Screen.PROJECTS)
        })
        drawerPanel.addView(drawerNavItem(Icons.models(Palette.FG), "Модели") {
            closeDrawer()
            openModelSheet()
        })

        drawerPanel.addView(View(this).apply { setBackgroundColor(Palette.DIVIDER) }, LinearLayout.LayoutParams(-1, dp(1)).apply {
            topMargin = dp(12); bottomMargin = dp(12)
        })

        drawerPanel.addView(TextView(this).apply {
            text = "Недавние"
            typeface = sansBold
            textSize = 13f
            setTextColor(Palette.DIM)
            setPadding(dp(4), 0, dp(4), dp(8))
        })

        val recentsScroll = ScrollView(this).apply { overScrollMode = View.OVER_SCROLL_NEVER }
        drawerRecentsList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        recentsScroll.addView(drawerRecentsList)
        drawerPanel.addView(recentsScroll, LinearLayout.LayoutParams(-1, 0, 1f))

        val bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, 0)
        }
        val avatarBtn = TextView(this).apply {
            text = "L"
            typeface = sansBold
            textSize = 16f
            setTextColor(Palette.BG)
            gravity = Gravity.CENTER
            background = circleRipple(Palette.PINK)
            setOnClickListener {
                hapticTap()
                closeDrawer()
                renderScreen(Screen.SETTINGS)
            }
        }
        bottomBar.addView(avatarBtn, LinearLayout.LayoutParams(dp(42), dp(42)))

        bottomBar.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))

        val newChatPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rippleBg(Palette.FG, dpF(22f))
            setPadding(dp(16), dp(10), dp(18), dp(10))
            setOnClickListener {
                hapticTap()
                closeDrawer()
                startNewChat()
            }
        }
        newChatPill.addView(ImageView(this).apply {
            setImageDrawable(Icons.plus(Palette.BG))
        }, LinearLayout.LayoutParams(dp(16), dp(16)).apply { rightMargin = dp(7) })
        newChatPill.addView(TextView(this).apply {
            text = "Новый чат"
            typeface = sansBold
            textSize = 14.5f
            setTextColor(Palette.BG)
        })
        bottomBar.addView(newChatPill)
        drawerPanel.addView(bottomBar)

        rootFrame.addView(drawerPanel, FrameLayout.LayoutParams(drawerWidth, -1, Gravity.START))
    }

    private fun drawerNavItem(icon: android.graphics.drawable.Drawable, label: String, onClick: () -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rippleBg(Color.TRANSPARENT, dpF(12f))
            setPadding(dp(6), dp(11), dp(6), dp(11))
            setOnClickListener { hapticTap(); onClick() }
        }
        row.addView(ImageView(this).apply { setImageDrawable(icon) }, LinearLayout.LayoutParams(dp(22), dp(22)).apply { rightMargin = dp(14) })
        row.addView(TextView(this).apply {
            text = label
            typeface = sansRegular
            textSize = 16f
            setTextColor(Palette.FG)
        })
        return row
    }

    private fun refreshDrawerRecents() {
        drawerRecentsList.removeAllViews()
        val list = store.sortedChats()
        if (list.isEmpty()) {
            drawerRecentsList.addView(TextView(this).apply {
                text = "Пока нет сохранённых чатов"
                typeface = sansRegular
                textSize = 13.5f
                setTextColor(Palette.DIM)
                setPadding(dp(4), dp(8), dp(4), dp(8))
            })
            return
        }
        for (chat in list) {
            val isCurrent = currentChat?.id == chat.id && !incognitoMode
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = rippleBg(if (isCurrent) Palette.SURFACE else Color.TRANSPARENT, dpF(10f))
                setPadding(dp(8), dp(10), dp(8), dp(10))
                setOnClickListener {
                    hapticTap()
                    closeDrawer()
                    openChat(chat)
                }
                setOnLongClickListener {
                    hapticTap()
                    showRenameChatDialog(chat)
                    true
                }
            }
            row.addView(TextView(this).apply {
                text = if (chat.pinned) "★" else "○"
                textSize = 12f
                setTextColor(if (chat.pinned) Palette.PINK else Palette.DIM)
                setPadding(0, 0, dp(10), 0)
            })
            row.addView(TextView(this).apply {
                text = chat.title
                typeface = if (isCurrent) sansBold else sansRegular
                textSize = 14.5f
                setTextColor(if (isCurrent) Palette.PINK else Palette.FG)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(0, -2, 1f))
            drawerRecentsList.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(2) })
        }
    }

    private fun openDrawer() {
        if (drawerOpen) return
        drawerOpen = true
        refreshDrawerRecents()
        drawerScrim.visibility = View.VISIBLE
        drawerPanel.visibility = View.VISIBLE
        drawerScrim.animate().alpha(1f).setDuration(200).start()
        drawerPanel.animate().translationX(0f).setDuration(220).setInterpolator(DecelerateInterpolator()).start()
    }

    private fun closeDrawer() {
        if (!drawerOpen) return
        drawerOpen = false
        val w = drawerPanel.width.toFloat().takeIf { it > 0f } ?: dpF(320f)
        drawerScrim.animate().alpha(0f).setDuration(180).withEndAction { drawerScrim.visibility = View.GONE }.start()
        drawerPanel.animate().translationX(-w).setDuration(200).setInterpolator(DecelerateInterpolator())
            .withEndAction { drawerPanel.visibility = View.GONE }.start()
    }

    // =========================================================================
    // ШТОРКА ВЫБОРА МОДЕЛИ / SELECT MODEL
    // =========================================================================

    private fun buildModelSheetOverlay() {
        sheetScrim = View(this).apply {
            setBackgroundColor(Palette.SCRIM)
            visibility = View.GONE
            alpha = 0f
            setOnClickListener { closeModelSheet() }
        }
        rootFrame.addView(sheetScrim, FrameLayout.LayoutParams(-1, -1))

        sheetPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = topRoundedBg(Palette.BG, dpF(24f))
            visibility = View.GONE
            isClickable = true
            setPadding(dp(16), dp(14), dp(16), dp(22))
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(14))
        }
        header.addView(iconButton(Icons.close(Palette.FG), 38) { closeModelSheet() })
        header.addView(TextView(this).apply {
            text = "Выбор модели"
            typeface = sansBold
            textSize = 18f
            setTextColor(Palette.FG)
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(View(this), LinearLayout.LayoutParams(dp(38), dp(38)))
        sheetPanel.addView(header)

        val scroll = ScrollView(this).apply { overScrollMode = View.OVER_SCROLL_NEVER }
        sheetContent = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(sheetContent)
        sheetPanel.addView(scroll, LinearLayout.LayoutParams(-1, -2))

        val maxH = (resources.displayMetrics.heightPixels * 0.78f).toInt()
        rootFrame.addView(sheetPanel, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
            topMargin = resources.displayMetrics.heightPixels - maxH
        })
    }

    private fun refreshModelSheet() {
        sheetContent.removeAllViews()
        val installed = installedModels()
        val installedTags = installed.map { it.name }.toSet()

        val modelsCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(Palette.SURFACE, dpF(16f))
        }

        if (installed.isEmpty() && remoteReleases.isEmpty()) {
            modelsCard.addView(TextView(this).apply {
                text = if (syncing) "Загружаю список релизов…" else "Модели не найдены. Нажми «Проверить новые модели» ниже."
                typeface = sansRegular
                textSize = 14f
                setTextColor(Palette.DIM)
                setPadding(dp(16), dp(18), dp(16), dp(18))
            })
        } else {
            var count = 0
            for (dir in installed) {
                if (count++ > 0) modelsCard.addView(dividerView())
                val isSelected = dir.name == activeModelTag && model != null
                modelsCard.addView(modelRow(
                    title = displayModelName(dir.name),
                    badge = "Локально",
                    subtitle = if (isSelected) (model?.info ?: "Активна") else "Готова к запуску без интернета",
                    selected = isSelected,
                    onClick = {
                        closeModelSheet()
                        loadLocalModel(dir)
                    }
                ))
            }
            for (rel in remoteReleases) {
                if (rel.tag in installedTags) continue
                if (count++ > 0) modelsCard.addView(dividerView())
                val mb = if (rel.sizeBytes > 0) "${rel.sizeBytes / 1_000_000} МБ · " else ""
                modelsCard.addView(modelRow(
                    title = displayModelName(rel.tag),
                    badge = "Скачать",
                    subtitle = "${mb}Загрузить с ${if (rel.gguf) "Hugging Face" else "GitHub"}",
                    selected = false,
                    onClick = {
                        closeModelSheet()
                        downloadSingleRelease(rel)
                    }
                ))
            }
        }
        sheetContent.addView(modelsCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        val effortCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rippleBg(Palette.SURFACE, dpF(16f))
            setPadding(dp(14), dp(14), dp(14), dp(14))
            setOnClickListener {
                hapticTap()
                showEffortDialog()
            }
        }
        val effortIconWrap = ImageView(this).apply {
            setImageDrawable(Icons.clock(Palette.FG))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = circleRipple(Palette.SURFACE_ALT)
        }
        effortCard.addView(effortIconWrap, LinearLayout.LayoutParams(dp(40), dp(40)).apply { rightMargin = dp(14) })
        val effortTexts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        effortTexts.addView(TextView(this).apply {
            text = "Режим (Effort)"
            typeface = sansBold
            textSize = 15.5f
            setTextColor(Palette.FG)
        })
        effortTexts.addView(TextView(this).apply {
            text = store.effort.title
            typeface = sansRegular
            textSize = 14f
            setTextColor(Palette.PINK)
        })
        effortCard.addView(effortTexts, LinearLayout.LayoutParams(0, -2, 1f))
        effortCard.addView(ImageView(this).apply { setImageDrawable(Icons.chevronRight(Palette.DIM)) }, LinearLayout.LayoutParams(dp(20), dp(20)))
        sheetContent.addView(effortCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        val syncCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rippleBg(Palette.SURFACE, dpF(16f))
            setPadding(dp(14), dp(14), dp(14), dp(14))
            setOnClickListener {
                hapticTap()
                syncReleases(autoDownloadFirst = installed.isEmpty())
            }
        }
        val moreIconWrap = ImageView(this).apply {
            setImageDrawable(Icons.dotsHorizontal(Palette.FG))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = circleRipple(Palette.SURFACE_ALT)
        }
        syncCard.addView(moreIconWrap, LinearLayout.LayoutParams(dp(40), dp(40)).apply { rightMargin = dp(14) })
        syncCard.addView(TextView(this).apply {
            text = if (syncing) "Синхронизация…" else "Проверить новые модели"
            typeface = sansBold
            textSize = 15.5f
            setTextColor(Palette.FG)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        syncCard.addView(ImageView(this).apply { setImageDrawable(Icons.chevronRight(Palette.DIM)) }, LinearLayout.LayoutParams(dp(20), dp(20)))
        sheetContent.addView(syncCard)
    }

    private fun modelRow(
        title: String,
        badge: String,
        subtitle: String,
        selected: Boolean,
        onClick: () -> Unit
    ): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rippleBg(Color.TRANSPARENT, dpF(14f))
            setPadding(dp(16), dp(14), dp(16), dp(14))
            setOnClickListener { hapticTap(); onClick() }
        }
        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(TextView(this).apply {
            text = title
            typeface = sansBold
            textSize = 16f
            setTextColor(if (selected) Palette.PINK else Palette.FG)
        })
        titleRow.addView(TextView(this).apply {
            text = badge
            typeface = sansBold
            textSize = 11f
            setTextColor(if (badge == "Скачать") Palette.SOFT else Palette.PINK)
            background = roundedBg(Palette.PINK_SOFT_BG, dpF(10f))
            setPadding(dp(8), dp(2), dp(8), dp(2))
        }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) })
        left.addView(titleRow)

        left.addView(TextView(this).apply {
            text = subtitle
            typeface = sansRegular
            textSize = 13.5f
            setTextColor(if (selected) Palette.SOFT else Palette.DIM)
            setPadding(0, dp(3), 0, 0)
        })
        row.addView(left, LinearLayout.LayoutParams(0, -2, 1f))

        if (selected) {
            row.addView(ImageView(this).apply { setImageDrawable(Icons.check(Palette.PINK)) }, LinearLayout.LayoutParams(dp(22), dp(22)))
        }
        return row
    }

    private fun openModelSheet() {
        if (sheetOpen) return
        sheetOpen = true
        refreshModelSheet()
        sheetScrim.visibility = View.VISIBLE
        sheetPanel.visibility = View.VISIBLE
        sheetPanel.translationY = dpF(420f)
        sheetScrim.animate().alpha(1f).setDuration(180).start()
        sheetPanel.animate().translationY(0f).setDuration(240).setInterpolator(DecelerateInterpolator()).start()
    }

    private fun closeModelSheet() {
        if (!sheetOpen) return
        sheetOpen = false
        sheetScrim.animate().alpha(0f).setDuration(160).withEndAction { sheetScrim.visibility = View.GONE }.start()
        sheetPanel.animate().translationY(dpF(420f)).setDuration(180).setInterpolator(DecelerateInterpolator())
            .withEndAction { sheetPanel.visibility = View.GONE }.start()
    }

    // =========================================================================
    // ЗАГРУЗКА И СИНХРОНИЗАЦИЯ МОДЕЛЕЙ
    // =========================================================================

    private fun bootstrapModels() {
        val installed = installedModels()
        if (installed.isNotEmpty()) {
            val saved = store.lastModelTag
            val chosen = installed.find { it.name == saved } ?: installed.first()
            loadLocalModel(chosen)
            syncReleases(autoDownloadFirst = false)
        } else {
            syncReleases(autoDownloadFirst = true)
        }
    }

    private fun loadLocalModel(dir: File) {
        if (busy) {
            Toast.makeText(this, "Дождись завершения генерации", Toast.LENGTH_SHORT).show()
            return
        }
        statusBannerText = "Загружаю ${displayModelName(dir.name)}…"
        statusBannerAction = ""
        updateBanner()

        thread {
            try {
                val loaded = openModel(dir)
                ui {
                    val old = model
                    if (old != null) thread { old.close() }
                    model = loaded
                    activeModelTag = dir.name
                    store.lastModelTag = dir.name
                    statusBannerText = null
                    statusBannerAction = null
                    updateBanner()
                    updateComposerControls()
                    if (sheetOpen) refreshModelSheet()
                }
            } catch (e: Throwable) {
                ui {
                    statusBannerText = "Ошибка загрузки: ${e.message}"
                    statusBannerAction = "Выбрать"
                    updateBanner()
                }
            }
        }
    }

    private fun syncReleases(autoDownloadFirst: Boolean) {
        if (syncing) return
        syncing = true
        stop = false
        if (autoDownloadFirst) {
            statusBannerText = "Проверяю новые модели…"
            statusBannerAction = "Стоп"
            updateBanner()
        }
        if (sheetOpen) refreshModelSheet()

        thread {
            try {
                val hub = runCatching { fetchHubModels() }
                val git = runCatching { fetchGithubReleases() }
                if (hub.isFailure && git.isFailure) throw hub.exceptionOrNull()!!
                // если один источник недоступен, оставляем то, что знали о нём раньше
                val parsed = (hub.getOrElse { remoteReleases.filter { it.gguf } } +
                    git.getOrElse { remoteReleases.filter { !it.gguf } })
                    .sortedByDescending { versionKey(it.tag) }
                remoteReleases = parsed
                ui { if (sheetOpen) refreshModelSheet() }

                if (autoDownloadFirst && installedModels().isEmpty() && parsed.isNotEmpty() && !stop) {
                    val newest = parsed.first()
                    if (newest.sizeBytes <= AUTO_DOWNLOAD_LIMIT) downloadReleaseSync(newest)
                    else ui {
                        statusBannerText = "Есть ${displayModelName(newest.tag)}, ${newest.sizeBytes / 1_000_000} МБ"
                        statusBannerAction = "Выбрать"
                        updateBanner()
                    }
                } else {
                    ui {
                        if (autoDownloadFirst && parsed.isEmpty()) {
                            statusBannerText = "Модели не найдены"
                            statusBannerAction = "Повтор"
                        } else if (model != null) {
                            statusBannerText = null
                            statusBannerAction = null
                        }
                        updateBanner()
                    }
                }
            } catch (e: Throwable) {
                ui {
                    if (autoDownloadFirst || model == null) {
                        statusBannerText = "Нет связи: ${e.message}"
                        statusBannerAction = "Повтор"
                        updateBanner()
                    }
                }
            } finally {
                syncing = false
                ui {
                    if (sheetOpen) refreshModelSheet()
                    updateBanner()
                }
            }
        }
    }

    private fun httpText(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000
        c.readTimeout = 30000
        return c.inputStream.bufferedReader().use { it.readText() }
    }

    /** Все репозитории автора с "Low-LLM" в имени, где есть .gguf и bpe.json. */
    private fun fetchHubModels(): List<RemoteRelease> {
        val list = JSONArray(httpText("$HF/api/models?author=$HF_AUTHOR&limit=100"))
        return (0 until list.length()).mapNotNull { i ->
            val id = list.getJSONObject(i).getString("id")
            val name = id.substringAfter('/')
            if (!name.contains("low-llm", ignoreCase = true)) return@mapNotNull null
            // один сломанный репозиторий не должен прятать остальные
            runCatching {
                val tree = JSONArray(httpText("$HF/api/models/$id/tree/main"))
                val files = (0 until tree.length()).map { tree.getJSONObject(it) }
                    .associate { it.getString("path") to it.optLong("size", 0L) }
                val gguf = files.keys.filter { it.endsWith(".gguf") }
                    .minWithOrNull(compareBy<String> { !it.contains("sft", true) }.thenBy { files[it] })
                val bpe = files["bpe.json"]
                if (gguf == null || bpe == null) null
                else RemoteRelease(name, "$HF/$id/resolve/main/$gguf", "$HF/$id/resolve/main/bpe.json",
                    files.getValue(gguf) + bpe, gguf = true)
            }.getOrNull()
        }
    }

    private fun fetchGithubReleases(): List<RemoteRelease> {
        val releasesJson = JSONArray(httpText(API))
        val parsed = mutableListOf<RemoteRelease>()
        for (i in 0 until releasesJson.length()) {
            val r = releasesJson.getJSONObject(i)
            val tag = r.getString("tag_name")
            val assets = r.getJSONArray("assets")
            var ptUrl: String? = null
            var bpeUrl: String? = null
            var size = 0L
            for (j in 0 until assets.length()) {
                val a = assets.getJSONObject(j)
                val n = a.getString("name")
                if (n.endsWith(".pt") && ptUrl == null) {
                    ptUrl = a.getString("browser_download_url")
                    size += a.optLong("size", 0L)
                } else if (n == "bpe.json") {
                    bpeUrl = a.getString("browser_download_url")
                    size += a.optLong("size", 0L)
                }
            }
            if (ptUrl != null && bpeUrl != null) parsed.add(RemoteRelease(tag, ptUrl, bpeUrl, size))
        }
        return parsed
    }

    private fun downloadSingleRelease(rel: RemoteRelease) {
        if (syncing) {
            Toast.makeText(this, "Уже идёт загрузка", Toast.LENGTH_SHORT).show()
            return
        }
        syncing = true
        stop = false
        thread {
            try {
                downloadReleaseSync(rel)
            } catch (e: Throwable) {
                ui {
                    statusBannerText = "Ошибка загрузки: ${e.message}"
                    statusBannerAction = "Выбрать"
                    updateBanner()
                }
            } finally {
                syncing = false
                ui {
                    if (sheetOpen) refreshModelSheet()
                    updateBanner()
                }
            }
        }
    }

    private fun downloadReleaseSync(rel: RemoteRelease) {
        val dir = File(modelsRoot, rel.tag).apply { mkdirs() }
        if (!File(dir, "ok").exists()) {
            ui {
                statusBannerText = "Скачиваю ${rel.tag}…"
                statusBannerAction = "Стоп"
                updateBanner()
            }
            val weights = File(dir, if (rel.gguf) "model.gguf" else "model.pt")
            downloadFile(rel.bpeUrl, File(dir, "bpe.json"), rel.tag)
            downloadFile(rel.ptUrl, weights, rel.tag)
            if (!rel.gguf) {
                ui {
                    statusBannerText = "Распаковываю ${rel.tag}…"
                    statusBannerAction = ""
                    updateBanner()
                }
                Pt.unpack(weights, dir)
                weights.delete()
            }
            File(dir, "ok").createNewFile()
        }
        ui {
            statusBannerText = null
            statusBannerAction = null
            updateBanner()
            loadLocalModel(dir)
        }
    }

    private fun downloadFile(url: String, to: File, tag: String) {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000
        c.readTimeout = 30000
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
                    if (done - shown > 1_500_000) {
                        shown = done
                        val totalMb = if (total > 0) " из ${total / 1_000_000} МБ" else " МБ"
                        ui {
                            statusBannerText = "↓ $tag: ${done / 1_000_000}$totalMb"
                            statusBannerAction = "Стоп"
                            updateBanner()
                        }
                    }
                }
                check(total < 0 || done == total) { "файл скачался не полностью" }
            }
        }
        part.renameTo(to)
    }

    // =========================================================================
    // ДИАЛОГИ И ВСПОМОГАТЕЛЬНЫЕ МЕНЮ
    // =========================================================================

    private data class MenuEntry(
        val title: String,
        val icon: android.graphics.drawable.Drawable,
        val danger: Boolean = false,
        val selected: Boolean = false,
        val onClick: () -> Unit
    )

    private fun showPopupMenu(anchor: View, headerTitle: String?, entries: List<MenuEntry>, alignRight: Boolean = true) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(Palette.SURFACE_ALT, dpF(16f), Palette.BORDER, dp(1))
            setPadding(0, dp(8), 0, dp(8))
            elevation = dpF(12f)
        }
        val popup = PopupWindow(box, dp(224), ViewGroup.LayoutParams.WRAP_CONTENT, true).apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            isOutsideTouchable = true
        }

        if (!headerTitle.isNullOrBlank()) {
            box.addView(TextView(this).apply {
                text = headerTitle
                typeface = sansRegular
                textSize = 13f
                setTextColor(Palette.DIM)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(dp(16), dp(6), dp(16), dp(10))
            })
        }

        for (e in entries) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = rippleBg(Color.TRANSPARENT, dpF(8f))
                setPadding(dp(16), dp(11), dp(16), dp(11))
                setOnClickListener {
                    hapticTap()
                    popup.dismiss()
                    e.onClick()
                }
            }
            row.addView(ImageView(this).apply { setImageDrawable(e.icon) }, LinearLayout.LayoutParams(dp(20), dp(20)).apply { rightMargin = dp(12) })
            row.addView(TextView(this).apply {
                text = e.title
                typeface = if (e.selected) sansBold else sansRegular
                textSize = 15f
                setTextColor(when {
                    e.danger -> Palette.ERR
                    e.selected -> Palette.PINK
                    else -> Palette.FG
                })
            }, LinearLayout.LayoutParams(0, -2, 1f))
            if (e.selected) {
                row.addView(ImageView(this).apply { setImageDrawable(Icons.check(Palette.PINK)) }, LinearLayout.LayoutParams(dp(18), dp(18)))
            }
            box.addView(row)
        }

        val xOff = if (alignRight) -dp(170) else 0
        popup.showAsDropDown(anchor, xOff, dp(6))
    }

    private fun showEffortDialog() {
        val levels = EffortLevel.entries.toTypedArray()
        val labels = levels.map { "${it.title} — ${it.desc}" }.toTypedArray()
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Режим генерации (Effort)")
            .setSingleChoiceItems(labels, levels.indexOf(store.effort)) { d, which ->
                store.effort = levels[which]
                updateComposerControls()
                if (sheetOpen) refreshModelSheet()
                if (currentScreen == Screen.SETTINGS) renderScreen(Screen.SETTINGS)
                d.dismiss()
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun showFontDialog() {
        val styles = FontStyle.entries.toTypedArray()
        val labels = styles.map { it.title }.toTypedArray()
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Шрифт ответов")
            .setSingleChoiceItems(labels, styles.indexOf(store.fontStyle)) { d, which ->
                store.fontStyle = styles[which]
                if (currentScreen == Screen.SETTINGS) renderScreen(Screen.SETTINGS)
                else refreshChatView()
                d.dismiss()
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun showRenameChatDialog(chat: ChatSession) {
        val et = EditText(this).apply {
            setText(chat.title)
            setTextColor(Palette.FG)
            setHintTextColor(Palette.DIM)
            setSelection(text.length)
        }
        val wrap = FrameLayout(this).apply {
            setPadding(dp(20), dp(10), dp(20), 0)
            addView(et)
        }
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Переименовать чат")
            .setView(wrap)
            .setPositiveButton("Сохранить") { _, _ ->
                val v = et.text.toString().trim()
                if (v.isNotEmpty()) {
                    chat.title = v
                    if (!incognitoMode) store.saveChats()
                    refreshDrawerRecents()
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun showAssignProjectDialog(chat: ChatSession) {
        val active = store.projects.filter { !it.archived }
        if (active.isEmpty()) {
            Toast.makeText(this, "Сначала создай проект в разделе «Проекты»", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = arrayOf("Без проекта") + active.map { it.name }.toTypedArray()
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Добавить в проект")
            .setItems(labels) { _, which ->
                chat.projectId = if (which == 0) null else active[which - 1].id
                activeProjectId = chat.projectId
                if (!incognitoMode) store.saveChats()
                renderScreen(Screen.CHAT)
            }
            .show()
    }

    private fun showCreateProjectDialog() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), 0)
        }
        val nameEt = EditText(this).apply {
            hint = "Название проекта"
            setTextColor(Palette.FG)
            setHintTextColor(Palette.DIM)
        }
        val instrEt = EditText(this).apply {
            hint = "Контекст / инструкция (необязательно)"
            setTextColor(Palette.FG)
            setHintTextColor(Palette.DIM)
        }
        box.addView(nameEt)
        box.addView(instrEt)

        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Новый проект")
            .setView(box)
            .setPositiveButton("Создать") { _, _ ->
                val name = nameEt.text.toString().trim()
                if (name.isNotEmpty()) {
                    store.projects.add(0, ProjectItem(name = name, instructions = instrEt.text.toString().trim()))
                    store.saveProjects()
                    showArchivedProjects = false
                    renderScreen(Screen.PROJECTS)
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun showProjectItemDialog(p: ProjectItem) {
        val items = arrayOf(
            if (p.archived) "Вернуть из архива" else "В архив",
            "Удалить проект"
        )
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(p.name)
            .setItems(items) { _, which ->
                if (which == 0) {
                    p.archived = !p.archived
                } else {
                    store.projects.removeAll { it.id == p.id }
                    store.chats.filter { it.projectId == p.id }.forEach { it.projectId = null }
                    store.saveChats()
                }
                store.saveProjects()
                renderScreen(Screen.PROJECTS)
            }
            .show()
    }

    @Suppress("DEPRECATION")
    private fun showAboutDialog() {
        val pkg = packageManager.getPackageInfo(packageName, 0)
        val vCode = if (Build.VERSION.SDK_INT >= 28) pkg.longVersionCode else pkg.versionCode.toLong()
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("О приложении low-llm")
            .setMessage(
                "Версия: ${pkg.versionName} (build $vCode)\n" +
                    "Пакет: $packageName\n\n" +
                    "Локальный рантайм для мини-моделей Low-LLM на Android."
            )
            .setPositiveButton("OK", null)
            .show()
    }

    private fun copyToClipboard(text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("low-llm", text))
        Toast.makeText(this, "Скопировано", Toast.LENGTH_SHORT).show()
    }

    private fun shareText(text: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        startActivity(Intent.createChooser(intent, "Поделиться"))
    }

    private fun iconButton(icon: android.graphics.drawable.Drawable, sizeDp: Int, onClick: (View) -> Unit): ImageView =
        ImageView(this).apply {
            setImageDrawable(icon)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(9), dp(9), dp(9), dp(9))
            background = circleRipple(Color.TRANSPARENT)
            layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
            setOnClickListener { onClick(this) }
        }

    private fun smallActionIcon(icon: android.graphics.drawable.Drawable, onClick: () -> Unit): ImageView =
        ImageView(this).apply {
            setImageDrawable(icon)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(7), dp(7), dp(7), dp(7))
            background = circleRipple(Color.TRANSPARENT)
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply { rightMargin = dp(4) }
            setOnClickListener { hapticTap(); onClick() }
        }

    private fun dividerView(): View = View(this).apply {
        setBackgroundColor(Palette.DIVIDER)
        layoutParams = LinearLayout.LayoutParams(-1, dp(1))
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            sheetOpen -> closeModelSheet()
            drawerOpen -> closeDrawer()
            currentScreen != Screen.CHAT -> renderScreen(Screen.CHAT)
            else -> super.onBackPressed()
        }
    }
}
