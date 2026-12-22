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
