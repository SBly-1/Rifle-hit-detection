package journal.training

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

internal class SpeechFailure(val code: Int) : Exception()

internal suspend fun SpeechRecognizer.listenForVoiceTranscript(intent: Intent, preview: (String) -> Unit, level: (Float) -> Unit): String? =
    suspendCancellableCoroutine { continuation ->
        fun candidates(bundle: Bundle?) = bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
        setRecognitionListener(object : RecognitionListener {
            override fun onResults(results: Bundle?) {
                if (!continuation.isActive) return
                continuation.resume(bestVoiceTranscript(candidates(results).orEmpty()))
            }
            override fun onError(error: Int) {
                if (continuation.isActive) continuation.resumeWith(Result.failure(SpeechFailure(error)))
            }
            override fun onPartialResults(partialResults: Bundle?) {
                if (continuation.isActive) bestVoiceTranscript(candidates(partialResults).orEmpty())?.let(preview)
            }
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) { if (continuation.isActive) level(rmsdB) }
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        startListening(intent)
    }

// Some providers show a partial transcript and never deliver a final callback after stopListening.
private suspend fun awaitFinalTranscript(finishing: () -> Boolean, listen: suspend () -> String?): String? =
    supervisorScope {
        val result = async(start = CoroutineStart.UNDISPATCHED) { listen() }
        val finishTimeout = async {
            snapshotFlow(finishing).first { it }
            delay(2000)
        }
        try {
            select {
                result.onAwait { it }
                finishTimeout.onAwait { null }
            }
        } finally {
            result.cancel()
            finishTimeout.cancel()
        }
    }

@Composable
internal fun VoiceTrainingBar(
    dao: JournalDao, seed: TrainingRow,
    finishRequested: Boolean = false,
    listenForPhrase: suspend (SpeechRecognizer, Intent, (String) -> Unit, (Float) -> Unit) -> String? = SpeechRecognizer::listenForVoiceTranscript,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycle = (LocalActivity.current as LifecycleOwner).lifecycle
    val series by remember(seed.id) { dao.observeSeries(seed.id) }.collectAsState(initial = emptyList())
    val scores by remember(seed.id) { dao.observeLastVoiceSeriesResults(seed.id) }.collectAsState(initial = emptyList())
    var listening by remember { mutableStateOf(false) }
    var finishing by remember { mutableStateOf(false) }
    var pauseAfter by remember { mutableStateOf(false) }
    var discarding by remember { mutableStateOf(false) }
    var worker by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    val levels = remember { mutableStateListOf<Float>() }
    var elapsed by rememberSaveable { mutableLongStateOf(0L) }
    val dictation = remember(seed.id) { VoiceDictation() }
    var recognizer by remember { mutableStateOf<SpeechRecognizer?>(null) }
    var status by remember { mutableIntStateOf(R.string.voice_paused) }
    var partial by remember { mutableStateOf("") }
    var firstOpen by rememberSaveable { mutableStateOf(true) }
    val close by rememberUpdatedState(onClose)
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) listening = true else status = R.string.voice_permission
    }

    fun start() {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            status = R.string.voice_unavailable
        } else if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            listening = true
        } else {
            status = R.string.voice_prompt
            permission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    fun finish(pause: Boolean = false) {
        if (discarding) return
        pauseAfter = pause
        if (!listening) close()
        else if (!finishing) {
            finishing = true
            recognizer?.stopListening()
        }
    }

    BackHandler { finish() }
    LaunchedEffect(finishRequested) { if (finishRequested) finish() }
    LaunchedEffect(Unit) {
        if (firstOpen) { firstOpen = false; start() }
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                listening = false
                finishing = false
                partial = ""
                status = R.string.voice_paused
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val active = listening
    val view = LocalView.current
    DisposableEffect(view, active) {
        val previouslyKeptOn = view.keepScreenOn
        if (active) view.keepScreenOn = true
        onDispose { if (active) view.keepScreenOn = previouslyKeptOn }
    }
    LaunchedEffect(active) {
        if (!active) return@LaunchedEffect
        worker = coroutineContext.job
        val language = JournalLanguage.read(context)
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (language == JournalLanguage.Russian) "ru-RU" else "en-US")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val hints = if (language == JournalLanguage.Russian)
                    arrayListOf("серий", "по два выстрела", "десятка", "девятка", "восьмёрка", "часов", "отмени последний")
                else arrayListOf("series", "shots", "score", "o’clock", "undo last shot")
                putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, hints)
            }
        }
        var retryDelay = 500L
        suspend fun saveTranscript(final: String?, preview: String) {
            dictation.accept(final, preview)?.let { phrase ->
                withContext(NonCancellable) { dao.recordVoicePhrase(seed, phrase) }
            }
        }
        try {
            status = R.string.voice_listening
            while (listening && !finishing) {
                val service = recognizer ?: SpeechRecognizer.createSpeechRecognizer(context).also { recognizer = it }
                partial = ""
                val started = SystemClock.elapsedRealtime()
                if (status == R.string.voice_reconnecting) status = R.string.voice_listening
                var failure: SpeechFailure? = null
                var preview = ""
                val line = try {
                    awaitFinalTranscript({ finishing }) {
                        listenForPhrase(service, intent, { text ->
                            partial = text
                            if (text.isNotBlank() && (preview.isEmpty() || parseVoicePhrase(text) != null)) preview = text
                        }) { db ->
                            if (levels.size == 24) levels.removeAt(0)
                            levels.add(((db + 2f) / 12f).coerceIn(0f, 1f))
                        }
                    }
                } catch (cancelled: CancellationException) {
                    if (!discarding && preview.isNotBlank()) saveTranscript(null, preview)
                    throw cancelled
                } catch (error: SpeechFailure) {
                    failure = error
                    null
                }
                // A partial and a final transcript refer to the same audio. Make exactly one journal write.
                saveTranscript(line, preview)
                partial = ""
                if (finishing || !listening) break
                when (failure?.code) {
                    null, SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> retryDelay = 500L
                    else -> {
                        when (failure.code) {
                            SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE, SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> {
                                val baseLanguage = language.locale.language
                                if (intent.getStringExtra(RecognizerIntent.EXTRA_LANGUAGE) == baseLanguage) throw failure
                                intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, baseLanguage)
                            }
                            SpeechRecognizer.ERROR_TOO_MANY_REQUESTS -> retryDelay = 30000L
                            SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_CLIENT,
                            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
                            SpeechRecognizer.ERROR_SERVER, SpeechRecognizer.ERROR_SERVER_DISCONNECTED,
                            SpeechRecognizer.ERROR_AUDIO -> Unit
                            else -> throw failure
                        }
                        // A disconnected recognizer can keep failing even after the service recovers.
                        service.destroy()
                        recognizer = null
                        levels.clear()
                        status = R.string.voice_reconnecting
                        withTimeoutOrNull(retryDelay) {
                            snapshotFlow { finishing || !listening }.first { it }
                        }
                        retryDelay = (retryDelay * 2).coerceAtMost(30000L)
                        continue
                    }
                }
                // Some providers immediately return an empty result when idle. Avoid flooding them with requests.
                if (line.isNullOrBlank() && preview.isBlank() && SystemClock.elapsedRealtime() - started < 500) delay(500)
            }
            if (finishing && !discarding) { if (pauseAfter) status = R.string.voice_paused else close() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: SpeechFailure) {
            status = when (failure.code) {
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> R.string.voice_permission
                SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE, SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> R.string.voice_language
                else -> R.string.voice_service_error
            }
            if (finishing && !discarding) { if (pauseAfter) status = R.string.voice_paused else close() }
        } catch (_: android.database.sqlite.SQLiteException) {
            status = R.string.save_failed
        } catch (_: RuntimeException) {
            status = R.string.voice_service_error
        } finally {
            recognizer?.destroy()
            recognizer = null
            worker = null
            levels.clear()
            partial = ""
            listening = false
            finishing = false
        }
    }

    LaunchedEffect(active) {
        if (!active) return@LaunchedEffect
        val initial = elapsed
        val start = SystemClock.elapsedRealtime()
        try {
            while (true) {
                elapsed = initial + SystemClock.elapsedRealtime() - start
                delay(250)
            }
        } finally { elapsed = initial + SystemClock.elapsedRealtime() - start }
    }

    val colors = MaterialTheme.colorScheme
    val last = series.find { it.id == scores.firstOrNull()?.seriesId }
    val feedback = when {
        finishing -> stringResource(R.string.voice_finishing)
        status != R.string.voice_listening -> stringResource(status)
        partial.isNotBlank() -> partial
        last != null -> stringResource(R.string.voice_series_scores, last.position + 1,
            scores.joinToString(" · ") { it.value })
        series.isNotEmpty() -> stringResource(R.string.history_series_count, series.size)
        else -> stringResource(R.string.voice_listening)
    }
    val enabled = !finishing && !discarding
    Surface(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        shape = RoundedCornerShape(28.dp), color = colors.surfaceContainerHigh,
        tonalElevation = 2.dp, shadowElevation = 3.dp) {
        Column(Modifier.padding(horizontal = 6.dp, vertical = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = {
                    discarding = true
                    scope.launch {
                        worker?.cancelAndJoin()
                        try {
                            dao.deleteTraining(seed.id)
                            close()
                        } catch (_: android.database.sqlite.SQLiteException) { status = R.string.save_failed }
                        finally { discarding = false }
                    }
                }, enabled = enabled) {
                    Icon(painterResource(R.drawable.ic_history_delete), stringResource(R.string.voice_discard),
                        tint = colors.onSurfaceVariant, modifier = Modifier.size(20.dp))
                }
                Box(Modifier.size(7.dp).background(if (active) colors.error else colors.outline, CircleShape))
                Spacer(Modifier.width(6.dp))
                val seconds = elapsed / 1000
                Text("${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}",
                    style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"), maxLines = 1)
                Canvas(Modifier.weight(1f).height(24.dp).padding(horizontal = 8.dp)) {
                    val step = 4.dp.toPx()
                    val count = (size.width / step).toInt().coerceIn(0, 24)
                    for (i in 0 until count) {
                        val amp = levels.getOrNull(levels.size - count + i) ?: 0f
                        val half = 1.dp.toPx() + amp * (size.height / 2 - 2.dp.toPx())
                        val x = size.width - (count - i - 0.5f) * step
                        drawLine(colors.primary, Offset(x, center.y - half), Offset(x, center.y + half),
                            2.dp.toPx(), StrokeCap.Round)
                    }
                }
                IconButton(onClick = { if (active) finish(pause = true) else start() }, enabled = enabled) {
                    Icon(painterResource(if (active) R.drawable.ic_voice_pause else R.drawable.ic_microphone),
                        stringResource(if (active) R.string.voice_pause else R.string.voice_resume))
                }
                FilledIconButton(onClick = { finish() }, enabled = enabled) {
                    Icon(painterResource(R.drawable.ic_voice_done), stringResource(R.string.voice_done))
                }
            }
            Text(feedback, Modifier.padding(start = 14.dp, end = 14.dp, bottom = 5.dp),
                color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
                maxLines = if (status == R.string.voice_listening) 1 else 3, overflow = TextOverflow.Ellipsis)
        }
    }
}
