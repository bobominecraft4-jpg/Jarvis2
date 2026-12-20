package pl.jarvis

import android.content.Context
import android.content.Intent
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

    fun speak(ctx: Context, text: String) {
        if (!ctx.getSharedPreferences("j", 0).getBoolean("voice", true)) return
        if (tts == null) {
            tts = TextToSpeech(ctx.applicationContext) { s ->
                ready = s == TextToSpeech.SUCCESS
                if (ready) { tts?.language = Locale("pl", "PL"); tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "j") }
            }
        } else if (ready) tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "j")
    }

    /** Wykonuje polecenie (po słowie "Jarvis") i zwraca odpowiedź do wyświetlenia/odczytania. Wywołuj w wątku w tle. */
    fun handle(ctx: Context, raw: String): String {
        val t = raw.lowercase(Locale("pl", "PL"))
        return try {
            when {
                "latark" in t -> torch(ctx, !("wyłącz" in t || "wylacz" in t || "zgaś" in t))
                "aparat" in t || "zdjęci" in t -> camera(ctx)
                "zablok" in t || "wyłącz telefon" in t || "ekran blokady" in t -> lock()
                "pogod" in t -> weather()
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

    private const val MODEL = "gemini-2.5-flash"

    private fun claude(ctx: Context, q: String): String {
        val key = ctx.getSharedPreferences("j", 0).getString("key", "") ?: ""
        if (key.isBlank()) return "Żeby ze mną rozmawiać, wklej klucz API Gemini w ustawieniach."
        val body = JSONObject().put("model", MODEL).put("max_tokens", 300)
            .put("messages", JSONArray()
                .put(JSONObject().put("role", "system").put("content", "Jesteś Jarvisem, osobistym asystentem w stylu Jarvisa z Avengersów. Odpowiadaj po polsku, krótko (1-3 zdania), bez markdownu."))
                .put(JSONObject().put("role", "user").put("content", q)))
        val c = URL("https://generativelanguage.googleapis.com/v1beta/openai/chat/completions").openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 15000; c.readTimeout = 30000
        c.setRequestProperty("Content-Type", "application/json"); c.setRequestProperty("Authorization", "Bearer " + key.trim())
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        val code = c.responseCode
        val txt = (if (code in 200..299) c.inputStream else c.errorStream).bufferedReader().readText()
        if (code == 401) return "Klucz API jest niepoprawny. Sprawdź go w ustawieniach."
        if (code == 429) return "Przekroczony darmowy limit Gemini. Odczekaj chwilę i spróbuj ponownie."
        if (code !in 200..299) return "Błąd połączenia z AI ($code)."
        return JSONObject(txt).getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content").trim()
    }
}
