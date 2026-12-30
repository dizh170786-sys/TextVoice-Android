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
import android.text.SpannableString
import android.text.style.BackgroundColorSpan
import java.text.BreakIterator
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : Activity() {
    private lateinit var editor: EditText
    private lateinit var speed: SeekBar
    private lateinit var speedLabel: TextView
    private lateinit var language: Spinner
    private lateinit var sentencePreview: TextView
    private lateinit var pagesBox: LinearLayout
    private var selectedPage = 0
    private val uiHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val readingUiTicker = object : Runnable {
        override fun run() {
            updateLiveReadingUi()
            uiHandler.postDelayed(this, 400L)
        }
    }
    private val prefs by lazy { getSharedPreferences("novel_library", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildScreen()
        refreshPages()
        if (!prefs.getBoolean("setup_complete", false)) {
            editor.postDelayed({ startSetupWizard() }, 350)
        }
    }

    override fun onResume() {
        super.onResume()
        uiHandler.removeCallbacks(readingUiTicker)
        uiHandler.post(readingUiTicker)
    }

    override fun onPause() {
        uiHandler.removeCallbacks(readingUiTicker)
        super.onPause()
    }

    private fun updateLiveReadingUi() {
        if (!::editor.isInitialized) return
        val state = getSharedPreferences("reader_state", MODE_PRIVATE)
        // Keep the last sentence highlighted during pause as well as while speaking.
        val arr = pages()
        if (arr.length() == 0) {
            refreshSentencePreview(-1, -1)
            return
        }
        val page = state.getInt("page", 0).coerceIn(0, arr.length() - 1)
        if (page != selectedPage || editor.text.toString() != arr.optJSONObject(page)?.optString("text").orEmpty()) {
            selectedPage = page
            editor.setText(arr.optJSONObject(page)?.optString("text").orEmpty())
            editor.setSelection(0)
            refreshPages()
        }
        val start = state.getInt("current_sentence_start", -1)
        val end = state.getInt("current_sentence_end", -1)
        refreshSentencePreview(start, end)
        if (start >= 0 && end > start && end <= editor.text.length) {
            if (editor.selectionStart != start || editor.selectionEnd != end) {
                editor.setSelection(start, end)
                editor.post {
                    val layout = editor.layout ?: return@post
                    val line = layout.getLineForOffset(start)
                    val top = layout.getLineTop((line - 1).coerceAtLeast(0))
                    editor.scrollTo(0, top)
                }
            }
        }
        val currentSpeed = state.getFloat("speed", 1f)
        val progress = ((currentSpeed - 0.5f) * 10f).toInt().coerceIn(0, 20)
        if (!speed.isPressed && speed.progress != progress) speed.progress = progress
        val label = "%.1f×".format(currentSpeed)
        if (speedLabel.text.toString() != label) speedLabel.text = label
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        refreshPages()
    }

    private fun buildScreen() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(8, 6, 8, 6)
            setBackgroundColor(0xFFF2F5F7.toInt())
        }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        header.addView(smallButton("▤") { showLibraryDialog() }, LinearLayout.LayoutParams(44, 38))
        header.addView(TextView(this).apply {
            text = "TextVoice"; textSize = 18f; gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            includeFontPadding = false
            setPadding(2, 0, 2, 0)
            setTextColor(0xFF102A43.toInt())
        }, LinearLayout.LayoutParams(0, 38, 1f))
        header.addView(smallButton("⚙") { showSettingsMenu() }, LinearLayout.LayoutParams(44, 38))
        root.addView(header, LinearLayout.LayoutParams(-1, 40))
        editor = EditText(this).apply {
            hint = "Текст для чтения. Можно вставить текст или отправить его из браузера."
            gravity = Gravity.TOP or Gravity.START
            textSize = 16f
            setPadding(14, 12, 14, 12)
            setBackgroundColor(0xFFFFFFFF.toInt())
            setSingleLine(false)
        }
        root.addView(editor, LinearLayout.LayoutParams(-1, 0, 5.8f))
        sentencePreview = TextView(this).apply {
            text = "Предыдущее предложение\\nТекущее предложение\\nСледующее предложение"
            textSize = 15f
            setTextColor(0xFF243B53.toInt())
            setPadding(14, 10, 14, 10)
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xFFE5EBF0.toInt())
        }
        root.addView(sentencePreview, LinearLayout.LayoutParams(-1, 0, 4.2f))
        language = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                arrayOf("Русский", "Українська", "English"))
        }
        speedLabel = TextView(this).apply { text = "1.0×"; textSize = 12f; gravity = Gravity.CENTER; setTextColor(0xFF243B53.toInt()) }
        speed = SeekBar(this).apply {
            max = 20; progress = 5
            setPadding(4, 0, 4, 0)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) {
                    val rate = 0.5f + value * 0.1f
                    speedLabel.text = "%.1f×".format(rate)
                    if (fromUser) {
                        val update = Intent(this@MainActivity, TtsService::class.java).apply {
                            action = TtsService.ACTION_SET_SPEED
                            putExtra(TtsService.EXTRA_SPEED, rate)
                        }
                        if (Build.VERSION.SDK_INT >= 26) startForegroundService(update) else startService(update)
                    }
                }
                override fun onStartTrackingTouch(bar: SeekBar?) {}
                override fun onStopTrackingTouch(bar: SeekBar?) {}
            })
        }
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, 4, 0, 0)
        }
        fun control(label: String, action: () -> Unit) {
            controls.addView(smallButton(label, action), LinearLayout.LayoutParams(0, 46, 1.1f))
        }
        control("⏮") { dispatchReaderAction(TtsService.ACTION_PREV_SENTENCE) }
        control("▶ / Ⅱ") {
            val state = getSharedPreferences("reader_state", MODE_PRIVATE)
            val isPaused = state.getBoolean("paused", true)
            val savedPages = try { JSONArray(state.getString("pages", "[]")) } catch (_: Exception) { JSONArray() }
            if (isPaused && savedPages.length() == 0) launchReader()
            else dispatchReaderAction(if (isPaused) TtsService.ACTION_PLAY else TtsService.ACTION_PAUSE)
        }
        control("↻") { continueReading() }
        control("⏭") { dispatchReaderAction(TtsService.ACTION_NEXT_SENTENCE) }
        val speedControls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        speedControls.addView(smallButton("−") { dispatchReaderAction(TtsService.ACTION_SLOWER) },
            LinearLayout.LayoutParams(0, 46, 1f))
        speedControls.addView(speedLabel, LinearLayout.LayoutParams(0, 46, 1.15f))
        speedControls.addView(smallButton("+") { dispatchReaderAction(TtsService.ACTION_FASTER) },
            LinearLayout.LayoutParams(0, 46, 1f))
        controls.addView(speedControls, LinearLayout.LayoutParams(0, 46, 1.6f))
        root.addView(controls, LinearLayout.LayoutParams(-1, 50))
        setContentView(root)
    }

    private fun refreshSentencePreview(currentStart: Int, currentEnd: Int) {
        if (!::sentencePreview.isInitialized || !::editor.isInitialized) return
        val source = editor.text.toString()
        if (source.isBlank()) {
            sentencePreview.text = "Здесь будут три предложения: предыдущее, текущее и следующее."
            return
        }
        val iterator = BreakIterator.getSentenceInstance(Locale.getDefault())
        iterator.setText(source)
        val ranges = mutableListOf<Pair<Int, Int>>()
        var from = iterator.first()
        var to = iterator.next()
        while (to != BreakIterator.DONE) {
            var a = from
            var b = to
            while (a < b && source[a].isWhitespace()) a++
            while (b > a && source[b - 1].isWhitespace()) b--
            if (b > a) ranges.add(a to b)
            from = to
            to = iterator.next()
        }
        if (ranges.isEmpty()) {
            sentencePreview.text = source
            return
        }
        val active = ranges.indexOfFirst { (a, b) ->
            val marker = if (currentStart >= 0) currentStart else editor.selectionStart
            marker in a until b || (currentEnd > a && currentEnd <= b)
        }.let { if (it >= 0) it else 0 }
        val first = (active - 1).coerceAtLeast(0)
        val last = (active + 1).coerceAtMost(ranges.lastIndex)
        val shown = ranges.subList(first, last + 1)
        val rendered = shown.mapIndexed { index, pair ->
            val prefix = when {
                pair.first == ranges[active].first -> "▶ "
                else -> "   "
            }
            prefix + source.substring(pair.first, pair.second)
        }.joinToString("\\n")
        val styled = SpannableString(rendered)
        var offset = 0
        shown.forEachIndexed { index, pair ->
            val line = (if (pair.first == ranges[active].first) "▶ " else "   ") + source.substring(pair.first, pair.second)
            if (pair.first == ranges[active].first) {
                styled.setSpan(BackgroundColorSpan(0xFFFFE08A.toInt()), offset, offset + line.length, 0)
            }
            offset += line.length + if (index < shown.lastIndex) 1 else 0
        }
        sentencePreview.text = styled
    }

    private fun dispatchReaderAction(action: String) {
        val intent = Intent(this, TtsService::class.java).setAction(action)
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
    }

    private fun showLibraryDialog() {
        val arr = pages()
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(12, 4, 12, 4) }
        content.addView(smallButton("＋ Сохранить текст из поля") {
            saveEditorPage()
            showLibraryDialogDismiss()
            showLibraryDialog()
        }, LinearLayout.LayoutParams(-1, 42))
        val scroll = ScrollView(this)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val state = getSharedPreferences("reader_state", MODE_PRIVATE)
        val currentPage = state.getInt("page", -1)
        val lastPage = prefs.getInt("lastPage", -1)
        if (arr.length() == 0) {
            list.addView(caption("Библиотека пуста. Вставь текст или отправь главу из браузера."))
        } else {
            for (i in 0 until arr.length()) {
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                val label = buildString {
                    append("Глава ${i + 1}")
                    if (i == currentPage) append("  • Читается")
                    if (i == lastPage) append("  • Остановка")
                }
                val choose = smallButton(label) {
                    selectedPage = i
                    editor.setText(arr.optJSONObject(i)?.optString("text").orEmpty())
                    editor.setSelection(0)
                    refreshPages()
                    showLibraryDialogDismiss()
                }
                choose.setTextColor(if (i == currentPage) 0xFF087F5B.toInt() else 0xFF243B53.toInt())
                row.addView(choose, LinearLayout.LayoutParams(0, 42, 1f))
                row.addView(smallButton("×") {
                    AlertDialog.Builder(this@MainActivity)
                        .setMessage("Удалить главу №${i + 1}?")
                        .setNegativeButton("Отмена", null)
                        .setPositiveButton("Удалить") { _, _ ->
                            val updated = JSONArray()
                            for (j in 0 until arr.length()) if (j != i) updated.put(arr.get(j))
                            prefs.edit().putString("pages", updated.toString()).apply()
                            selectedPage = selectedPage.coerceIn(0, (updated.length() - 1).coerceAtLeast(0))
                            refreshPages()
                            showLibraryDialogDismiss()
                            showLibraryDialog()
                        }.show()
                }, LinearLayout.LayoutParams(42, 42))
                list.addView(row)
            }
        }
        scroll.addView(list)
        content.addView(scroll, LinearLayout.LayoutParams(-1, 280))
        libraryDialog = AlertDialog.Builder(this).setTitle("Библиотека").setView(content)
            .setNegativeButton("Закрыть", null).create()
        libraryDialog?.show()
    }

    private var libraryDialog: AlertDialog? = null
    private fun showLibraryDialogDismiss() { libraryDialog?.dismiss(); libraryDialog = null }

    private fun showSettingsMenu() {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12, 4, 12, 4)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Настройки")
            .setView(content)
            .setNegativeButton("Закрыть", null)
            .create()

        fun option(label: String, keepOpen: Boolean = false, action: () -> Unit) {
            content.addView(smallButton(label) {
                if (!keepOpen) dialog.dismiss()
                action()
            }, LinearLayout.LayoutParams(-1, 44))
        }
        option("Скорость чтения") {
            AlertDialog.Builder(this).setTitle("Скорость чтения")
                .setView(speed.apply { setPadding(8, 8, 8, 8) })
                .setPositiveButton("Готово", null).show()
        }
        option("Первичная настройка TextVoice") { startSetupWizard() }
        option("Как добавлять главы из браузера") { showImportHelp() }
        option("Разрешения для фонового чтения") { showBackgroundHelp() }
        option("Сменить голос озвучивания", keepOpen = true) {
            dispatchReaderAction(TtsService.ACTION_NEXT_VOICE)
            Toast.makeText(this, "Запрошено переключение голоса", Toast.LENGTH_SHORT).show()
        }
        option("Очистить поле текста") {
            AlertDialog.Builder(this)
                .setMessage("Очистить текст в редакторе? Сохранённые главы в библиотеке не будут удалены.")
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Очистить") { _, _ -> editor.setText("") }.show()
        }
        dialog.show()
    }

    private fun showImportHelp() {
        AlertDialog.Builder(this)
            .setTitle("Добавление глав")
            .setMessage("Открой главу в браузере, выдели текст долгим нажатием и выбери TextVoice или «Обработать текст». Выделенный фрагмент сохранится в библиотеку.\\n\\nЕсли команды TextVoice нет, попробуй другой браузер, поддерживающий Android ACTION_PROCESS_TEXT.")
            .setPositiveButton("Понятно", null)
            .show()
    }

    private fun showBackgroundHelp() {
        AlertDialog.Builder(this)
            .setTitle("Фоновое чтение")
            .setMessage("На MIUI разреши для TextVoice автозапуск и установи для батареи режим «Нет ограничений». Это уменьшает вероятность остановки чтения в фоне, но может увеличить расход батареи. Настройки можно вернуть обратно в любой момент в настройках приложения и батареи.")
            .setPositiveButton("Открыть настройки приложения") { _, _ -> openAppSettings() }
            .setNegativeButton("Закрыть", null)
            .show()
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
            .setMessage("Скорость меняется кнопками − и + на панели чтения или точнее настраивается в разделе «Скорость чтения».")
            .setPositiveButton("Далее") { _, _ -> showImportStep() }
            .show()
    }

    private fun showImportStep() {
        AlertDialog.Builder(this)
            .setTitle("Шаг 4 из 5 — добавление глав из браузера")
            .setMessage("Открой главу ранобэ в браузере, выдели текст долгим нажатием и найди в меню выделения пункт TextVoice или «Обработать текст». Выбор этого пункта сохранит выделенный фрагмент в библиотеку в фоне — окно приложения открывать не потребуется.\n\nВажно: Android показывает такую команду не во всех браузерах. Выделяй всю главу целиком. Если пункта TextVoice нет, этот браузер не поддерживает ACTION_PROCESS_TEXT.")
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
            .setMessage("Теперь проверь добавление выделенной главы из браузера: она сохранится в фоне. Для выбора и чтения глав открой TextVoice. Управление воспроизведением и скоростью находится в шторке уведомлений. Повторно открыть эту настройку можно через меню «Настройки».")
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

    private fun smallButton(value: String, action: () -> Unit) = Button(this).apply {
        text = value; textSize = 10f
        minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
        setPadding(3, 0, 3, 0)
        setOnClickListener { action() }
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

    private fun refreshPages() { /* Library is displayed in a compact dialog. */ }

    private fun launchReader() {
        val arr = pages()
        if (arr.length() == 0) { Toast.makeText(this, "Сначала добавь текст главы из браузера", Toast.LENGTH_SHORT).show(); return }
        startReading(arr, selectedPage)
    }

    private fun continueReading() {
        val arr = pages()
        if (arr.length() == 0) { Toast.makeText(this, "Библиотека пока пуста", Toast.LENGTH_SHORT).show(); return }
        val index = prefs.getInt("lastPage", selectedPage).coerceIn(0, arr.length() - 1)
        startReading(arr, index, true)
    }

    private fun startReading(arr: JSONArray, index: Int, resume: Boolean = false) {
        val tags = listOf("ru-RU", "uk-UA", "en-US")
        val service = Intent(this, TtsService::class.java).apply {
            action = TtsService.ACTION_START
            putExtra(TtsService.EXTRA_PAGES, arr.toString())
            putExtra(TtsService.EXTRA_PAGE_INDEX, index)
            putExtra(TtsService.EXTRA_RESUME, resume)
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