package com.example.wordbox

import android.app.Activity
import android.app.AlertDialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RemoteViews
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

// ==================== Hàm dùng chung ====================

// Mở hộp nhập từ, rồi mở màn hình kết quả
fun openLookupDialog(act: Activity) {
    val input = EditText(act)
    input.hint = "Nhập từ (Anh hoặc Việt)"
    AlertDialog.Builder(act)
        .setTitle("Tra từ khác")
        .setView(input)
        .setPositiveButton("Tra") { _, _ ->
            val q = input.text.toString().trim()
            if (q.isNotEmpty()) runLookupAndOpen(act, q)
        }
        .setNegativeButton("Hủy", null)
        .show()
}

fun runLookupAndOpen(act: Activity, q: String) {
    Thread {
        val res = Smart.lookup(act.applicationContext, q)
        val e = res.entry
        act.runOnUiThread {
            if (e == null) {
                Toast.makeText(act, "Không tra được. ${res.error}", Toast.LENGTH_LONG).show()
            } else {
                val i = Intent(act, ResultActivity::class.java)
                    .putExtra("word", e.matched)
                    .putExtra("body", e.fullText())
                act.startActivity(i)
            }
        }
    }.start()
}

// ==================== Màn hình chính ====================

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS", AnkiHelper.PERM), 1)

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(48, 48, 48, 48)

        val info = TextView(this)
        info.text = "WordBox: bấm 'Hiện ô tra từ', gõ từ (Anh hoặc Việt), rồi chạm vào thông báo để xem đầy đủ. " +
            "Cũng có thể thêm widget 'Tra từ' vào màn hình chính."
        info.textSize = 17f
        root.addView(info)

        val b1 = Button(this)
        b1.text = "Hiện ô tra từ"
        b1.setOnClickListener { WordReceiver.showPrompt(this) }
        root.addView(b1)

        val b3 = Button(this)
        b3.text = "Tra từ khác"
        b3.setOnClickListener { openLookupDialog(this) }
        root.addView(b3)

        val b2 = Button(this)
        b2.text = "Kiểm tra AnkiDroid"
        b2.setOnClickListener { checkAnki() }
        root.addView(b2)

        setContentView(root)
    }

    private fun checkAnki() {
        if (checkSelfPermission(AnkiHelper.PERM) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(AnkiHelper.PERM), 2)
            return
        }
        Thread {
            val r = AnkiHelper.listDecks(this)
            runOnUiThread {
                val list = r.value
                val msg = if (list == null) {
                    "Lỗi: ${r.error}"
                } else {
                    "Thấy ${list.size} bộ thẻ: " + list.joinToString { it.name }
                }
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            }
        }.start()
    }
}

// ==================== Màn hình kết quả đầy đủ ====================

class ResultActivity : Activity() {
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var word = ""
    private var body = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        word = intent.getStringExtra("word").orEmpty()
        body = intent.getStringExtra("body").orEmpty()

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(40, 40, 40, 40)

        val title = TextView(this)
        title.text = word
        title.textSize = 26f
        title.setTypeface(null, Typeface.BOLD)
        root.addView(title)

        val scroll = ScrollView(this)
        val content = TextView(this)
        content.text = body
        content.textSize = 17f
        content.setTextIsSelectable(true)
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL

