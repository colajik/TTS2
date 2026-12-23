package com.colajik.tts

import android.app.Application
import android.net.Uri
import android.speech.tts.*
import androidx.compose.runtime.*
import androidx.lifecycle.*
import kotlinx.coroutines.*
import java.io.File
import java.util.concurrent.ConcurrentHashMap

class SpeechViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("draft", 0)
    private val dictPrefs = app.getSharedPreferences("dictionary", 0)
    var text by mutableStateOf(prefs.getString("text", "")!!); private set
    var dict by mutableStateOf(loadDict()); private set
    var voices by mutableStateOf(listOf<Voice>()); private set
    var voice by mutableStateOf<Voice?>(null)
    var speed by mutableFloatStateOf(1f)
    var pitch by mutableFloatStateOf(1f)
    var status by mutableStateOf("Starting voice engine…"); private set
    var playing by mutableStateOf(false); private set
    var exporting by mutableStateOf(false); private set
    var position by mutableIntStateOf(0); private set
    private var ready = false
    private var session = 0
    private var job: Job? = null
    private val waiting = ConcurrentHashMap<String, CompletableDeferred<Unit>>()

    private val tts: TextToSpeech = TextToSpeech(app) { code ->
        viewModelScope.launch { onReady(code == TextToSpeech.SUCCESS) }
    }

    private fun onReady(ok: Boolean) {
        if (!ok) { status = "No text-to-speech engine available"; return }
        // Offline voices only, so scripts are not sent for online synthesis.
        voices = runCatching { tts.voices.orEmpty() }.getOrDefault(emptySet())
            .filter { it.locale.language in listOf("fil", "tl", "en") && !it.isNetworkConnectionRequired &&
                TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features }
            .sortedWith(compareBy({ it.locale.language == "en" }, { it.name }))
        voice = voices.firstOrNull()
        ready = voice != null
        status = if (ready) "Ready (offline voice)" else "Install Filipino or English voice data, then reopen"
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String) {
                val (s, i) = id.split(":").takeIf { it.size == 2 } ?: return
                viewModelScope.launch { if (s == "$session") position = i.toInt() }
            }
            override fun onDone(id: String) {
                waiting.remove(id)?.complete(Unit)
                viewModelScope.launch {
                    if (id == "$session:${segments(text).lastIndex}") { playing = false; position = 0; status = "Done" }
                }
            }
            @Deprecated("Deprecated in Java")
            override fun onError(id: String) {
                waiting.remove(id)?.completeExceptionally(IllegalStateException("Synthesis failed"))
                viewModelScope.launch { if (id.startsWith("$session:")) { stop(); status = "Synthesis failed. Try another voice" } }
            }
        })
    }

    fun edit(value: String) { stop(); text = value; prefs.edit().putString("text", value).apply() }

    private fun loadDict() = dictPrefs.all.mapValues { it.value.toString() }
    fun addWord(word: String, say: String) {
        if (word.isBlank() || say.isBlank()) return
        dictPrefs.edit().putString(word.trim().lowercase(), say.trim()).apply(); dict = loadDict()
    }
    fun removeWord(word: String) { dictPrefs.edit().remove(word).apply(); dict = loadDict() }

    private fun configure() { tts.voice = voice; tts.setSpeechRate(speed); tts.setPitch(pitch) }

    fun play() {
        val parts = segments(text)
        if (!ready || exporting || parts.isEmpty()) return
        tts.stop(); configure(); session++; playing = true; status = "Speaking"
        for (i in position.coerceIn(0, parts.lastIndex)..parts.lastIndex)
            tts.speak(pronounce(parts[i], dict), TextToSpeech.QUEUE_ADD, null, "$session:$i")
    }
    /** Android TTS has no true pause; resume restarts the current sentence. */
    fun pause() { session++; tts.stop(); playing = false; status = "Paused" }
    fun stop() { if (!playing) { position = 0; return }; pause(); position = 0; status = "Stopped" }

    fun cancelExport() { job?.cancel(); tts.stop() }

    fun export(uri: Uri) {
        val parts = segments(text)
        if (!ready || exporting || parts.isEmpty()) { status = "Nothing to export, or voice not ready"; return }
        stop(); configure(); exporting = true
        val app = getApplication<Application>()
        job = viewModelScope.launch {
            val dir = File(app.cacheDir, "export").apply { deleteRecursively(); mkdirs() }
            try {
                val files = parts.mapIndexed { i, part ->
                    status = "Generating ${i + 1} of ${parts.size}"
                    check(dir.usableSpace > 50_000_000) { "Not enough free storage" }
                    val file = File(dir, "$i.wav"); val id = "x$i-${System.nanoTime()}"
                    val done = CompletableDeferred<Unit>(); waiting[id] = done
                    check(tts.synthesizeToFile(pronounce(part, dict), null, file, id) == TextToSpeech.SUCCESS) { "Engine refused the text" }
                    withTimeout(120_000) { done.await() }
                    file
                }
                status = "Saving…"
                withContext(Dispatchers.IO) { app.contentResolver.openOutputStream(uri, "wt")!!.buffered().use { joinWav(files, it) } }
                status = "WAV saved"
            } catch (e: TimeoutCancellationException) { status = "Voice engine timed out. Retry"
            } catch (e: CancellationException) { status = "Export cancelled"; throw e
            } catch (e: Exception) { status = "Export failed: ${e.message}"
            } finally { exporting = false; waiting.clear(); dir.deleteRecursively() }
        }
    }

    override fun onCleared() { tts.shutdown() }
}
