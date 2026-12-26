package app.lowllm

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

enum class EffortLevel(val title: String, val shortLabel: String, val temp: Float, val maxTokens: Int, val desc: String) {
    LOW("Низкий", "Low", 0.5f, 80, "Быстрые и короткие ответы"),
    MEDIUM("Средний", "Medium", 0.7f, 120, "Баланс скорости и длины"),
    HIGH("Высокий", "High", 0.85f, 200, "Более длинные и разнообразные ответы");

    companion object {
        fun fromName(name: String?): EffortLevel = entries.find { it.name == name } ?: MEDIUM
    }
}

enum class FontStyle(val title: String) {
    SERIF("Serif (как в Claude)"),
    DEFAULT("Системный Sans"),
    MONO("Go Mono (терминал)");

    companion object {
        fun fromName(name: String?): FontStyle = entries.find { it.name == name } ?: SERIF
    }
}

data class ChatMessage(
    val role: String, // "user" или "assistant"
    var text: String,
    var feedback: Int = 0, // -1 дизлайк, 0 нет, 1 лайк
    val timestamp: Long = System.currentTimeMillis()
)

data class ChatSession(
    val id: String = UUID.randomUUID().toString(),
    var title: String = "Новый чат",
    var projectId: String? = null,
    var pinned: Boolean = false,
    var updatedAt: Long = System.currentTimeMillis(),
    val messages: MutableList<ChatMessage> = mutableListOf()
)

data class ProjectItem(
    val id: String = UUID.randomUUID().toString(),
    var name: String,
    var instructions: String = "",
    var archived: Boolean = false,
    var updatedAt: Long = System.currentTimeMillis()
)

data class RemoteRelease(
    val tag: String,
    val ptUrl: String,
    val bpeUrl: String,
    val sizeBytes: Long,
    val gguf: Boolean = false
)

class AppStore(context: Context) {
    private val prefs = context.getSharedPreferences("lowllm_prefs", Context.MODE_PRIVATE)
    private val chatsFile = File(context.filesDir, "chats.json")
    private val projectsFile = File(context.filesDir, "projects.json")

    val chats = mutableListOf<ChatSession>()
    val projects = mutableListOf<ProjectItem>()

    init {
        loadProjects()
        loadChats()
    }

    var lastModelTag: String?
        get() = prefs.getString("last_model", null)
        set(v) { prefs.edit().putString("last_model", v).apply() }

    var effort: EffortLevel
        get() = EffortLevel.fromName(prefs.getString("effort", null))
        set(v) { prefs.edit().putString("effort", v.name).apply() }

    var fontStyle: FontStyle
        get() = FontStyle.fromName(prefs.getString("font_style", null))
        set(v) { prefs.edit().putString("font_style", v.name).apply() }

    var haptics: Boolean
        get() = prefs.getBoolean("haptics", true)
        set(v) { prefs.edit().putBoolean("haptics", v).apply() }

    var keepScreenOn: Boolean
        get() = prefs.getBoolean("keep_screen_on", true)
        set(v) { prefs.edit().putBoolean("keep_screen_on", v).apply() }

    fun sortedChats(): List<ChatSession> =
        chats.sortedWith(compareByDescending<ChatSession> { it.pinned }.thenByDescending { it.updatedAt })

    fun saveChats() {
        runCatching {
            val arr = JSONArray()
            for (c in chats) {
                val obj = JSONObject()
                obj.put("id", c.id)
                obj.put("title", c.title)
                obj.put("projectId", c.projectId ?: JSONObject.NULL)
                obj.put("pinned", c.pinned)
                obj.put("updatedAt", c.updatedAt)
                val msgs = JSONArray()
                for (m in c.messages) {
                    msgs.put(JSONObject().apply {
                        put("role", m.role)
                        put("text", m.text)
                        put("feedback", m.feedback)
                        put("timestamp", m.timestamp)
                    })
                }
                obj.put("messages", msgs)
                arr.put(obj)
            }
            chatsFile.writeText(arr.toString())
        }
    }

    private fun loadChats() {
        if (!chatsFile.exists()) return
        runCatching {
            val arr = JSONArray(chatsFile.readText())
            chats.clear()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val msgs = mutableListOf<ChatMessage>()
                val ma = o.optJSONArray("messages") ?: JSONArray()
                for (j in 0 until ma.length()) {
                    val mo = ma.getJSONObject(j)
                    msgs.add(
                        ChatMessage(
                            role = mo.optString("role", "user"),
                            text = mo.optString("text", ""),
                            feedback = mo.optInt("feedback", 0),
                            timestamp = mo.optLong("timestamp", 0L)
                        )
                    )
                }
                val pid = if (o.isNull("projectId")) null else o.optString("projectId", "").ifEmpty { null }
                chats.add(
                    ChatSession(
                        id = o.optString("id", UUID.randomUUID().toString()),
                        title = o.optString("title", "Чат"),
                        projectId = pid,
                        pinned = o.optBoolean("pinned", false),
                        updatedAt = o.optLong("updatedAt", System.currentTimeMillis()),
                        messages = msgs
                    )
                )
            }
        }
    }

    fun saveProjects() {
        runCatching {
            val arr = JSONArray()
            for (p in projects) {
                arr.put(JSONObject().apply {
                    put("id", p.id)
                    put("name", p.name)
                    put("instructions", p.instructions)
                    put("archived", p.archived)
                    put("updatedAt", p.updatedAt)
                })
            }
            projectsFile.writeText(arr.toString())
        }
    }

    private fun loadProjects() {
        if (!projectsFile.exists()) return
        runCatching {
            val arr = JSONArray(projectsFile.readText())
            projects.clear()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                projects.add(
                    ProjectItem(
                        id = o.optString("id", UUID.randomUUID().toString()),
                        name = o.optString("name", "Проект"),
                        instructions = o.optString("instructions", ""),
                        archived = o.optBoolean("archived", false),
                        updatedAt = o.optLong("updatedAt", System.currentTimeMillis())
                    )
                )
            }
        }
    }
}