        val speak = Button(this)
        speak.text = "Nghe"
        speak.setOnClickListener { speakWord() }
        row.addView(speak, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val add = Button(this)
        add.text = "Thêm vào Anki"
        add.setOnClickListener {
            val i = Intent(this, AddActivity::class.java)
                .putExtra("word", word)
                .putExtra("body", body)
            startActivity(i)
        }
        row.addView(add, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val other = Button(this)
        other.text = "Tra từ khác"
        other.setOnClickListener { openLookupDialog(this) }
        row.addView(other, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val close = Button(this)
        close.text = "Đóng"
        close.setOnClickListener { finish() }
        row.addView(close, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        root.addView(row)
        setContentView(root)

        tts = TextToSpeech(applicationContext) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (ttsReady) tts?.language = Locale.US
        }
    }

    private fun speakWord() {
        if (!ttsReady) {
            Toast.makeText(this, "Bộ đọc chưa sẵn sàng, thử lại sau 1 giây", Toast.LENGTH_SHORT).show()
            return
        }
        tts?.speak(word, TextToSpeech.QUEUE_FLUSH, null, "w")
    }

    override fun onDestroy() {
        tts?.shutdown()
        super.onDestroy()
    }
}

// ==================== Thêm vào Anki (màn hình trong suốt) ====================

class AddActivity : Activity() {
    private var word = ""
    private var body = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        word = intent.getStringExtra("word").orEmpty()
        body = intent.getStringExtra("body").orEmpty()
        if (checkSelfPermission(AnkiHelper.PERM) == PackageManager.PERMISSION_GRANTED) {
            start()
        } else {
            requestPermissions(arrayOf(AnkiHelper.PERM), 2)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            start()
        } else {
            fail("Chưa cấp quyền AnkiDroid nên không thêm được thẻ.")
        }
    }

    private fun start() {
        Thread {
            val dup = Dup.isDuplicate(this, word)
            val r = AnkiHelper.listDecks(this)
            val decks = r.value
            runOnUiThread {
                if (dup) {
                    fail("\"$word\" đã có trong Anki, không thêm lại.")
                } else if (decks == null) {
                    fail("Không đọc được bộ thẻ: ${r.error}")
                } else if (decks.isEmpty()) {
                    fail("AnkiDroid chưa có bộ thẻ nào.")
                } else {
                    showPicker(decks)
                }
            }
        }.start()
    }

    private fun showPicker(decks: List<AnkiHelper.Deck>) {
        val prefs = getSharedPreferences("prefs", MODE_PRIVATE)
        val lastId = prefs.getLong("last_deck", -1L)
        val sorted = decks.sortedByDescending { it.id == lastId }
        AlertDialog.Builder(this)
            .setTitle("Thêm \"$word\" vào bộ thẻ")
            .setItems(sorted.map { it.name }.toTypedArray()) { _, which ->
                val deck = sorted[which]
                prefs.edit().putLong("last_deck", deck.id).apply()
                addTo(deck)
            }
            .setOnCancelListener { finish() }
            .show()
    }

    private fun addTo(deck: AnkiHelper.Deck) {
        Thread {
            val r = AnkiHelper.addNote(this, deck.id, word, body)
            if (r.error == null) Dup.remember(this, word)
            runOnUiThread {
                val msg = if (r.error == null) {
                    "Đã thêm \"$word\" vào ${deck.name}"
                } else {
                    "Lỗi thêm thẻ: ${r.error}"
                }
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                finish()
            }
        }.start()
    }

    private fun fail(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        finish()
    }
}

// ==================== Chống thêm trùng ====================

object Dup {
    private const val PREFS = "added_words"
    private const val KEY = "words"

    fun norm(s: String): String = s.replace(Regex("<[^>]*>"), "").trim().lowercase()

    fun isDuplicate(ctx: Context, word: String): Boolean {
        val w = norm(word)
        val saved = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet(KEY, emptySet()).orEmpty()
        val viaAnki: Boolean? = try {
            val cursor = ctx.contentResolver.query(
                Uri.parse(AnkiHelper.BASE + "/notes"), null, null, null, null
            )
            if (cursor == null) null else cursor.use { c -> scan(c, w) }
        } catch (e: Exception) {
            null
        }
        return viaAnki ?: saved.contains(w)
    }

    private fun scan(c: Cursor, w: String): Boolean {
        val idx = c.getColumnIndex("flds")
        if (idx < 0) return false
        while (c.moveToNext()) {
            val front = (c.getString(idx) ?: "").split("\u001f")[0]
            if (norm(front) == w) return true
        }
        return false
    }

    fun remember(ctx: Context, word: String) {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val set = HashSet<String>(p.getStringSet(KEY, emptySet()).orEmpty())
        set.add(norm(word))
        p.edit().putStringSet(KEY, set).apply()
    }
}

// ==================== Thông báo và nhận từ ====================

class WordReceiver : BroadcastReceiver() {

