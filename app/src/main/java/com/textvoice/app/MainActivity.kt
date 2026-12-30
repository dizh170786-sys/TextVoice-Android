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
    private val requestCreateBackup = 4101
    private val requestRestoreBackup = 4102
    private var tapDownX = 0f
    private var tapDownY = 0f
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
        header.addView(TextView(this).apply {
            text = "TextVoice"; textSize = 15f; gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            includeFontPadding = false
            setPadding(2, 0, 2, 0)
            setTextColor(0xFF102A43.toInt())
        }, LinearLayout.LayoutParams(-1, 38))
        root.addView(header, LinearLayout.LayoutParams(-1, 40))
        editor = EditText(this).apply {
            hint = "Текст для чтения. Можно вставить текст или отправить его из браузера."
            gravity = Gravity.TOP or Gravity.START
            textSize = 16f
            setPadding(14, 12, 14, 12)
            setBackgroundColor(0xFFFFFFFF.toInt())
            setSingleLine(false)
        }
        editor.setOnTouchListener { _, event ->
            when (event.action) {
                android.view.MotionEvent.ACTION_DOWN -> { tapDownX = event.x; tapDownY = event.y }
                android.view.MotionEvent.ACTION_UP -> if (kotlin.math.abs(event.x - tapDownX) < 18f &&
                    kotlin.math.abs(event.y - tapDownY) < 18f) {
                    val layout = editor.layout
                    if (layout != null && editor.text.isNotEmpty()) {
                        val x = (event.x + editor.scrollX - editor.totalPaddingLeft).toInt().coerceAtLeast(0)
                        val y = (event.y + editor.scrollY - editor.totalPaddingTop).toInt().coerceAtLeast(0)
                        val line = layout.getLineForVertical(y)
                        val offset = layout.getOffsetForHorizontal(line, x.toFloat()).coerceIn(0, editor.text.length)
                        val seek = Intent(this, TtsService::class.java).apply {
                            action = TtsService.ACTION_SEEK_TO_OFFSET
                            putExtra(TtsService.EXTRA_TEXT_OFFSET, offset)
                        }
                        if (Build.VERSION.SDK_INT >= 26) startForegroundService(seek) else startService(seek)
                    }
                }
            }
            false
        }
        root.addView(editor, LinearLayout.LayoutParams(-1, 0, 1f))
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
        val bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        bottomBar.addView(smallButton("▤ Библиотека") { showLibraryDialog() },
            LinearLayout.LayoutParams(0, 42, 1f))
        bottomBar.addView(smallButton("⚙ Настройки") { showSettingsMenu() },
            LinearLayout.LayoutParams(0, 42, 1f))
        bottomBar.addView(smallButton("🌐 Браузер") {
            try {
                val browse = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com")).apply {
                    addCategory(Intent.CATEGORY_BROWSABLE)
                }
                startActivity(Intent.createChooser(browse, "Выберите браузер"))
            } catch (_: Exception) {
                Toast.makeText(this, "Не найден браузер для открытия ссылки", Toast.LENGTH_SHORT).show()
            }
        }, LinearLayout.LayoutParams(0, 42, 1f))
        root.addView(bottomBar, LinearLayout.LayoutParams(-1, 44))

        setContentView(root)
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
        }, LinearLayout.LayoutParams(-1, 46))
        content.addView(smallButton("⇩ Сохранить библиотеку") { createLibraryBackup() },
            LinearLayout.LayoutParams(-1, 46))
        content.addView(smallButton("⇧ Восстановить библиотеку") { restoreLibraryBackup() },
            LinearLayout.LayoutParams(-1, 46))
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
                    startReading(arr, i, false)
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
        content.addView(caption("Язык чтения: Русский / Українська / English"))
        val langChoice = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                arrayOf("Русский", "Українська", "English"))
            setSelection(language.selectedItemPosition)
        }
        content.addView(langChoice, LinearLayout.LayoutParams(-1, 44))
        content.addView(caption("Скорость: настраивается ниже"))
        val speedChoice = SeekBar(this).apply {
            max = 20; progress = speed.progress
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) {
                    if (fromUser) speed.progress = value
                }
                override fun onStartTrackingTouch(bar: SeekBar?) {}
                override fun onStopTrackingTouch(bar: SeekBar?) {}
            })
        }
        content.addView(speedChoice, LinearLayout.LayoutParams(-1, 48))
        content.addView(smallButton("Применить язык и скорость") {
            language.setSelection(langChoice.selectedItemPosition)
            val tags = listOf("ru-RU", "uk-UA", "en-US")
            val update = Intent(this, TtsService::class.java).apply {
                action = TtsService.ACTION_SET_LANGUAGE
                putExtra(TtsService.EXTRA_LANG, tags[langChoice.selectedItemPosition.coerceIn(0, 2)])
            }
            val speedUpdate = Intent(this, TtsService::class.java).apply {
                action = TtsService.ACTION_SET_SPEED
                putExtra(TtsService.EXTRA_SPEED, 0.5f + speedChoice.progress * 0.1f)
            }
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(update) else startService(update)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(speedUpdate) else startService(speedUpdate)
        }, LinearLayout.LayoutParams(-1, 46))
        content.addView(smallButton("Сменить голос озвучивания") {
            dispatchReaderAction(TtsService.ACTION_NEXT_VOICE)
        }, LinearLayout.LayoutParams(-1, 46))
        content.addView(smallButton("Инструкция по добавлению глав") { showImportHelp() }, LinearLayout.LayoutParams(-1, 46))
        content.addView(smallButton("Настройки фоновой работы") { showBackgroundHelp() }, LinearLayout.LayoutParams(-1, 46))
        content.addView(smallButton("Настройки системного голоса") { openTtsSettings() }, LinearLayout.LayoutParams(-1, 46))
        content.addView(smallButton("Повторить первоначальную настройку") { startSetupWizard() }, LinearLayout.LayoutParams(-1, 46))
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
        text = value; textSize = 12f
        minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
        setPadding(8, 0, 8, 0)
        setOnClickListener { action() }
    }

    private fun createLibraryBackup() {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "application/json"
            putExtra(Intent.EXTRA_TITLE, "TextVoice-library-backup.json")
        }
        startActivityForResult(intent, requestCreateBackup)
    }

    private fun restoreLibraryBackup() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "application/json"
        }
        startActivityForResult(intent, requestRestoreBackup)
    }

    @Deprecated("Legacy callback")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data?.data == null) return
        try {
            if (requestCode == requestCreateBackup) {
                val obj = JSONObject().put("format", "TextVoiceLibrary").put("version", 1)
                    .put("lastPage", prefs.getInt("lastPage", selectedPage)).put("pages", pages())
                contentResolver.openOutputStream(data.data!!)?.use { it.write(obj.toString(2).toByteArray(Charsets.UTF_8)) }
                    ?: throw IllegalStateException("Не удалось записать файл")
                Toast.makeText(this, "Резервная копия сохранена", Toast.LENGTH_LONG).show()
            } else if (requestCode == requestRestoreBackup) {
                val raw = contentResolver.openInputStream(data.data!!)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                    ?: throw IllegalStateException("Не удалось прочитать файл")
                val obj = JSONObject(raw)
                require(obj.optString("format") == "TextVoiceLibrary") { "Неверный формат резервной копии" }
                val restored = obj.getJSONArray("pages")
                val last = obj.optInt("lastPage", 0).coerceIn(0, (restored.length() - 1).coerceAtLeast(0))
                check(prefs.edit().putString("pages", restored.toString()).putInt("lastPage", last).commit())
                selectedPage = last
                editor.setText(restored.optJSONObject(last)?.optString("text").orEmpty())
                Toast.makeText(this, "Библиотека восстановлена", Toast.LENGTH_LONG).show()
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Ошибка резервной копии: " + e.message, Toast.LENGTH_LONG).show()
        }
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