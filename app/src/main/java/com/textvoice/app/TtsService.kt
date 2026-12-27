package com.textvoice.app

import android.app.*
import android.content.Intent
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.media.MediaMetadata
import java.util.Locale

class TtsService : Service(), TextToSpeech.OnInitListener {
    companion object {
        const val ACTION_START = "textvoice.START"
        const val ACTION_PLAY = "textvoice.PLAY"
        const val ACTION_PAUSE = "textvoice.PAUSE"
        const val ACTION_STOP = "textvoice.STOP"
        const val ACTION_NEXT = "textvoice.NEXT"
        const val ACTION_PREV = "textvoice.PREV"
        const val EXTRA_TEXT = "text"
        const val EXTRA_SPEED = "speed"
        const val EXTRA_LANG = "language"
        private const val CHANNEL_ID = "textvoice_reader"
        private const val NOTIFICATION_ID = 7
        private const val PREFS = "reader_state"
    }

    private var engine: TextToSpeech? = null
    private var ready = false
    private var lines: List<String> = emptyList()
    private var lineIndex = 0
    private var speechRate = 1f
    private var languageTag = "ru-RU"
    private var paused = true
    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        val saved = getSharedPreferences(PREFS, MODE_PRIVATE)
        lines = saved.getString("text", "").orEmpty().lines().map { it.trim() }.filter { it.isNotEmpty() }
        lineIndex = saved.getInt("line", 0).coerceIn(0, (lines.size - 1).coerceAtLeast(0))
        speechRate = saved.getFloat("speed", 1f).coerceIn(0.5f, 2.5f)
        languageTag = saved.getString("language", "ru-RU") ?: "ru-RU"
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
                runOnMain { paused = true; saveState(); updateNotification("Ошибка озвучивания") }
            }
            override fun onDone(utteranceId: String?) {
                if (utteranceId?.startsWith("tv_line_") == true) runOnMain {
                    if (!paused) {
                        if (lineIndex < lines.lastIndex) {
                            lineIndex++
                            saveState()
                            speakLine()
                        } else {
                            paused = true
                            saveState()
                            updateNotification("Текст дочитан")
                        }
                    }
                }
            }
        })
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_START) {
            lines = intent.getStringExtra(EXTRA_TEXT).orEmpty().lines().map { it.trim() }.filter { it.isNotEmpty() }
            lineIndex = 0
            speechRate = intent.getFloatExtra(EXTRA_SPEED, 1f).coerceIn(0.5f, 2.5f)
            languageTag = intent.getStringExtra(EXTRA_LANG) ?: "ru-RU"
            paused = false
            saveState()
        } else if (intent == null) {
            // Android/MIUI may recreate a sticky foreground service after reclaiming its process.
            // Restore the last text and reading position from local preferences.
        } else {
            handleAction(intent.action)
        }

        startForeground(NOTIFICATION_ID, buildNotification("Подготовка озвучивания…"))
        updatePlaybackState()
        if (ready && !paused && lines.isNotEmpty()) speakLine()
        return START_STICKY
    }

    private fun handleAction(action: String?) {
        when (action) {
            ACTION_PLAY -> { paused = false; saveState(); if (ready) speakLine(); updateNotification("Чтение продолжается") }
            ACTION_PAUSE -> { paused = true; engine?.stop(); saveState(); updateNotification("Пауза") }
            ACTION_STOP -> {
                paused = true
                engine?.stop()
                getSharedPreferences(PREFS, MODE_PRIVATE).edit().clear().apply()
                stopForeground(true)
                stopSelf()
            }
            ACTION_NEXT -> {
                if (lineIndex < lines.lastIndex) lineIndex++
                paused = false; saveState(); if (ready) speakLine()
            }
            ACTION_PREV -> {
                if (lineIndex > 0) lineIndex--
                paused = false; saveState(); if (ready) speakLine()
            }
        }
        updatePlaybackState()
        if (action != ACTION_STOP) updateNotification()
    }

    override fun onInit(result: Int) {
        ready = result == TextToSpeech.SUCCESS
        if (ready && !paused && lines.isNotEmpty()) speakLine()
        else if (!ready) updateNotification("Не удалось запустить системный TTS")
    }

    private fun speakLine() {
        if (!ready || paused || lines.isEmpty()) return
        if (lineIndex !in lines.indices) {
            paused = true; saveState(); updateNotification("Текст дочитан"); return
        }
        val languageResult = engine?.setLanguage(Locale.forLanguageTag(languageTag))
        engine?.setSpeechRate(speechRate)
        if (languageResult == TextToSpeech.LANG_MISSING_DATA || languageResult == TextToSpeech.LANG_NOT_SUPPORTED) {
            paused = true; saveState(); updateNotification("Не установлен голос: $languageTag")
        } else {
            updateNotification("Строка " + (lineIndex + 1) + " из " + lines.size)
            updatePlaybackState()
            engine?.speak(lines[lineIndex], TextToSpeech.QUEUE_FLUSH, null, "tv_line_" + lineIndex)
        }
    }

    private fun saveState() {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putString("text", lines.joinToString("\n"))
            .putInt("line", lineIndex)
            .putFloat("speed", speechRate)
            .putString("language", languageTag)
            .putBoolean("paused", paused)
            .apply()
    }

    private fun runOnMain(action: () -> Unit) {
        android.os.Handler(mainLooper).post(action)
    }

    private fun pendingAction(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, TtsService::class.java).setAction(action)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)
        return PendingIntent.getService(this, requestCode, intent, flags)
    }

    private fun buildNotification(message: String? = null): Notification {
        val isPlaying = !paused
        val builder = if (Build.VERSION.SDK_INT >= 26)
            Notification.Builder(this, CHANNEL_ID) else Notification.Builder(this)
        builder.setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("TextVoice")
            .setContentText(message ?: if (lines.isEmpty()) "Готово к чтению" else "Строка " + (lineIndex + 1) + " из " + lines.size)
            .setSubText("Чтение текста")
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .addAction(Notification.Action.Builder(android.R.drawable.ic_media_previous, "Назад", pendingAction(ACTION_PREV, 11)).build())
            .addAction(Notification.Action.Builder(
                if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                if (isPlaying) "Пауза" else "Пуск",
                pendingAction(if (isPlaying) ACTION_PAUSE else ACTION_PLAY, 12)
            ).build())
            .addAction(Notification.Action.Builder(android.R.drawable.ic_media_next, "Вперёд", pendingAction(ACTION_NEXT, 13)).build())
            .addAction(Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel, "Стоп", pendingAction(ACTION_STOP, 14)).build())

        val token = session?.sessionToken
        if (token != null) {
            builder.setStyle(Notification.MediaStyle().setMediaSession(token).setShowActionsInCompactView(0, 1, 2))
        }
        return builder.build()
    }

    private fun updateNotification(message: String? = null) {
        updatePlaybackState()
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
            .notify(NOTIFICATION_ID, buildNotification(message))
    }

    private fun updatePlaybackState() {
        val state = if (paused) PlaybackState.STATE_PAUSED else PlaybackState.STATE_PLAYING
        val actions = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_STOP
        session?.setPlaybackState(PlaybackState.Builder().setActions(actions)
            .setState(state, lineIndex.toLong(), if (paused) 0f else 1f).build())
        session?.setMetadata(MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, "Строка " + (lineIndex + 1) + " из " + lines.size)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, "TextVoice")
            .build())
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL_ID, "TextVoice — управление чтением", NotificationManager.IMPORTANCE_LOW)
            channel.description = "Постоянные кнопки управления озвучиванием в шторке уведомлений"
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        engine?.stop()
        engine?.shutdown()
        session?.isActive = false
        session?.release()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
