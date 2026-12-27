package com.textvoice.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.speech.tts.TextToSpeech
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
        acceptSelectedText(intent)
        refreshPages()
        if (!prefs.getBoolean("setup_complete", false)) {
            editor.postDelayed({ startSetupWizard() }, 350)
        }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        acceptSelectedText(intent)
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
            text = "Библиотека глав ранобэ"; textSize = 14f
            gravity = Gravity.CENTER; setTextColor(0xFF52606D.toInt()); setPadding(0, 0, 0, 5)
        })
        root.addView(button("Настройка TextVoice") { startSetupWizard() }, LinearLayout.LayoutParams(-1, -2))
        editor = EditText(this).apply {
            hint = "Выделенный текст главы появится здесь"
            gravity = Gravity.TOP or Gravity.START; minLines = 3; maxLines = 5; setTextSize(14f)
            setPadding(10, 8, 10, 8); setBackgroundColor(0xFFFFFFFF.toInt())
        }
        root.addView(editor, LinearLayout.LayoutParams(-1, -2))
        root.addView(button("Сохранить как новую главу") { saveEditorPage() }, LinearLayout.LayoutParams(-1, -2))
        root.addView(caption("Сохранённые главы — нажми на главу, чтобы выбрать её"))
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
        root.addView(button("Читать выбранную главу") { launchReader() }, LinearLayout.LayoutParams(-1, -2))
        root.addView(button("Продолжить с места остановки") { continueReading() }, LinearLayout.LayoutParams(-1, -2))
        setContentView(root)
    }

    private fun startSetupWizard() {
        checkTtsForWizard()
    }

    private fun checkTtsForWizard() {
        val probe = TextToSpeech(this) { status ->
            val ok = status == TextToSpeech.SUCCESS
            probeSafeShutdown()
            AlertDialog.Builder(this)
                .setTitle("Шаг 1 из 5 — движок озвучивания")
                .setMessage(if (ok) "Системный Text-to-Speech запускается. Далее выберем язык и скорость." else
                    "Не удалось запустить системный Text-to-speech. Открой настройки TTS и установи голосовые данные.")
                .setPositiveButton(if (ok) "Далее" else "Настройки TTS") { _, _ ->
                    if (ok) showLanguageStep() else openTtsSettings()
                }
                .setNegativeButton("Позже", null)
                .show()
        }
        pendingProbe = probe
    }

    private var pendingProbe: TextToSpeech? = null
    private fun probeSafeShutdown() {
        pendingProbe?.shutdown()
        pendingProbe = null
    }

    private fun showLanguageStep() {
        val choices = arrayOf("Русский", "Українська", "English")
        AlertDialog.Builder(this)
            .setTitle("Шаг 2 из 5 — язык чтения")
            .setSingleChoiceItems(choices, language.selectedItemPosition) { dialog, which ->
                language.setSelection(which)
                dialog.dismiss()
                showSpeedStep()
            }
            .setNegativeButton("Пропустить") { _, _ -> showSpeedStep() }
            .show()
    }

    private fun showSpeedStep() {
        AlertDialog.Builder(this)
            .setTitle("Шаг 3 из 5 — скорость")
            .setMessage("Установи скорость ползунком на главном экране. Диапазон: 0,5×–2,5×. Во время чтения скорость также меняется кнопками в шторке.")
            .setPositiveButton("Далее") { _, _ -> showImportStep() }
            .show()
    }

    private fun showImportStep() {
        AlertDialog.Builder(this)
            .setTitle("Шаг 4 из 5 — добавление глав из браузера")
            .setMessage("Открой главу ранобэ в браузере, выдели текст долгим нажатием и найди в меню выделения пункт TextVoice или «Обработать текст». Выбор этого пункта сохранит выделенный фрагмент как новую главу.\n\nВажно: Android показывает такую команду не во всех браузерах. Выделяй всю главу целиком. Если пункта TextVoice нет, этот браузер не поддерживает ACTION_PROCESS_TEXT.")
            .setPositiveButton("Далее") { _, _ -> showMiuiStep() }
            .show()
    }

    private fun showMiuiStep() {
        AlertDialog.Builder(this)
            .setTitle("Шаг 5 из 5 — работа в фоне")
            .setMessage("Для более устойчивого чтения на MIUI вручную разреши TextVoice автозапуск и установи для батареи режим «Нет ограничений». Это уменьшает вероятность остановки службы, но не гарантирует защиту от принудительного закрытия или нехватки памяти.\n\nКнопка откроет сведения о приложении. Изменения выполняй только если согласен.")
            .setPositiveButton("Открыть настройки приложения") { _, _ -> openAppSettings(); finishWizard() }
            .setNeutralButton("Завершить") { _, _ -> finishWizard() }
            .setNegativeButton("Позже", null)
            .show()
    }

    private fun finishWizard() {
        prefs.edit().putBoolean("setup_complete", true).apply()
        AlertDialog.Builder(this)
            .setTitle("Настройка завершена")
            .setMessage("Теперь проверь добавление выделенной главы из браузера, затем нажми «Читать выбранную главу». Управление воспроизведением, скоростью и голосом находится в шторке уведомлений. Повторно открыть эту настройку можно кнопкой вверху.")
            .setPositiveButton("Понятно", null)
            .show()
    }

    private fun openTtsSettings() {
        try { startActivity(Intent("com.android.settings.TTS_SETTINGS")) }
        catch (_: Exception) { Toast.makeText(this, "Открой Настройки Android → Спец. возможности → Вывод текста в речь", Toast.LENGTH_LONG).show() }
    }

    private fun openAppSettings() {
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        } catch (_: Exception) {
            Toast.makeText(this, "Открой настройки TextVoice вручную", Toast.LENGTH_SHORT).show()
        }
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
        if (text.isBlank()) { Toast.makeText(this, "Пустая глава не сохранена", Toast.LENGTH_SHORT).show(); return }
        val arr = pages()
        for (i in 0 until arr.length()) {
            val old = arr.optJSONObject(i)?.optString("text").orEmpty()
            if (old == text) {
                selectedPage = i
                Toast.makeText(this, "Этот текст уже сохранён: глава №${i + 1}", Toast.LENGTH_SHORT).show()
                refreshPages(); return
            }
        }
        arr.put(JSONObject().put("text", text).put("savedAt", System.currentTimeMillis()))
        prefs.edit().putString("pages", arr.toString()).putInt("lastPage", arr.length() - 1).apply()
        selectedPage = arr.length() - 1
        editor.setText("")
        refreshPages()
        Toast.makeText(this, "Сохранена глава №${selectedPage + 1}", Toast.LENGTH_SHORT).show()
    }

    private fun saveEditorPage() = savePage(editor.text.toString())

    private fun acceptSelectedText(source: Intent?) {
        if (source?.action == Intent.ACTION_PROCESS_TEXT) {
            val selected = source.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
            if (!selected.isNullOrBlank()) savePage(selected)
            else Toast.makeText(this, "Браузер не передал выделенный текст", Toast.LENGTH_LONG).show()
        }
    }

    private fun refreshPages() {
        if (!::pagesBox.isInitialized) return
        pagesBox.removeAllViews()
        val arr = pages()
        if (arr.length() == 0) {
            pagesBox.addView(caption("Пока нет глав. В браузере выдели текст → меню выделения → TextVoice / «Обработать текст»."))
            return
        }
        selectedPage = selectedPage.coerceIn(0, arr.length() - 1)
        for (i in 0 until arr.length()) {
            val text = arr.optJSONObject(i)?.optString("text").orEmpty()
            val preview = text.replace(Regex("\\s+"), " ").take(95)
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(button((if (i == selectedPage) "▶ " else "") + "Глава №${i + 1}\n" + preview) {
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

    private fun launchReader() {
        val arr = pages()
        if (arr.length() == 0) { Toast.makeText(this, "Сначала добавь текст главы из браузера", Toast.LENGTH_SHORT).show(); return }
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

    override fun onDestroy() {
        probeSafeShutdown()
        super.onDestroy()
    }
}