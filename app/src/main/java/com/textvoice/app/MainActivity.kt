package com.textvoice.app

import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.*

class MainActivity : Activity() {
    private lateinit var editor: EditText
    private lateinit var speed: SeekBar
    private lateinit var speedLabel: TextView
    private lateinit var language: Spinner

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildScreen()
        acceptSharedText(intent)
    }

    private fun buildScreen() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 16, 16, 12)
            setBackgroundColor(0xFFF2F5F7.toInt())
        }
        root.addView(TextView(this).apply {
            text = "TextVoice"; textSize = 27f; gravity = Gravity.CENTER
            setTextColor(0xFF102A43.toInt()); setPadding(0, 4, 0, 2)
        }, LinearLayout.LayoutParams(-1, -2))
        root.addView(TextView(this).apply {
            text = "Читай скопированный текст вслух"; textSize = 13f
            gravity = Gravity.CENTER; setTextColor(0xFF52606D.toInt()); setPadding(0, 0, 0, 12)
        })
        editor = EditText(this).apply {
            hint = "Вставьте текст или используйте «Поделиться»…"
            gravity = Gravity.TOP or Gravity.START; minLines = 7; setTextSize(16f)
            setPadding(12, 12, 12, 12); setBackgroundColor(0xFFFFFFFF.toInt())
        }
        root.addView(editor, LinearLayout.LayoutParams(-1, 0, 1f))
        val clipboardRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        clipboardRow.addView(button("Вставить из буфера") { pasteClipboard() }, LinearLayout.LayoutParams(0, -2, 1f))
        clipboardRow.addView(button("Очистить") { editor.text.clear() }, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(clipboardRow)
        root.addView(caption("Язык"))
        language = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("Русский", "Українська", "English"))
        }
        root.addView(language)
        speedLabel = caption("Скорость: 1.0×")
        root.addView(speedLabel)
        speed = SeekBar(this).apply {
            max = 20; progress = 5
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) {
                    speedLabel.text = "Скорость: %.1f×".format(0.5f + value * 0.1f)
                }
                override fun onStartTrackingTouch(bar: SeekBar?) {}
                override fun onStopTrackingTouch(bar: SeekBar?) {}
            })
        }
        root.addView(speed)
        root.addView(button("Запустить плавающую панель") { launchReader() }, LinearLayout.LayoutParams(-1, -2))
        root.addView(TextView(this).apply {
            text = "Панель можно перетаскивать за заголовок. Для работы поверх других приложений потребуется разрешение."
            textSize = 12f; setTextColor(0xFF52606D.toInt()); setPadding(2, 8, 2, 0)
        })
        setContentView(root)
    }

    private fun caption(value: String) = TextView(this).apply {
        text = value; textSize = 14f; setTextColor(0xFF243B53.toInt()); setPadding(0, 10, 0, 2)
    }

    private fun button(value: String, action: () -> Unit) = Button(this).apply {
        text = value; textSize = 13f; setOnClickListener { action() }
    }

    private fun pasteClipboard() {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val item = clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)
        val value = item?.coerceToText(this)?.toString()
        if (value.isNullOrBlank()) Toast.makeText(this, "Буфер обмена пуст", Toast.LENGTH_SHORT).show()
        else editor.setText(value)
    }

    private fun acceptSharedText(source: Intent?) {
        if (source?.action == Intent.ACTION_SEND && source.type == "text/plain")
            source.getStringExtra(Intent.EXTRA_TEXT)?.let { editor.setText(it) }
    }

    private fun launchReader() {
        val text = editor.text.toString().trim()
        if (text.isEmpty()) {
            Toast.makeText(this, "Сначала добавьте текст", Toast.LENGTH_SHORT).show(); return
        }
        if (!Settings.canDrawOverlays(this)) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            Toast.makeText(this, "Разрешите показ поверх других окон, затем нажмите запуск ещё раз", Toast.LENGTH_LONG).show()
            return
        }
        val tags = listOf("ru-RU", "uk-UA", "en-US")
        val service = Intent(this, TtsService::class.java).apply {
            action = TtsService.ACTION_START
            putExtra(TtsService.EXTRA_TEXT, text)
            putExtra(TtsService.EXTRA_SPEED, 0.5f + speed.progress * 0.1f)
            putExtra(TtsService.EXTRA_LANG, tags[language.selectedItemPosition.coerceIn(0, 2)])
        }
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(service) else startService(service)
    }
}
