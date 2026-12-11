package com.example.wordbox

import android.app.Activity
import android.app.AlertDialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

// ==================== Màn hình chính ====================

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS", AnkiHelper.PERM), 1)

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(48, 48, 48, 48)

        val info = TextView(this)
        info.text = "WordBox: bấm 'Hiện ô tra từ', gõ từ, rồi chạm vào thông báo để xem đầy đủ."
        info.textSize = 17f
        root.addView(info)

        val b1 = Button(this)
        b1.text = "Hiện ô tra từ"
        b1.setOnClickListener { WordReceiver.showPrompt(this) }
        root.addView(b1)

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
                val msg = if (r.error != null) {
                    "Lỗi: ${r.error}"
                } else {
                    val list = r.value ?: emptyList()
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
        add.setOnClickListener { startDeckFlow() }
        row.addView(add, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val close = Button(this)
        close.text = "Đóng"
        close.setOnClickListener { finish() }
        row.addView(close, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        root.addView(row)
        setContentView(root)

        tts = TextToSpeech(applicationContext) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (ttsReady) tts?.setLanguage(Locale.US)
        }
    }

    private fun speakWord() {
        if (!ttsReady) {
            Toast.makeText(this, "Bộ đọc chưa sẵn sàng, thử lại sau 1 giây", Toast.LENGTH_SHORT).show()
            return
        }
        tts?.speak(word, TextToSpeech.QUEUE_FLUSH, null, "w")
    }

    private fun startDeckFlow() {
        if (checkSelfPermission(AnkiHelper.PERM) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(AnkiHelper.PERM), 2)
            return
        }
        loadDecks()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != 2) return
        if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            loadDecks()
        } else {
            toast("Chưa cấp quyền AnkiDroid nên không thêm được thẻ.")
        }
    }

    private fun loadDecks() {
        Thread {
            val r = AnkiHelper.listDecks(this)
            runOnUiThread {
                val decks = r.value ?: emptyList()
                if (r.error != null) {
                    toast("Không đọc được bộ thẻ: ${r.error}")
                } else if (decks.isEmpty()) {
                    toast("AnkiDroid chưa có bộ thẻ nào.")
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
                addToDeck(deck)
            }
            .show()
    }

    private fun addToDeck(deck: AnkiHelper.Deck) {
        Thread {
            val r = AnkiHelper.addNote(this, deck.id, word, body)
            runOnUiThread {
                if (r.error == null) {
                    toast("Đã thêm \"$word\" vào ${deck.name}")
                } else {
                    toast("Lỗi thêm thẻ: ${r.error}")
                }
            }
        }.start()
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
    }

    override fun onDestroy() {
        tts?.shutdown()
        super.onDestroy()
    }
}

// ==================== Thông báo và nhận từ ====================

class WordReceiver : BroadcastReceiver() {

    companion object {
        const val CHANNEL = "lookup"
        const val ACTION_LOOKUP = "com.example.wordbox.LOOKUP"
        const val ACTION_SPEAK = "com.example.wordbox.SPEAK"
        const val KEY_TEXT = "word"
        const val NOTIF_ID = 1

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
                build(ctx, "Tra từ tiếng Anh", "Bấm 'Tra từ khác' rồi gõ từ bạn chưa biết", null)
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

                fun build(
            ctx: Context, title: String, summary: String, detail: Intent?, speak: String? = null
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
                    ctx, 5,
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
            if (detail != null) {
                val pi = PendingIntent.getActivity(
                    ctx, title.hashCode(), detail,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                b.setContentIntent(pi)
                b.addAction(
                    Notification.Action.Builder(
                        Icon.createWithResource(ctx, android.R.drawable.ic_menu_view),
                        "Xem đầy đủ", pi
                    ).build()
                )
            }
            return b.build()
        }

        override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.action) {
            ACTION_LOOKUP -> handleLookup(ctx, intent)
            ACTION_SPEAK -> Speaker.say(ctx, intent.getStringExtra("word").orEmpty())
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
                val res = Dictionary.lookup(word)
                val entry = res.entry
                if (entry == null) {
                    ensureChannel(ctx).notify(
                        NOTIF_ID,
                        build(ctx, word, "Không tra được. ${res.error}", null)
                    )
                } else {
                    val detail = Intent(ctx, ResultActivity::class.java)
                        .putExtra("word", entry.matched)
                        .putExtra("body", entry.fullText())
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    ensureChannel(ctx).notify(
                        NOTIF_ID,
                        build(ctx, entry.matched, entry.summary(), detail, entry.matched)
                    )
                }
            } catch (e: Exception) {
                ensureChannel(ctx).notify(
                    NOTIF_ID,
                    build(ctx, word, "Lỗi: $e", null)
                )
            } finally {
                pending.finish()
            }
        }.start()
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
        if (synonyms.isNotEmpty()) {
            sb.append("\nĐồng nghĩa: ${synonyms.joinToString(", ")}\n")
        }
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

    private fun translate(text: String): String {
        return try {
            val raw = get(
                "https://api.mymemory.translated.net/get?q=" +
                    enc(text.take(450)) + "&langpair=en%7Cvi"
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

// ==================== AnkiDroid ====================

object AnkiHelper {
    const val PERM = "com.ichi2.anki.permission.READ_WRITE_DATABASE"
    private const val BASE = "content://com.ichi2.anki.flashcards"

    class Deck(val id: Long, val name: String)
    class Res<T>(val value: T?, val error: String?)

    // Thử lần lượt hai đường dẫn, báo lỗi của cả hai nếu đều thất bại
        fun listDecks(ctx: Context): Res<List<Deck>> {
        return try {
            val list = readRows(ctx, "$BASE/decks/", listOf("deck_id", "_id"), listOf("deck_name", "name"))
                .map { Deck(it.first, it.second) }
                .sortedBy { it.name }
            Res(list, null)
        } catch (e: Exception) {
            Res(null, "${e.javaClass.simpleName}: ${e.message}")
        }
    }

    // Đọc theo tên cột, không giả định định dạng JSON
    private fun readRows(
        ctx: Context, url: String, idCols: List<String>, nameCols: List<String>
    ): List<Pair<Long, String>> {
        val out = mutableListOf<Pair<Long, String>>()
        val cursor = ctx.contentResolver.query(Uri.parse(url), null, null, null, null)
            ?: throw IllegalStateException("AnkiDroid không trả dữ liệu")
        cursor.use { c ->
            val cols = c.columnNames.toList()
            val idIdx = idCols.map { cols.indexOf(it) }.firstOrNull { it >= 0 } ?: -1
            val nameIdx = nameCols.map { cols.indexOf(it) }.firstOrNull { it >= 0 } ?: -1
            if (idIdx < 0 || nameIdx < 0) {
                throw IllegalStateException("không thấy cột id/tên, cột có: " + cols.joinToString())
            }
            while (c.moveToNext()) {
                out.add(Pair(c.getLong(idIdx), c.getString(nameIdx) ?: ""))
            }
        }
        return out
    }

    fun addNote(ctx: Context, deckId: Long, front: String, back: String): Res<Boolean> {
        try {
                
            val models = readRows(ctx, "$BASE/models/", listOf("_id", "mid"), listOf("name"))
            val modelId = models.firstOrNull { it.second == "Basic" }?.first
                ?: return Res(null, "Không thấy loại thẻ Basic trong AnkiDroid")

            val values = ContentValues()
            values.put("mid", modelId)
            values.put("flds", front + "\u001f" + back.replace("\n", "<br>"))
            values.put("tags", "wordbox")
            val noteUri = ctx.contentResolver.insert(Uri.parse("$BASE/notes"), values)
                ?: return Res(null, "AnkiDroid không tạo được thẻ")

            val cardValues = ContentValues()
            cardValues.put("deck_id", deckId)
            ctx.contentResolver.update(Uri.withAppendedPath(noteUri, "cards"), cardValues, null, null)
            return Res(true, null)
        } catch (e: Exception) {
            return Res(null, "${e.javaClass.simpleName}: ${e.message}")
        }
    }

    // AnkiDroid trả về một dòng, cột đầu là JSON: {"id": "tên"} hoặc {"id": {"name": "tên"}}
      private fun readMap(ctx: Context, url: String): List<Pair<Long, String>> {
        val text = ctx.contentResolver.query(Uri.parse(url), null, null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: throw IllegalStateException("AnkiDroid không trả dữ liệu")

        val t = text.trim()
        if (!t.startsWith("{")) {
            throw IllegalStateException("định dạng lạ: " + t.take(120))
        }

        val out = mutableListOf<Pair<Long, String>>()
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
                    pending?.let { tts?.speak(it, TextToSpeech.QUEUE_FLUSH, null, "w") }
                    pending = null
                } else {
                    Toast.makeText(ctx, "Máy chưa có bộ đọc tiếng Anh", Toast.LENGTH_LONG).show()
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
