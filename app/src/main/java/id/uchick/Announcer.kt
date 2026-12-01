package id.uchick

import android.content.Context
import android.media.AudioAttributes
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale

/**
 * Speaks announcements through Android TextToSpeech on the MEDIA stream, so silent/vibrate
 * ringer mode does not mute it. Each announcement starts with an opening sound (earcon) that is
 * queued in the same TTS queue, so sound and sentence never overlap. Text queued before the
 * engine is ready is spoken once it is.
 */
object Announcer : TextToSpeech.OnInitListener {
    enum class Status { STARTING, READY, NO_INDONESIAN, UNAVAILABLE }

    /** An Indonesian voice installed on this phone. */
    data class VoiceOption(val name: String, val label: String, val needsInternet: Boolean)

    private const val TAG = "UChick"
    private val INDONESIAN = Locale.forLanguageTag("id-ID")
    const val SAMPLE = "Pembayaran diterima, tujuh ribu rupiah. Terima kasih."

    /** Value of [Prefs.voice] that selects the recorded voice instead of a TTS voice. */
    const val RECORDED = "recorded"

    private data class Pending(val text: String, val times: Int, val chime: Chime, val tokens: List<String>?)

    private var tts: TextToSpeech? = null
    private var appPackage: String? = null
    private var appContext: Context? = null
    private val pending = mutableListOf<Pending>()
    private var counter = 0
    private var lastUtterance: String? = null

    private val _status = MutableStateFlow(Status.STARTING)
    val status: StateFlow<Status> = _status

    /** The sentence being spoken right now, or null. */
    private val _speaking = MutableStateFlow<String?>(null)
    val speaking: StateFlow<String?> = _speaking

    private val _voices = MutableStateFlow<List<VoiceOption>>(emptyList())
    val voices: StateFlow<List<VoiceOption>> = _voices

    @Synchronized
    fun init(ctx: Context) {
        if (tts != null) return
        appPackage = ctx.packageName
        appContext = ctx.applicationContext
        tts =TextToSpeech(ctx.applicationContext, this)
    }

