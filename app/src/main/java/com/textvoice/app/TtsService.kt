package com.textvoice.app

import android.app.*
import android.content.Intent
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.media.MediaMetadata
import org.json.JSONArray
import java.util.Locale

class TtsService : Service(), TextToSpeech.OnInitListener {
    companion object {
        const val ACTION_START = "textvoice.START"
        const val ACTION_PLAY = "textvoice.PLAY"
        const val ACTION_PAUSE = "textvoice.PAUSE"
        const val ACTION_STOP = "textvoice.STOP"
        const val ACTION_NEXT = "textvoice.NEXT"
        const val ACTION_PREV = "textvoice.PREV"
        const val ACTION_SLOWER = "textvoice.SLOWER"
        const val ACTION_FASTER = "textvoice.FASTER"
        const val ACTION_SET_SPEED = "textvoice.SET_SPEED"
        const val ACTION_NEXT_SENTENCE = "textvoice.NEXT_SENTENCE"
        const val ACTION_PREV_SENTENCE = "textvoice.PREV_SENTENCE"
        const val ACTION_NEXT_VOICE = "textvoice.NEXT_VOICE"
        const val ACTION_SEEK_TO_OFFSET = "textvoice.SEEK_TO_OFFSET"
        const val ACTION_SET_LANGUAGE = "textvoice.SET_LANGUAGE"
        const val EXTRA_TEXT_OFFSET = "text_offset"
        const val EXTRA_PAGES = "pages_json"
        const val EXTRA_PAGE_INDEX = "page_index"
        const val EXTRA_RESUME = "resume_position"
        const val EXTRA_SPEED = "speed"
        const val EXTRA_LANG = "language"
        private const val CHANNEL_ID = "textvoice_reader"
        private const val NOTIFICATION_ID = 7
        private const val PREFS = "reader_state"
    }

