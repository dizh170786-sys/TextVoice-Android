package com.textvoice.app

import android.app.*
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.*
import android.widget.*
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
    }

    private var engine: TextToSpeech? = null
    private var ready = false
    private var lines: List<String> = emptyList()
    private var lineIndex = 0
    private var speechRate = 1f
    private var languageTag = "ru-RU"
    private var paused = false
    private var panel: View? = null
    private var windowManager: WindowManager? = null
    private var panelParams: WindowManager.LayoutParams? = null
    private var statusText: TextView? = null
    private var playPause: Button? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        engine = TextToSpeech(this, this)
        engine?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onError(utteranceId: String?) {
                statusText?.post { statusText?.text = "Ошибка озвучивания" }
            }
            override fun onDone(utteranceId: String?) {
                if (utteranceId?.startsWith("tv_line_") == true && !paused) {
                    statusText?.post {
                        if (lineIndex < lines.lastIndex) { lineIndex++; speakLine() }
                        else {
                            statusText?.text = "Текст дочитан"
                            playPause?.text = "Пуск"
                            paused = true
                        }
                    }
                }
            }
        })
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                lines = intent.getStringExtra(EXTRA_TEXT).orEmpty().lines().map { it.trim() }.filter { it.isNotEmpty() }
                lineIndex = 0
                speechRate = intent.getFloatExtra(EXTRA_SPEED, 1f).coerceIn(0.5f, 2.5f)
                languageTag = intent.getStringExtra(EXTRA_LANG) ?: "ru-RU"
                paused = false
                startForeground(7, makeNotification())
                showPanel()
                if (ready) speakLine()
            }
            ACTION_PLAY -> { paused = false; speakLine() }
            ACTION_PAUSE -> { paused = true; engine?.stop(); refreshStatus() }
            ACTION_STOP -> stopReading()
            ACTION_NEXT -> { if (lineIndex < lines.lastIndex) lineIndex++; paused = false; speakLine() }
            ACTION_PREV -> { if (lineIndex > 0) lineIndex--; paused = false; speakLine() }
        }
        return START_NOT_STICKY
    }

    override fun onInit(result: Int) {
        ready = result == TextToSpeech.SUCCESS
        if (ready && lines.isNotEmpty() && !paused) speakLine()
        else if (!ready) statusText?.post { statusText?.text = "Не удалось запустить TTS" }
    }

    private fun speakLine() {
        if (!ready || paused || lines.isEmpty()) return
        if (lineIndex !in lines.indices) { statusText?.text = "Текст дочитан"; return }
        val languageResult = engine?.setLanguage(Locale.forLanguageTag(languageTag))
        engine?.setSpeechRate(speechRate)
        if (languageResult == TextToSpeech.LANG_MISSING_DATA || languageResult == TextToSpeech.LANG_NOT_SUPPORTED) {
            statusText?.text = "Нет установленного голоса: $languageTag"
        } else {
            statusText?.text = "Строка " + (lineIndex + 1) + " из " + lines.size
            playPause?.text = "Пауза"
            engine?.speak(lines[lineIndex], TextToSpeech.QUEUE_FLUSH, null, "tv_line_" + lineIndex)
        }
    }

    private fun stopReading() {
        paused = true; engine?.stop()
        statusText?.text = "Остановлено"; playPause?.text = "Пуск"
    }

    private fun refreshStatus() {
        statusText?.text = "Пауза · строка " + (lineIndex + 1) + " из " + lines.size
        playPause?.text = "Продолжить"
    }

    private fun sendCommand(actionName: String) {
        startService(Intent(this, TtsService::class.java).setAction(actionName))
    }

    private fun showPanel() {
        if (panel != null) return
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(10, 8, 10, 8)
            setBackgroundColor(0xEE102A43.toInt())
        }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val dragHandle = TextView(this).apply {
            text = "TextVoice  ⋮⋮"; textSize = 14f; setTextColor(0xFFFFFFFF.toInt()); setPadding(6, 6, 10, 6)
        }
        header.addView(dragHandle, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(Button(this).apply { text = "×"; setOnClickListener { closePanelAndService() } })
        card.addView(header)
        statusText = TextView(this).apply {
            text = "Подготовка…"; textSize = 12f; setTextColor(0xFFFFFFFF.toInt()); setPadding(6, 2, 6, 6)
        }
        card.addView(statusText)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(control("◀") { sendCommand(ACTION_PREV) }, LinearLayout.LayoutParams(0, -2, 1f))
        playPause = control("Пауза") { if (paused) sendCommand(ACTION_PLAY) else sendCommand(ACTION_PAUSE) }
        row.addView(playPause, LinearLayout.LayoutParams(0, -2, 1.5f))
        row.addView(control("▶|") { sendCommand(ACTION_NEXT) }, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(control("■") { sendCommand(ACTION_STOP) }, LinearLayout.LayoutParams(0, -2, 1f))
        card.addView(row)
        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE
        panelParams = WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            type, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = 100 }
        windowManager?.addView(card, panelParams)
        panel = card
        dragHandle.setOnTouchListener(object : View.OnTouchListener {
            private var initialX = 0; private var initialY = 0; private var downX = 0f; private var downY = 0f
            override fun onTouch(view: View, event: MotionEvent): Boolean {
                val p = panelParams ?: return false
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> { initialX = p.x; initialY = p.y; downX = event.rawX; downY = event.rawY; return true }
                    MotionEvent.ACTION_MOVE -> {
                        p.x = initialX + (event.rawX - downX).toInt()
                        p.y = initialY + (event.rawY - downY).toInt()
                        windowManager?.updateViewLayout(card, p); return true
                    }
                }
                return true
            }
        })
    }

    private fun control(label: String, action: () -> Unit) = Button(this).apply {
        text = label; textSize = 12f; setPadding(2, 2, 2, 2); setOnClickListener { action() }
    }

    private fun closePanelAndService() {
        removePanel(); stopReading(); stopForeground(true); stopSelf()
    }

    private fun removePanel() {
        try { panel?.let { windowManager?.removeView(it) } } catch (_: Exception) {}
        panel = null
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL_ID, "TextVoice озвучивание", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun makeNotification(): Notification {
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL_ID) else Notification.Builder(this)
        return builder.setContentTitle("TextVoice").setContentText("Озвучивание текста работает")
            .setSmallIcon(android.R.drawable.ic_media_play).setOngoing(true).build()
    }

    override fun onDestroy() {
        removePanel(); engine?.stop(); engine?.shutdown(); super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
