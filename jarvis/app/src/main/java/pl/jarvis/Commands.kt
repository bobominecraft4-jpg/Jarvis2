package pl.jarvis

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.provider.MediaStore
import android.speech.tts.TextToSpeech
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

object Commands {
    private var tts: TextToSpeech? = null
    private var ready = false

    private var cb: (() -> Unit)? = null
    private var pending: Pair<String, (() -> Unit)?>? = null

    private fun say(text: String, done: (() -> Unit)?) { cb = done; tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "j") }

    fun speak(ctx: Context, text: String, done: (() -> Unit)? = null) {
        if (!ctx.getSharedPreferences("j", 0).getBoolean("voice", true)) { done?.invoke(); return }
        if (tts == null) {
            pending = Pair(text, done)
            tts = TextToSpeech(ctx.applicationContext) { s ->
                ready = s == TextToSpeech.SUCCESS
                val p = pending; pending = null
                if (ready) {
                    tts?.language = Locale("pl", "PL")
                    tts?.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
                        override fun onStart(id: String?) {}
                        override fun onDone(id: String?) { val c = cb; cb = null; c?.invoke() }
                        @Deprecated("x") override fun onError(id: String?) { val c = cb; cb = null; c?.invoke() }
                    })
                    if (p != null) say(p.first, p.second)
                } else p?.second?.invoke()
            }
        } else if (ready) say(text, done) else done?.invoke()
    }

    /** Wykonuje polecenie (po słowie "Jarvis") i zwraca odpowiedź do wyświetlenia/odczytania. Wywołuj w wątku w tle. */
    fun handle(ctx: Context, raw: String): String {
        val t = raw.lowercase(Locale("pl", "PL"))
        val custom = try { runCustom(ctx, t) } catch (e: Exception) { null }
        if (custom != null) return custom
        return try {
            when {
                "zapomnij wszystko" in t -> { ctx.getSharedPreferences("j", 0).edit().remove("rules").remove("greet").apply(); "Wszystko zapomniałem." }
                "witaj mnie" in t || "wita mnie" in t || "zwracaj się do mnie" in t || "zwracaj sie do mnie" in t -> {
                    val g = (Regex("mnie", RegexOption.IGNORE_CASE).split(raw, 2).getOrNull(1) ?: "").trim().trim(':', ',', '.', ' ')
                    if (g.isBlank()) "Podaj, jak mam Cię witać." else { ctx.getSharedPreferences("j", 0).edit().putString("greet", g).apply(); "Dobrze. Będę mówić: $g" }
                }
                "co pamiętasz" in t -> (ctx.getSharedPreferences("j", 0).getString("rules", "") ?: "").ifBlank { "Na razie nic nie zapamiętałem." }
                "zapamiętaj" in t || "zapamietaj" in t -> {
                    val r = (Regex("zapami[ęe]taj", RegexOption.IGNORE_CASE).split(raw, 2).getOrNull(1) ?: "").trim().trim(':', ',', '.', ' ')
                    if (r.isBlank()) "Co mam zapamiętać?" else { val sp = ctx.getSharedPreferences("j", 0); sp.edit().putString("rules", ((sp.getString("rules", "") ?: "") + "\n" + r).trim()).apply(); "Zapamiętałem." }
                }
                "latark" in t -> torch(ctx, !("wyłącz" in t || "wylacz" in t || "zgaś" in t))
                "aparat" in t || "zdjęci" in t -> camera(ctx) + (if ("zdjęci" in t) " Żeby zrobić zdjęcie głosem, włącz w aparacie wyzwalanie głosowe i powiedz „cheese”." else "")
                "zablok" in t || "wyłącz telefon" in t || "ekran blokady" in t -> lock()
                "pogod" in t -> weather()
                "youtube" in t || "you tube" in t -> {
                    val q = (Regex("you ?tube[a-z]*", RegexOption.IGNORE_CASE).split(raw, 2).getOrNull(1) ?: "").trim().trim(',', '.', ' ')
                    if (q.isBlank()) openApp(ctx, "youtube") else youtube(ctx, q)
                }
                t.startsWith("otwórz ") || t.startsWith("otworz ") || t.startsWith("uruchom ") -> openApp(ctx, t.substringAfter(" "))
                else -> claude(ctx, raw)
            }
        } catch (e: Exception) { "Nie udało się wykonać polecenia." }
    }

    private fun torch(ctx: Context, on: Boolean): String {
        val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val id = cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
            ?: return "Ten telefon nie ma latarki."
        cm.setTorchMode(id, on)
        return if (on) "Latarka włączona." else "Latarka wyłączona."
    }

    private fun camera(ctx: Context): String {
        ctx.startActivity(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return "Uruchamiam aparat."
    }

    private fun lock(): String {
        val s = LockService.inst ?: return "Włącz usługę dostępności Jarvis w ustawieniach, żebym mógł blokować telefon."
        s.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
        return "Blokuję telefon."
    }

    private fun weather(): String {
        val c = URL("https://wttr.in/?format=%C,+%t,+wiatr+%w&lang=pl").openConnection() as HttpURLConnection
        c.setRequestProperty("User-Agent", "curl/8"); c.connectTimeout = 8000; c.readTimeout = 8000
        return "Pogoda: " + c.inputStream.bufferedReader().readText().trim()
    }

    private val MODELS = listOf("gemini-flash-latest", "gemini-3.6-flash", "gemini-3.5-flash-lite")

    private fun claude(ctx: Context, q: String): String {
        val key = ctx.getSharedPreferences("j", 0).getString("key", "") ?: ""
        if (key.isBlank()) return "Żeby ze mną rozmawiać, wklej klucz API Gemini w ustawieniach."
        val rules = (ctx.getSharedPreferences("j", 0).getString("rules", "") ?: "").replace("\n", "; ")
        val sys = "Jesteś Jarvisem, osobistym asystentem w stylu Jarvisa z Avengersów. Odpowiadaj po polsku, krótko (1-3 zdania), bez markdownu." + (if (rules.isBlank()) "" else " Zasady od użytkownika, stosuj je zawsze: $rules")
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", sys))))
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", q)))))
            .put("generationConfig", JSONObject().put("maxOutputTokens", 1000))
        var code = 0
        var txt = ""
        for (m in MODELS + MODELS) {
            val c = URL("https://generativelanguage.googleapis.com/v1beta/models/$m:generateContent").openConnection() as HttpURLConnection
            c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 15000; c.readTimeout = 40000
            c.setRequestProperty("Content-Type", "application/json"); c.setRequestProperty("x-goog-api-key", key.trim())
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            code = c.responseCode
            txt = (if (code in 200..299) c.inputStream else c.errorStream).bufferedReader().readText()
            if (code != 404 && code != 503 && code != 500) break
            if (code != 404) Thread.sleep(800)
        }
        if (code == 400 || code == 401 || code == 403) return "Klucz API jest niepoprawny ($code). Sprawdź go w ustawieniach."
        if (code == 429) return "Przekroczony darmowy limit Gemini. Odczekaj chwilę i spróbuj ponownie."
        if (code == 503 || code == 500) return "Serwery Google są teraz przeciążone. Spróbuj za chwilę."
        if (code !in 200..299) return "Błąd połączenia z AI ($code)."
        val parts = JSONObject(txt).getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts")
        val sb = StringBuilder()
        for (i in 0 until parts.length()) sb.append(parts.getJSONObject(i).optString("text"))
        return sb.toString().trim()
    }

    private fun cmds(ctx: Context) = JSONArray(ctx.getSharedPreferences("j", 0).getString("cmds", "[]"))
    private fun saveCmds(ctx: Context, a: JSONArray) { ctx.getSharedPreferences("j", 0).edit().putString("cmds", a.toString()).apply() }
    fun cmdList(ctx: Context): String = cmds(ctx).toString()
    fun addCmd(ctx: Context, phrase: String, type: String, value: String) {
        if (phrase.isBlank()) return
        saveCmds(ctx, cmds(ctx).put(JSONObject().put("p", phrase.lowercase().trim()).put("t", type).put("v", value.trim())))
    }
    fun delCmd(ctx: Context, i: Int) {
        val a = cmds(ctx); val n = JSONArray()
        for (k in 0 until a.length()) if (k != i) n.put(a.get(k))
        saveCmds(ctx, n)
    }
    private fun runCustom(ctx: Context, t: String): String? {
        val a = cmds(ctx)
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            val p = o.getString("p")
            if (p.isNotBlank() && p in t) {
                val v = o.getString("v")
                return when (o.getString("t")) { "app" -> openApp(ctx, v); "link" -> openLink(ctx, v); "yt" -> youtube(ctx, v); else -> v }
            }
        }
        return null
    }
    private fun openApp(ctx: Context, name: String): String {
        val pm = ctx.packageManager; val n = name.lowercase().trim()
        val app = pm.getInstalledApplications(0).firstOrNull { pm.getLaunchIntentForPackage(it.packageName) != null && pm.getApplicationLabel(it).toString().lowercase().contains(n) }
            ?: return "Nie znalazłem aplikacji $name."
        ctx.startActivity(pm.getLaunchIntentForPackage(app.packageName)!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return "Otwieram ${pm.getApplicationLabel(app)}."
    }
    private fun openLink(ctx: Context, u: String): String {
        val url = if (u.startsWith("http")) u else "https://$u"
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return "Otwieram."
    }
    private fun youtube(ctx: Context, q: String): String {
        try { ctx.startActivity(Intent(Intent.ACTION_SEARCH).setPackage("com.google.android.youtube").putExtra("query", q).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        catch (e: Exception) { openLink(ctx, "https://www.youtube.com/results?search_query=" + Uri.encode(q)) }
        return "Szukam na YouTube: $q."
    }
}