    override fun onInit(result: Int) {
        val engine = tts
        if (result != TextToSpeech.SUCCESS || engine == null) {
            _status.value = Status.UNAVAILABLE
            return
        }
        val lang = engine.setLanguage(INDONESIAN)
        _status.value =
            if (lang == TextToSpeech.LANG_MISSING_DATA || lang == TextToSpeech.LANG_NOT_SUPPORTED) Status.NO_INDONESIAN
            else Status.READY
        engine.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build(),
        )
        appPackage?.let { pkg ->
            Chime.entries.forEach { c -> c.resId?.let { engine.addEarcon(c.earcon, pkg, it) } }
        }
        loadVoices(engine)
        applyVoice(engine, Prefs.voice)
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
        queued.forEach { speakNow(it.text, it.times, it.chime, it.tokens) }
    }

    private fun loadVoices(engine: TextToSpeech) {
        val found = try {
            engine.voices.orEmpty()
        } catch (e: Exception) {
            Log.w(TAG, "voices unavailable", e)
            emptySet()
        }
        val indonesian = found
            .filter { it.locale.language in setOf("id", "in", "ind") }
            .sortedWith(compareBy({ it.isNetworkConnectionRequired }, { it.name }))
        indonesian.forEach {
            Log.i(TAG, "voice ${it.name} locale=${it.locale} quality=${it.quality} network=${it.isNetworkConnectionRequired} features=${it.features}")
        }
        // Google TTS lists each voice twice ("-local" and "-network") plus a "-language" alias of
        // the default. Offer one entry per voice, preferring the offline twin.
        val offlineBases = indonesian.filter { !it.isNetworkConnectionRequired }.map { it.name.substringBeforeLast('-') }.toSet()
        val shown = indonesian.filter { v ->
            // "notInstalled": listed by the engine but the voice data is not downloaded yet.
            TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in v.features &&
                !v.name.endsWith("-language") &&
                !(v.isNetworkConnectionRequired && v.name.substringBeforeLast('-') in offlineBases)
        }
        _voices.value = shown.mapIndexed { i, v ->
            VoiceOption(
                name = v.name,
                label = "Suara ${'A' + i}" + if (v.isNetworkConnectionRequired) " (butuh internet)" else "",
                needsInternet = v.isNetworkConnectionRequired,
            )
        }
    }

    private fun applyVoice(engine: TextToSpeech, name: String?) {
        val voice: Voice? = name?.takeIf { it != RECORDED }?.let { n -> engine.voices?.firstOrNull { it.name == n } }
        if (voice != null) engine.voice = voice else engine.setLanguage(INDONESIAN)
    }

    /**
     * True when announcements use the recorded clips: chosen by the user, or forced because this
     * phone has no Indonesian TTS voice (it would otherwise read Indonesian with an English voice).
     */
    val usesRecorded: Boolean
        get() = Prefs.voice == RECORDED || _status.value == Status.NO_INDONESIAN

    /** Switches to [name] (null = default Indonesian voice, [RECORDED] = recorded clips), saves it, and speaks a sample. */
    @Synchronized
    fun selectVoice(name: String?) {
        Prefs.voice = name
        val engine = tts ?: return
        applyVoice(engine, name)
        engine.stop()
        speakNow(SAMPLE, 1, Chime.NONE, VoiceClips.tokens(7_000))
    }

    /** Announces a payment with the user's settings. */
    fun announcePayment(amount: Long?, merchant: String?, times: Int = Prefs.repeatCount, chime: Chime = Prefs.chimeFor(amount)) =
        announce(Phrases.announcement(amount, merchant, Prefs.sayMerchant), times, chime, VoiceClips.tokens(amount))

    fun announceTest() = announce("Tes speaker berhasil. Terima kasih.", 1, Prefs.chime, VoiceClips.TEST_TOKENS)

    /**
     * Speaks [text] [times] times after the [chime] opening sound. [tokens] is the same sentence
     * as recorded clips, used instead of TTS when [usesRecorded].
     */
    fun announce(text: String, times: Int = 1, chime: Chime = Prefs.chime, tokens: List<String>? = null) {
        synchronized(this) {
            if (_status.value == Status.STARTING) {
                pending += Pending(text, times, chime, tokens)
                return
            }
        }
        speakNow(text, times, chime, tokens)
    }

    /** Plays only the opening sound, interrupting whatever is playing. */
    @Synchronized
    fun preview(chime: Chime) {
        val engine = tts ?: return
        engine.stop()
        _speaking.value = null
        if (chime.resId != null) engine.playEarcon(chime.earcon, TextToSpeech.QUEUE_FLUSH, null, "preview${counter++}")
    }

    @Synchronized
    private fun speakNow(text: String, times: Int, chime: Chime, tokens: List<String>?) {
        val engine = tts ?: return
        _speaking.value = text
        if (chime.resId != null) engine.playEarcon(chime.earcon, TextToSpeech.QUEUE_ADD, null, "chime${counter++}")
        val recorded = tokens?.takeIf { usesRecorded }?.let { t ->
            try {
                val file = VoiceClips.render(appContext ?: return@let null, t)
                "[voice:${file.name}]".also { engine.addEarcon(it, file) }
            } catch (e: Exception) {
                Log.w(TAG, "recorded voice failed, using TTS", e)
                null
            }
        }
        repeat(times) { i ->
            if (i > 0) engine.playSilentUtterance(700, TextToSpeech.QUEUE_ADD, "gap${counter++}")
            val id = "u${counter++}"
            lastUtterance = id
            if (recorded != null) engine.playEarcon(recorded, TextToSpeech.QUEUE_ADD, null, id)
            else engine.speak(text, TextToSpeech.QUEUE_ADD, null, id)
        }
    }
}
