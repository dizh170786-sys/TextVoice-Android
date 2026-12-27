package com.textvoice.app

import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : Activity() {
    private lateinit var editor: EditText
    private lateinit var speed: SeekBar
    private lateinit var speedLabel: TextView
    private lateinit var language: Spinner
    private lateinit var pagesBox: LinearLayout
    private var selectedPage = 0
    private val prefs by lazy { getSharedPreferences("novel_library", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildScreen()
        acceptSharedText(intent)
        refreshPages()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        acceptSharedText(intent)
        refreshPages()
    }

    private fun buildScreen() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(14, 12, 14, 10)
            setBackgroundColor(0xFFF2F5F7.toInt())
        }
        root.addView(TextView(this).apply {
            text = "TextVoice"; textSize = 27f; gravity = Gravity.CENTER
            setTextColor(0xFF102A43.toInt()); setPadding(0, 4, 0, 2)
        }, LinearLayout.LayoutParams(-1, -2))
        root.addView(TextView(this).apply {
            text = "Библиотека страниц ранобэ"; textSize = 14f
            gravity = Gravity.CENTER; setTextColor(0xFF52606D.toInt()); setPadding(0, 0, 0, 8)
        })
        editor = EditText(this).apply {
            hint = "Текст страницы появится здесь после «Поделиться»"
            gravity = Gravity.TOP or Gravity.START; minLines = 3; maxLines = 5; setTextSize(14f)
            setPadding(10, 8, 10, 8); setBackgroundColor(0xFFFFFFFF.toInt())
        }
        root.addView(editor, LinearLayout.LayoutParams(-1, -2))
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(button("Сохранить страницу") { saveEditorPage() }, LinearLayout.LayoutParams(0, -2, 1f))
        actions.addView(button("Вставить буфер") { pasteClipboard() }, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(actions)
        root.addView(caption("Сохранённые страницы — нажми на страницу, чтобы выбрать её"))
        val scroll = ScrollView(this)
        pagesBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(pagesBox)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(caption("Язык озвучивания"))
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
        root.addView(button("Читать выбранную страницу") { launchReader() }, LinearLayout.LayoutParams(-1, -2))
        root.addView(button("Продолжить с места остановки") { continueReading() }, LinearLayout.LayoutParams(-1, -2))
        setContentView(root)
    }

    private fun caption(value: String) = TextView(this).apply {
        text = value; textSize = 13f; setTextColor(0xFF243B53.toInt()); setPadding(0, 8, 0, 2)
    }

    private fun button(value: String, action: () -> Unit) = Button(this).apply {
        text = value; textSize = 12f; setOnClickListener { action() }
    }

    private fun pages(): JSONArray = try { JSONArray(prefs.getString("pages", "[]")) } catch (_: Exception) { JSONArray() }

    private fun savePage(value: String) {
        val text = value.trim()
        if (text.isBlank()) { Toast.makeText(this, "Пустая страница не сохранена", Toast.LENGTH_SHORT).show(); return }
        val arr = pages()
        for (i in 0 until arr.length()) {
            val old = arr.optJSONObject(i)?.optString("text").orEmpty()
            if (old == text) {
                selectedPage = i
                Toast.makeText(this, "Такая страница уже сохранена: №${i + 1}", Toast.LENGTH_SHORT).show()
                refreshPages(); return
            }
        }
        arr.put(JSONObject().put("text", text).put("savedAt", System.currentTimeMillis()))
        prefs.edit().putString("pages", arr.toString()).putInt("lastPage", arr.length() - 1).apply()
        selectedPage = arr.length() - 1
        editor.setText("")
        refreshPages()
        Toast.makeText(this, "Сохранена страница №${selectedPage + 1}", Toast.LENGTH_SHORT).show()
    }

    private fun saveEditorPage() = savePage(editor.text.toString())

    private fun acceptSharedText(source: Intent?) {
        if (source?.action == Intent.ACTION_SEND && source.type?.startsWith("text/") == true) {
            val shared = source.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
                ?: source.getStringExtra(Intent.EXTRA_TEXT)
            if (!shared.isNullOrBlank()) savePage(shared)
        }
    }

    private fun refreshPages() {
        if (!::pagesBox.isInitialized) return
        pagesBox.removeAllViews()
        val arr = pages()
        if (arr.length() == 0) {
            pagesBox.addView(caption("Пока нет страниц. В браузере выдели текст страницы ранобэ → Поделиться → TextVoice."))
            return
        }
        selectedPage = selectedPage.coerceIn(0, arr.length() - 1)
        for (i in 0 until arr.length()) {
            val text = arr.optJSONObject(i)?.optString("text").orEmpty()
            val preview = text.replace(Regex("\\s+"), " ").take(95)
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(button((if (i == selectedPage) "▶ " else "") + "Страница №${i + 1}\n" + preview) {
                selectedPage = i; editor.setText(text); refreshPages()
            }, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(button("Удалить") {
                val updated = JSONArray()
                for (j in 0 until arr.length()) if (j != i) updated.put(arr.get(j))
                prefs.edit().putString("pages", updated.toString()).apply()
                selectedPage = (selectedPage - if (i < selectedPage) 1 else 0).coerceIn(0, (updated.length() - 1).coerceAtLeast(0))
                refreshPages()
            })
            pagesBox.addView(row)
        }
    }

    private fun pasteClipboard() {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val item = clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)
        val value = item?.coerceToText(this)?.toString()
        if (value.isNullOrBlank()) Toast.makeText(this, "Буфер обмена пуст", Toast.LENGTH_SHORT).show()
        else editor.setText(value)
    }

    private fun launchReader() {
        val arr = pages()
        if (arr.length() == 0) { Toast.makeText(this, "Сначала сохраните страницу через «Поделиться»", Toast.LENGTH_SHORT).show(); return }
        startReading(arr, selectedPage)
    }

    private fun continueReading() {
        val arr = pages()
        if (arr.length() == 0) { Toast.makeText(this, "Библиотека пока пуста", Toast.LENGTH_SHORT).show(); return }
        val index = prefs.getInt("lastPage", selectedPage).coerceIn(0, arr.length() - 1)
        startReading(arr, index)
    }

    private fun startReading(arr: JSONArray, index: Int) {
        val tags = listOf("ru-RU", "uk-UA", "en-US")
        val service = Intent(this, TtsService::class.java).apply {
            action = TtsService.ACTION_START
            putExtra(TtsService.EXTRA_PAGES, arr.toString())
            putExtra(TtsService.EXTRA_PAGE_INDEX, index)
            putExtra(TtsService.EXTRA_SPEED, 0.5f + speed.progress * 0.1f)
            putExtra(TtsService.EXTRA_LANG, tags[language.selectedItemPosition.coerceIn(0, 2)])
        }
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(service) else startService(service)
        Toast.makeText(this, "Управление чтением находится в шторке", Toast.LENGTH_LONG).show()
    }
}
