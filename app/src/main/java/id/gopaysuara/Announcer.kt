package id.gopaysuara

import android.content.Context
import android.media.AudioAttributes
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale

/**
 * Speaks announcements through Android TextToSpeech on the MEDIA stream, so silent/vibrate
 * ringer mode does not mute it. Text queued before the engine is ready is spoken once it is.
 */
object Announcer : TextToSpeech.OnInitListener {
    enum class Status { STARTING, READY, NO_INDONESIAN, UNAVAILABLE }

    private var tts: TextToSpeech? = null
    private val pending = mutableListOf<Pair<String, Int>>()
    private var counter = 0
    private var lastUtterance: String? = null

    private val _status = MutableStateFlow(Status.STARTING)
    val status: StateFlow<Status> = _status

    /** The sentence being spoken right now, or null. */
    private val _speaking = MutableStateFlow<String?>(null)
    val speaking: StateFlow<String?> = _speaking

    @Synchronized
    fun init(ctx: Context) {
        if (tts != null) return
        tts = TextToSpeech(ctx.applicationContext, this)
    }

    override fun onInit(result: Int) {
        val engine = tts
        if (result != TextToSpeech.SUCCESS || engine == null) {
            _status.value = Status.UNAVAILABLE
            return
        }
        val lang = engine.setLanguage(Locale.forLanguageTag("id-ID"))
        _status.value =
            if (lang == TextToSpeech.LANG_MISSING_DATA || lang == TextToSpeech.LANG_NOT_SUPPORTED) Status.NO_INDONESIAN
            else Status.READY
        engine.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build(),
        )
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) {
                if (utteranceId == lastUtterance) _speaking.value = null
            }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                if (utteranceId == lastUtterance) _speaking.value = null
            }
        })
        val queued = synchronized(this) { pending.toList().also { pending.clear() } }
        queued.forEach { (text, times) -> speakNow(text, times) }
    }

    /** Speaks [text] [times] times. Without Indonesian voice data it still speaks with the default voice. */
    fun announce(text: String, times: Int = 1) {
        synchronized(this) {
            if (_status.value == Status.STARTING) {
                pending += text to times
                return
            }
        }
        speakNow(text, times)
    }

    @Synchronized
    private fun speakNow(text: String, times: Int) {
        val engine = tts ?: return
        _speaking.value = text
        repeat(times) { i ->
            if (i > 0) engine.playSilentUtterance(700, TextToSpeech.QUEUE_ADD, "gap${counter++}")
            val id = "u${counter++}"
            lastUtterance = id
            engine.speak(text, TextToSpeech.QUEUE_ADD, null, id)
        }
    }
}