    private var engine: TextToSpeech? = null
    private var ready = false
    private var pages = JSONArray()
    private var lines: List<String> = emptyList()
    private var sentenceStarts: List<Int> = emptyList()
    private var sentenceEnds: List<Int> = emptyList()
    private var pageIndex = 0
    private var lineIndex = 0
    private var speechRate = 1f
    private var languageTag = "ru-RU"
    private var availableVoices: List<android.speech.tts.Voice> = emptyList()
    private var currentVoiceName: String? = null
    private var pendingVoiceChange = false
    private var paused = true
    private var session: MediaSession? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        val powerManager = getSystemService(POWER_SERVICE) as PowerManager
        wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TextVoice:Reading").apply {
            setReferenceCounted(false)
        }
        val saved = getSharedPreferences(PREFS, MODE_PRIVATE)
        pages = try { JSONArray(saved.getString("pages", "[]")) } catch (_: Exception) { JSONArray() }
        pageIndex = saved.getInt("page", 0).coerceIn(0, (pages.length() - 1).coerceAtLeast(0))
        lineIndex = saved.getInt("line", 0)
        loadCurrentPage()
        speechRate = saved.getFloat("speed", 1f).coerceIn(0.5f, 2.5f)
        languageTag = saved.getString("language", "ru-RU") ?: "ru-RU"
        currentVoiceName = saved.getString("voice_name", null)
        paused = saved.getBoolean("paused", true)
        session = MediaSession(this, "TextVoice").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { handleAction(ACTION_PLAY) }
                override fun onPause() { handleAction(ACTION_PAUSE) }
                override fun onSkipToNext() { handleAction(ACTION_NEXT) }
                override fun onSkipToPrevious() { handleAction(ACTION_PREV) }
                override fun onStop() { handleAction(ACTION_STOP) }
            })
            isActive = true
        }
        engine = TextToSpeech(this, this)
        engine?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onError(utteranceId: String?) {
                runOnMain { paused = true; releaseReadingWakeLock(); saveState(); updateNotification("Ошибка озвучивания") }
            }
            override fun onDone(utteranceId: String?) {
                if (utteranceId?.startsWith("tv_line_") == true) runOnMain {
                    if (!paused && lineIndex < lines.lastIndex) {
                        lineIndex++; saveState(); speakLine()
                    } else if (!paused) {
                        paused = true; releaseReadingWakeLock(); saveState(); updateNotification("Страница дочитана")
                    }
                }
            }
        })
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_START) {
            engine?.stop()
            pages = try { JSONArray(intent.getStringExtra(EXTRA_PAGES) ?: "[]") } catch (_: Exception) { JSONArray() }
            val resume = intent.getBooleanExtra(EXTRA_RESUME, false)
            val saved = getSharedPreferences(PREFS, MODE_PRIVATE)
            pageIndex = if (resume) saved.getInt("page", intent.getIntExtra(EXTRA_PAGE_INDEX, 0))
                else intent.getIntExtra(EXTRA_PAGE_INDEX, 0)
            pageIndex = pageIndex.coerceIn(0, (pages.length() - 1).coerceAtLeast(0))
            lineIndex = if (resume) saved.getInt("line", 0) else 0
            loadCurrentPage()
            speechRate = intent.getFloatExtra(EXTRA_SPEED, 1f).coerceIn(0.5f, 2.5f)
            languageTag = intent.getStringExtra(EXTRA_LANG) ?: "ru-RU"
            paused = false; acquireReadingWakeLock(); saveState()
        } else if (intent?.action == ACTION_SET_SPEED) {
            setSpeed(intent.getFloatExtra(EXTRA_SPEED, speechRate))
        } else if (intent?.action == ACTION_SEEK_TO_OFFSET) {
            seekToOffset(intent.getIntExtra(EXTRA_TEXT_OFFSET, 0))
        } else if (intent?.action == ACTION_SET_LANGUAGE) {
            languageTag = intent.getStringExtra(EXTRA_LANG) ?: languageTag
            if (ready) {
                engine?.setLanguage(Locale.forLanguageTag(languageTag))
                currentVoiceName = engine?.voice?.name
                saveState()
                if (!paused) { engine?.stop(); speakLine() }
            }
        } else if (intent != null) handleAction(intent.action)

        startForeground(NOTIFICATION_ID, buildNotification("Подготовка озвучивания…"))
        updatePlaybackState()
        if (!paused && lines.isNotEmpty()) acquireReadingWakeLock() else releaseReadingWakeLock()
        if (ready && !paused && lines.isNotEmpty() &&
            (intent == null || intent.action == ACTION_START)) speakLine()
        return START_STICKY
    }

    private fun loadCurrentPage() {
        val value = pages.optJSONObject(pageIndex)?.optString("text").orEmpty()
        val matches = Regex("[^.!?…\\n]+[.!?…]*").findAll(value).toList()
        val segments = matches.mapNotNull { match ->
            val raw = match.value
            val leading = raw.indexOfFirst { !it.isWhitespace() }.let { if (it < 0) raw.length else it }
            val text = raw.trim()
            if (text.isEmpty()) null else Triple(text, match.range.first + leading, match.range.first + leading + text.length)
        }
        lines = segments.map { it.first }
        sentenceStarts = segments.map { it.second }
        sentenceEnds = segments.map { it.third }
        lineIndex = lineIndex.coerceIn(0, (lines.size - 1).coerceAtLeast(0))
    }

    private fun handleAction(action: String?) {
        when (action) {
            ACTION_PLAY -> { paused = false; acquireReadingWakeLock(); saveState(); if (ready) speakLine() }
            ACTION_PAUSE -> { paused = true; engine?.stop(); releaseReadingWakeLock(); saveState() }
            ACTION_STOP -> {
                paused = true; engine?.stop(); releaseReadingWakeLock()
                saveState()
                stopForeground(true); stopSelf(); return
            }
            ACTION_NEXT -> switchPage(1)
            ACTION_PREV -> switchPage(-1)
            ACTION_NEXT_SENTENCE -> switchSentence(1)
            ACTION_PREV_SENTENCE -> switchSentence(-1)
            ACTION_NEXT_VOICE -> {
                if (ready) selectNextVoice() else pendingVoiceChange = true
            }
            ACTION_SLOWER -> changeSpeed(-0.1f)
            ACTION_FASTER -> changeSpeed(0.1f)
        }
        updatePlaybackState()
        updateNotification()
    }

    private fun changeSpeed(delta: Float) {
        val updated = (speechRate + delta).coerceIn(0.5f, 2.5f)
        if (updated == speechRate) {
            updateNotification(if (delta > 0) "Максимальная скорость" else "Минимальная скорость")
            return
        }
        speechRate = (updated * 10f).toInt() / 10f
        saveState()
        if (!paused && ready) {
            engine?.stop()
            speakLine()
        } else {
            updateNotification()
        }
    }

    private fun setSpeed(value: Float) {
        val updated = (value.coerceIn(0.5f, 2.5f) * 10f).toInt() / 10f
        if (updated == speechRate) return
        speechRate = updated
        saveState()
        if (!paused && ready) {
            engine?.stop()
            speakLine()
        } else updateNotification()
    }

    private fun seekToOffset(offset: Int) {
        if (lines.isEmpty()) { updateNotification("Нет текста для чтения"); return }
        val found = sentenceStarts.indices.firstOrNull { index ->
            offset >= sentenceStarts[index] && offset <= sentenceEnds[index]
        }
        val target = found ?: sentenceStarts.indexOfLast { it <= offset }.coerceAtLeast(0)
        engine?.stop()
        lineIndex = target.coerceIn(0, lines.lastIndex)
        paused = false
        acquireReadingWakeLock()
        saveState()
        if (ready) speakLine()
    }

    private fun switchSentence(delta: Int) {
        if (lines.isEmpty()) { updateNotification("Нет текста для чтения"); return }
        val next = (lineIndex + delta).coerceIn(0, lines.lastIndex)
        if (next == lineIndex) {
            updateNotification(if (delta > 0) "Последнее предложение" else "Первое предложение")
            return
        }
        engine?.stop()
        lineIndex = next
        saveState()
        if (!paused && ready) speakLine() else updateNotification("Предложение ${lineIndex + 1}/${lines.size}")
    }

    private fun switchPage(delta: Int) {
        val next = pageIndex + delta
        if (next !in 0 until pages.length()) { updateNotification("Начало или конец библиотеки"); return }
        engine?.stop()
        pageIndex = next; lineIndex = 0; loadCurrentPage()
        paused = false; acquireReadingWakeLock(); saveState()
        if (ready) speakLine()
    }

    override fun onInit(result: Int) {
        ready = result == TextToSpeech.SUCCESS
        if (ready) {
            availableVoices = try {
                engine?.voices.orEmpty()
                    .filterNot { it.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) == true }
                    .sortedWith(compareBy<android.speech.tts.Voice>({ it.locale.displayName }, { it.name }))
            } catch (_: Exception) { emptyList() }
            val restored = availableVoices.firstOrNull { it.name == currentVoiceName }
            if (restored != null) {
                engine?.setVoice(restored)
                languageTag = restored.locale.toLanguageTag()
            } else {
                engine?.setLanguage(Locale.forLanguageTag(languageTag))
                currentVoiceName = engine?.voice?.name
            }
            saveState()
            if (pendingVoiceChange) {
                pendingVoiceChange = false
                selectNextVoice()
            }
            if (!paused && lines.isNotEmpty()) { acquireReadingWakeLock(); speakLine() } else { releaseReadingWakeLock(); updateNotification() }
        } else updateNotification("Не удалось запустить системный TTS")
    }

    private fun selectNextVoice() {
        if (!ready || availableVoices.isEmpty()) {
            updateNotification("Список голосов пока недоступен")
            return
        }
        val currentIndex = availableVoices.indexOfFirst { it.name == currentVoiceName }
        val nextIndex = if (currentIndex < 0) 0 else (currentIndex + 1) % availableVoices.size
        val voice = availableVoices[nextIndex]
        val result = engine?.setVoice(voice) ?: TextToSpeech.ERROR
        if (result == TextToSpeech.ERROR) {
            updateNotification("Не удалось переключить голос")
            return
        }
        currentVoiceName = voice.name
        languageTag = voice.locale.toLanguageTag()
        saveState()
        if (!paused) {
            engine?.stop()
            speakLine()
        } else updateNotification()
    }

    private fun voiceLabel(): String {
        val voice = availableVoices.firstOrNull { it.name == currentVoiceName }
        return voice?.let { "${it.locale.displayName} — ${it.name}" } ?: "Системный"
    }

    private fun speakLine() {
        if (!ready || paused || lines.isEmpty()) { if (paused || lines.isEmpty()) releaseReadingWakeLock(); return }
        acquireReadingWakeLock()
        if (lineIndex !in lines.indices) { paused = true; saveState(); updateNotification("Страница дочитана"); return }
        val selectedVoice = availableVoices.firstOrNull { it.name == currentVoiceName }
        val languageResult = if (selectedVoice != null) { engine?.setVoice(selectedVoice); TextToSpeech.LANG_AVAILABLE } else engine?.setLanguage(Locale.forLanguageTag(languageTag))
        engine?.setSpeechRate(speechRate)
        if (languageResult == TextToSpeech.LANG_MISSING_DATA || languageResult == TextToSpeech.LANG_NOT_SUPPORTED) {
            paused = true; saveState(); updateNotification("Не установлен голос: $languageTag")
        } else {
            updateNotification("Глава ${pageIndex + 1} • предложение ${lineIndex + 1}/${lines.size}")
            updatePlaybackState()
            engine?.speak(lines[lineIndex], TextToSpeech.QUEUE_FLUSH, null, "tv_line_" + lineIndex)
        }
    }

    private fun saveState() {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putString("pages", pages.toString()).putInt("page", pageIndex).putInt("line", lineIndex)
            .putFloat("speed", speechRate).putString("language", languageTag).putString("voice_name", currentVoiceName)
            .putInt("current_sentence_start", sentenceStarts.getOrNull(lineIndex) ?: -1)
            .putInt("current_sentence_end", sentenceEnds.getOrNull(lineIndex) ?: -1)
            .putBoolean("paused", paused).apply()
        getSharedPreferences("novel_library", MODE_PRIVATE).edit().putInt("lastPage", pageIndex).apply()
    }

    private fun acquireReadingWakeLock() {
        try {
            val lock = wakeLock ?: return
            if (!lock.isHeld) lock.acquire()
        } catch (_: Exception) { }
    }

    private fun releaseReadingWakeLock() {
        try {
            val lock = wakeLock
            if (lock != null && lock.isHeld) lock.release()
        } catch (_: Exception) { }
    }

    private fun runOnMain(action: () -> Unit) { android.os.Handler(mainLooper).post(action) }

    private fun pendingAction(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, TtsService::class.java).setAction(action)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)
        return PendingIntent.getService(this, requestCode, intent, flags)
    }

    private fun buildNotification(message: String? = null): Notification {
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL_ID) else Notification.Builder(this)
        builder.setSmallIcon(android.R.drawable.ic_media_play).setContentTitle("TextVoice — страница ${pageIndex + 1}/${pages.length()}")
            .setContentText(message ?: (if (paused) "Пауза" else "Озвучивание страницы") + " • %.1f×".format(speechRate))
            .setSubText("Голос: ${voiceLabel()} • скорость: %.1f×".format(speechRate))
            .setCategory(Notification.CATEGORY_TRANSPORT).setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false)
            .addAction(Notification.Action.Builder(android.R.drawable.ic_media_previous, "Пред. глава", pendingAction(ACTION_PREV, 11)).build())
            .addAction(Notification.Action.Builder(android.R.drawable.ic_media_rew, "Медленнее", pendingAction(ACTION_SLOWER, 15)).build())
            .addAction(Notification.Action.Builder(android.R.drawable.ic_media_ff, "Быстрее", pendingAction(ACTION_FASTER, 16)).build())
            .addAction(Notification.Action.Builder(if (paused) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause,
                if (paused) "Пуск" else "Пауза", pendingAction(if (paused) ACTION_PLAY else ACTION_PAUSE, 12)).build())
            .addAction(Notification.Action.Builder(android.R.drawable.ic_media_next, "След. глава", pendingAction(ACTION_NEXT, 13)).build())
            .addAction(Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel, "Стоп", pendingAction(ACTION_STOP, 14)).build())
        session?.sessionToken?.let { builder.setStyle(Notification.MediaStyle().setMediaSession(it).setShowActionsInCompactView(0, 1, 2)) }
        return builder.build()
    }

    private fun updateNotification(message: String? = null) {
        updatePlaybackState()
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(NOTIFICATION_ID, buildNotification(message))
    }

    private fun updatePlaybackState() {
        val state = if (paused) PlaybackState.STATE_PAUSED else PlaybackState.STATE_PLAYING
        val actions = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT or
            PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_STOP
        session?.setPlaybackState(PlaybackState.Builder().setActions(actions)
            .setState(state, lineIndex.toLong(), if (paused) 0f else 1f).build())
        session?.setMetadata(MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, "Страница ${pageIndex + 1} из ${pages.length()}")
            .putString(MediaMetadata.METADATA_KEY_ARTIST, "TextVoice").build())
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL_ID, "TextVoice — управление чтением", NotificationManager.IMPORTANCE_LOW)
            channel.description = "Постоянное управление озвучиванием и страницами в шторке"
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        releaseReadingWakeLock()
        engine?.stop(); engine?.shutdown(); session?.isActive = false; session?.release()
        super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder? = null
}