    companion object {
        const val CHANNEL = "lookup"
        const val ACTION_LOOKUP = "com.example.wordbox.LOOKUP"
        const val ACTION_SPEAK = "com.example.wordbox.SPEAK"
        const val ACTION_SHOW = "com.example.wordbox.SHOW"
        const val KEY_TEXT = "word"
        const val NOTIF_ID = 1
        private const val REQ_SPEAK = 5
        private const val REQ_DETAIL = 4
        private const val REQ_ADD = 6

        fun ensureChannel(ctx: Context): NotificationManager {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Tra từ", NotificationManager.IMPORTANCE_HIGH)
            )
            return nm
        }

        fun showPrompt(ctx: Context) {
            ensureChannel(ctx).notify(
                NOTIF_ID,
                build(ctx, "Tra từ", "Bấm 'Tra từ khác' rồi gõ từ tiếng Anh hoặc tiếng Việt", null, null, null)
            )
        }

        private fun replyAction(ctx: Context): Notification.Action {
            val remote = RemoteInput.Builder(KEY_TEXT).setLabel("Nhập từ...").build()
            val intent = Intent(ctx, WordReceiver::class.java).setAction(ACTION_LOOKUP)
            val pi = PendingIntent.getBroadcast(
                ctx, 1, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            )
            return Notification.Action.Builder(
                Icon.createWithResource(ctx, android.R.drawable.ic_menu_search),
                "Tra từ khác", pi
            ).addRemoteInput(remote).build()
        }

        // Tối đa 3 nút: Tra từ khác, Nghe, Thêm vào Anki. Chạm thân thông báo mở màn hình đầy đủ.
        fun build(
            ctx: Context,
            title: String,
            summary: String,
            detail: Intent?,
            speak: String?,
            add: Intent?
        ): Notification {
            val b = Notification.Builder(ctx, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_search)
                .setContentTitle(title)
                .setContentText(summary.lineSequence().first())
                .setStyle(Notification.BigTextStyle().bigText(summary))
                .setOnlyAlertOnce(true)
                .addAction(replyAction(ctx))

            if (speak != null) {
                val spi = PendingIntent.getBroadcast(
                    ctx, REQ_SPEAK,
                    Intent(ctx, WordReceiver::class.java)
                        .setAction(ACTION_SPEAK)
                        .putExtra("word", speak),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                b.addAction(
                    Notification.Action.Builder(
                        Icon.createWithResource(ctx, android.R.drawable.ic_media_play),
                        "Nghe", spi
                    ).build()
                )
            }

            if (add != null) {
                val api = PendingIntent.getActivity(
                    ctx, REQ_ADD, add,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                b.addAction(
                    Notification.Action.Builder(
                        Icon.createWithResource(ctx, android.R.drawable.ic_input_add),
                        "Thêm vào Anki", api
                    ).build()
                )
            }

            if (detail != null) {
                val dpi = PendingIntent.getActivity(
                    ctx, REQ_DETAIL, detail,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                b.setContentIntent(dpi)
            }
            return b.build()
        }
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.action) {
            ACTION_LOOKUP -> handleLookup(ctx, intent)
            ACTION_SPEAK -> Speaker.say(ctx, intent.getStringExtra("word").orEmpty())
            ACTION_SHOW -> showPrompt(ctx)
        }
    }

    private fun handleLookup(ctx: Context, intent: Intent) {
        val word = RemoteInput.getResultsFromIntent(intent)
            ?.getCharSequence(KEY_TEXT)?.toString()?.trim().orEmpty()
        if (word.isEmpty()) {
            showPrompt(ctx)
            return
        }
        val pending = goAsync()
        Thread {
            try {
                val res = Smart.lookup(ctx, word)
                val entry = res.entry
                if (entry == null) {
                    ensureChannel(ctx).notify(
                        NOTIF_ID,
                        build(ctx, word, "Không tra được. ${res.error}", null, null, null)
                    )
                } else {
                    val full = entry.fullText()
                    val detail = Intent(ctx, ResultActivity::class.java)
                        .putExtra("word", entry.matched)
                        .putExtra("body", full)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    val add = Intent(ctx, AddActivity::class.java)
                        .putExtra("word", entry.matched)
                        .putExtra("body", full)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    ensureChannel(ctx).notify(
                        NOTIF_ID,
                        build(ctx, entry.matched, entry.summary(), detail, entry.matched, add)
                    )
                }
            } catch (e: Exception) {
                ensureChannel(ctx).notify(
                    NOTIF_ID,
                    build(ctx, word, "Lỗi: $e", null, null, null)
                )
            } finally {
                pending.finish()
            }
        }.start()
    }
}

// ==================== Widget trên màn hình chính ====================

class LookupWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        for (id in appWidgetIds) {
            val views = RemoteViews(context.packageName, R.layout.widget_layout)
            val intent = Intent(context, WordReceiver::class.java)
                .setAction(WordReceiver.ACTION_SHOW)
            val pi = PendingIntent.getBroadcast(
                context, 7, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_root, pi)
            appWidgetManager.updateAppWidget(id, views)
        }
    }
}

// ==================== Đọc to bằng giọng máy ====================

object Speaker {
    private var tts: TextToSpeech? = null
    private var ready = false
    private var pending: String? = null

    fun say(ctx: Context, text: String) {
        if (text.isEmpty()) return
        if (tts == null) {
            tts = TextToSpeech(ctx.applicationContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    tts?.language = Locale.US
                    ready = true
                    val p = pending
                    pending = null
                    if (p != null) tts?.speak(p, TextToSpeech.QUEUE_FLUSH, null, "w")
                } else {
                    Handler(Looper.getMainLooper()).post {
                        Toast.makeText(ctx, "Máy chưa có bộ đọc tiếng Anh", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
        if (ready) {
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "w")
        } else {
            pending = text
        }
    }
}

// ==================== Dữ liệu tra từ ====================

class Sense(val pos: String, val en: String) {
    var vi: String = ""
}

class Entry(
    val query: String,
    val matched: String,
    val phonetic: String,
    val senses: List<Sense>,
    val synonyms: List<String>
) {
    fun fullText(): String {
        val sb = StringBuilder()
        if (matched != query) sb.append("Kết quả cho \"$matched\" (bạn nhập \"$query\")\n")
        if (phonetic.isNotEmpty()) sb.append("/$phonetic/\n")
        senses.forEachIndexed { i, s ->
            val pos = if (s.pos.isNotEmpty()) "(${s.pos}) " else ""
            sb.append("\n${i + 1}. $pos${s.en}\n")
            if (s.vi.isNotEmpty()) sb.append("   VI: ${s.vi}\n")
        }
        if (synonyms.isNotEmpty()) sb.append("\nĐồng nghĩa: ${synonyms.joinToString(", ")}\n")
        return sb.toString().trim()
    }

    fun summary(): String {
        val sb = StringBuilder()
        if (phonetic.isNotEmpty()) sb.append("/$phonetic/\n")
        senses.take(2).forEachIndexed { i, s ->
            val pos = if (s.pos.isNotEmpty()) "(${s.pos}) " else ""
            sb.append("${i + 1}. $pos${s.en.take(100)}\n")
            if (s.vi.isNotEmpty()) sb.append("   VI: ${s.vi.take(80)}\n")
        }
        return sb.toString().trim()
    }
}

class LookupResult(val entry: Entry?, val error: String)

object Dictionary {
    private const val UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/124.0.0.0 Mobile Safari/537.36"
    private const val MAX_SENSES = 8

    fun lookup(input: String): LookupResult {
        val clean = input.trim().lowercase().replace(Regex("\\s+"), " ")
        if (clean.isEmpty()) return LookupResult(null, "Từ trống.")

        var lastError = ""
        for (cand in candidates(clean)) {
            try {
                val raw = get("https://api.dictionaryapi.dev/api/v2/entries/en/" + enc(cand)) ?: continue
                val entry = parse(clean, cand, raw)
                if (entry != null) return LookupResult(entry, "")
            } catch (e: Exception) {
                lastError = e.toString()
            }
        }
        val msg = if (lastError.isEmpty()) "Không có mục này trong từ điển." else "Lỗi mạng: $lastError"
        return LookupResult(null, msg)
    }

    // Dịch tiếng Việt sang tiếng Anh bằng MyMemory. Trả về null nếu không được.
    fun reverse(vi: String): String? {
        val out = mt(vi, "vi%7Cen").lowercase().trim().trimEnd('.', '!', '?')
        return out.takeIf { it.isNotEmpty() && it.length < 60 }
    }

    private fun parse(query: String, matched: String, raw: String): Entry? {
        val arr = JSONArray(raw)
        if (arr.length() == 0) return null
        val first = arr.getJSONObject(0)

        var phonetic = first.optString("phonetic", "").replace("/", "").trim()
        val phs = first.optJSONArray("phonetics")
        if (phonetic.isEmpty() && phs != null) {
            for (i in 0 until phs.length()) {
                val t = phs.getJSONObject(i).optString("text", "").replace("/", "").trim()
                if (t.isNotEmpty()) {
                    phonetic = t
                    break
                }
            }
        }

        val senses = mutableListOf<Sense>()
        val syn = LinkedHashSet<String>()
        val meanings = first.optJSONArray("meanings") ?: JSONArray()
        for (i in 0 until meanings.length()) {
            val m = meanings.getJSONObject(i)
            val pos = m.optString("partOfSpeech", "")
            val defs = m.optJSONArray("definitions") ?: JSONArray()
            var taken = 0
            for (j in 0 until defs.length()) {
                if (taken >= 2 || senses.size >= MAX_SENSES) break
                val d = defs.getJSONObject(j).optString("definition", "").trim()
                if (d.isNotEmpty()) {
                    senses.add(Sense(pos, d))
                    taken++
                }
            }
            val s = m.optJSONArray("synonyms") ?: JSONArray()
            for (j in 0 until minOf(4, s.length())) syn.add(s.getString(j))
        }
        if (senses.isEmpty()) return null

        val threads = senses.map { s -> Thread { s.vi = translate(s.en) }.also { it.start() } }
        threads.forEach { it.join(12_000) }

        return Entry(query, matched, phonetic, senses, syn.take(6))
    }

    private fun translate(text: String): String = mt(text, "en%7Cvi")

    // Gọi MyMemory. Lỗi thì trả chuỗi rỗng.
    fun mt(text: String, langpair: String): String {
        return try {
            val raw = get(
                "https://api.mymemory.translated.net/get?q=" +
                    enc(text.take(450)) + "&langpair=" + langpair
            ) ?: ""
            val out = JSONObject(raw).optJSONObject("responseData")
                ?.optString("translatedText", "")?.trim().orEmpty()
            if (out.contains("MYMEMORY WARNING", ignoreCase = true)) "" else out
        } catch (e: Exception) {
            ""
        }
    }

    // Thử lần lượt: nguyên bản, bỏ từng từ, bỏ đuôi -s/-es/-ed/-ing
    private fun candidates(s: String): List<String> {
        val out = LinkedHashSet<String>()
        out.add(s)
        val words = s.split(" ")
        if (words.size > 1) {
            for (i in words.indices) {
                out.add(words.filterIndexed { j, _ -> j != i }.joinToString(" "))
            }
        }
        for (stem in stems(words.last())) {
            out.add((words.dropLast(1) + stem).joinToString(" "))
        }
        out.remove("")
        return out.toList()
    }

    private fun stems(w: String): List<String> {
        val r = mutableListOf<String>()
        if (w.endsWith("ies") && w.length > 4) r.add(w.dropLast(3) + "y")
        if (w.endsWith("es") && w.length > 3) r.add(w.dropLast(2))
        if (w.endsWith("s") && w.length > 3) r.add(w.dropLast(1))
        if (w.endsWith("ed") && w.length > 4) {
            r.add(w.dropLast(2))
            r.add(w.dropLast(1))
        }
        if (w.endsWith("ing") && w.length > 5) {
            r.add(w.dropLast(3))
            r.add(w.dropLast(3) + "e")
        }
        return r
    }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    // Trả về null nếu 404. Ném lỗi với mã khác.
    private fun get(url: String): String? {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "GET"
            conn.connectTimeout = 8_000
            conn.readTimeout = 8_000
            conn.setRequestProperty("User-Agent", UA)
            conn.setRequestProperty("Accept", "application/json")
            val code = conn.responseCode
            if (code == 404) return null
            if (code != 200) throw IllegalStateException("HTTP $code")
            return conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }
}

// ==================== Tra thông minh: Anh, Việt (deck Anh trước), dịch ngược ====================

object Smart {
    private val VI_CHARS = Regex(
        "[àáạảãâầấậẩẫăằắặẳẵèéẹẻẽêềếệểễìíịỉĩòóọỏõôồốộổỗơờớợởỡùúụủũưừứựửữỳýỵỷỹđ]",
        RegexOption.IGNORE_CASE
    )

    fun hasVi(s: String): Boolean = VI_CHARS.containsMatchIn(s)

    fun lookup(ctx: Context, input: String): LookupResult {
        val q = input.trim().lowercase().replace(Regex("\\s+"), " ")
        if (q.isEmpty()) return LookupResult(null, "Từ trống.")
        val vi = hasVi(q)

        var dictError = ""
        if (!vi) {
            val en = Dictionary.lookup(q)
            if (en.entry != null) return en
            dictError = en.error
        }

        // Tìm trong deck Anh theo nghĩa tiếng Việt
        val fromDeck = findEnglish(ctx, q)
        if (fromDeck != null) {
            val e = Dictionary.lookup(fromDeck).entry
            if (e != null) return LookupResult(withQuery(e, q), "")
            val fallback = Entry(
                q, fromDeck, "", listOf(Sense("", "Từ đã có trong deck Anh")), emptyList()
            )
            return LookupResult(fallback, "")
        }

        // Dịch ngược bằng máy
        if (vi) {
            val en = Dictionary.reverse(q)
            if (en != null) {
                val e = Dictionary.lookup(en).entry
                if (e != null) return LookupResult(withQuery(e, q), "")
                return LookupResult(
                    Entry(q, en, "", listOf(Sense("", "Dịch máy: $en")), emptyList()), ""
                )
            }
            return LookupResult(null, "Không tìm được nghĩa tiếng Anh cho \"$q\".")
        }
        return LookupResult(null, dictError.ifEmpty { "Không có mục này trong từ điển." })
    }

    private fun withQuery(e: Entry, q: String): Entry =
        Entry(q, e.matched, e.phonetic, e.senses, e.synonyms)

    private fun norm(s: String): String = s.replace(Regex("\\s+"), " ").trim().lowercase()

    // Bỏ mã HTML (như <b>, <br>) và khoảng trắng thừa
    fun clean(s: String): String =
        s.replace(Regex("<[^>]*>"), "").replace("&nbsp;", " ").replace(Regex("\\s+"), " ").trim()

    // Trả về từ tiếng Anh (mặt trước) của thẻ trong deck "Anh" có cụm nghĩa tiếng Việt khớp.
    fun findEnglish(ctx: Context, viQuery: String): String? {
        return try {
            val q = norm(viQuery)
            val anhId = AnkiHelper.listDecks(ctx).value
                ?.firstOrNull { it.name == "Anh" }?.id ?: return null

            val hits = mutableListOf<Pair<Long, String>>()
            ctx.contentResolver.query(Uri.parse(AnkiHelper.BASE + "/notes"), null, null, null, null)
                ?.use { c ->
                    val idI = c.getColumnIndex("_id")
                    val fI = c.getColumnIndex("flds")
                    if (idI >= 0 && fI >= 0) {
                        while (c.moveToNext()) {
                            val parts = (c.getString(fI) ?: "").split("\u001f")
                            val front = clean(parts.getOrElse(0) { "" })
                            val back = parts.getOrElse(1) { "" }
                            if (front.isNotEmpty() && matches(back, q)) {
                                hits.add(Pair(c.getLong(idI), front))
                            }
                        }
                    }
                }

            var found: String? = null
            for ((noteId, front) in hits) {
                if (inDeck(ctx, noteId, anhId)) {
                    found = front
                    break
                }
            }
            found
        } catch (e: Exception) {
            null
        }
    }

    // Tách mặt sau theo dòng, bỏ tiền tố "VI:", rồi tách theo dấu phẩy, chấm phẩy, "/".
    private fun matches(back: String, q: String): Boolean {
        val text = back.replace(Regex("<[^>]*>"), "\n")
        for (line in text.lines()) {
            val l = line.trim().replace(Regex("^(?i)vi:\\s*"), "")
            for (seg in l.split(Regex("[,;/]"))) {
                if (norm(seg) == q) return true
            }
        }
        return false
    }

    private fun inDeck(ctx: Context, noteId: Long, deckId: Long): Boolean {
        ctx.contentResolver.query(
            Uri.parse(AnkiHelper.BASE + "/notes/$noteId/cards"), null, null, null, null
        )?.use { c ->
            val i = c.getColumnIndex("deck_id")
            if (i >= 0) {
                while (c.moveToNext()) {
                    if (c.getLong(i) == deckId) return true
                }
            }
        }
        return false
    }
}

// ==================== AnkiDroid ====================

object AnkiHelper {
    const val PERM = "com.ichi2.anki.permission.READ_WRITE_DATABASE"
    const val BASE = "content://com.ichi2.anki.flashcards"

    class Deck(val id: Long, val name: String)
    class Res<T>(val value: T?, val error: String?)

    fun listDecks(ctx: Context): Res<List<Deck>> {
        return try {
            val rows = readRows(ctx, "$BASE/decks/")
            Res(rows.map { Deck(it.first, it.second) }.sortedBy { it.name }, null)
        } catch (e: Exception) {
            Res(null, "${e.javaClass.simpleName}: ${e.message}")
        }
    }

        fun addNote(ctx: Context, deckId: Long, front: String, back: String): Res<Boolean> {
        return try {
            val models = readRows(ctx, "$BASE/models/")
            val modelId = (models.firstOrNull { it.second.equals("anh", ignoreCase = true) }
                ?: models.firstOrNull { it.second == "Basic" })?.first
            if (modelId == null) {
                return Res(null, "Không thấy loại thẻ anh hoặc Basic trong AnkiDroid")
            }

            // Thử số trường từ 2 đến 6: trường đầu là từ, trường thứ hai là nghĩa, còn lại để trống
            val meaning = back.replace("\n", "<br>")
            var noteUri: Uri? = null
            for (n in 2..6) {
                val fields = mutableListOf(front, meaning)
                while (fields.size < n) fields.add("")
                val values = ContentValues()
                values.put("mid", modelId)
                values.put("flds", fields.joinToString("\u001f"))
                values.put("tags", "wordbox")
                noteUri = ctx.contentResolver.insert(Uri.parse("$BASE/notes"), values)
                if (noteUri != null) break
            }
            if (noteUri == null) {
                Res(null, "AnkiDroid không tạo được thẻ. Loại thẻ có thể có nhiều trường hơn 6 hoặc cấu trúc khác")
            } else {
                val cv = ContentValues()
                cv.put("deck_id", deckId)
                ctx.contentResolver.update(Uri.withAppendedPath(noteUri, "cards"), cv, null, null)
                Res(true, null)
            }
        } catch (e: Exception) {
            Res(null, "${e.javaClass.simpleName}: ${e.message}")
        }
    }

    private fun readRows(ctx: Context, url: String): List<Pair<Long, String>> {
        val cursor = ctx.contentResolver.query(Uri.parse(url), null, null, null, null)
            ?: throw IllegalStateException("AnkiDroid không trả dữ liệu")
        return cursor.use { c -> parseCursor(c) }
    }

    private fun parseCursor(c: Cursor): List<Pair<Long, String>> {
        val cols = c.columnNames.map { it.lowercase() }
        val idIdx = listOf("deck_id", "model_id", "_id", "id").map { cols.indexOf(it) }
            .firstOrNull { it >= 0 } ?: -1
        val nameIdx = listOf("deck_name", "model_name", "name").map { cols.indexOf(it) }
            .firstOrNull { it >= 0 } ?: -1

        val out = mutableListOf<Pair<Long, String>>()
        if (idIdx >= 0 && nameIdx >= 0) {
            while (c.moveToNext()) {
                out.add(Pair(c.getLong(idIdx), c.getString(nameIdx) ?: ""))
            }
            return out
        }

        if (c.moveToFirst()) {
            val t = (c.getString(0) ?: "").trim()
            if (t.startsWith("{")) {
                val obj = JSONObject(t)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val id = k.toLongOrNull() ?: continue
                    val v = obj.opt(k)
                    val name = if (v is JSONObject) v.optString("name", k) else (v?.toString() ?: k)
                    out.add(Pair(id, name))
                }
                return out
            }
        }
        throw IllegalStateException(
            "cột: " + c.columnNames.joinToString() + " | dữ liệu đầu: " +
                (if (c.count > 0) "có" else "rỗng")
        )
    }
}
