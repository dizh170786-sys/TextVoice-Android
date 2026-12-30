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
import android.view.KeyEvent
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : Activity() {
    private lateinit var editor: EditText
    private lateinit var speed: SeekBar
    private lateinit var speedLabel: TextView
    private lateinit var language: Spinner
    private lateinit var chapterButton: Button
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
        val arr = pages()
        if (arr.length() == 0) {
            refreshPages()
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
        if (start >= 0 && end > start && end <= editor.text.length &&
            (editor.selectionStart != start || editor.selectionEnd != end)) {
            editor.setSelection(start, end)
            editor.post {
                val layout = editor.layout ?: return@post
                val line = layout.getLineForOffset(start)
                val top = layout.getLineTop((line - 1).coerceAtLeast(0))
                editor.scrollTo(0, top)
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
            text = "TextVoice"; textSize = 18f; gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            includeFontPadding = false
            setTextColor(0xFF102A43.toInt())
        }, LinearLayout.LayoutParams(0, 38, 1f))
        header.addView(smallButton("⚙") { showSettingsMenu() }, LinearLayout.LayoutParams(44, 38))
        root.addView(header, LinearLayout.LayoutParams(-1, 40))
        editor = EditText(this).apply {
            hint = "Текст главы. Можно создать её здесь или открыть ссылку во встроенном браузере."
            gravity = Gravity.TOP or Gravity.START
            textSize = 16f
            setPadding(14, 12, 14, 12)
            setBackgroundColor(0xFFFFFFFF.toInt())
            setSingleLine(false)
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
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 3, 0, 0)
        }
        chapterButton = smallButton("Главы ▾") { showLibraryDialog() }.apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        bottomBar.addView(chapterButton, LinearLayout.LayoutParams(0, 42, 1.5f))
        bottomBar.addView(smallButton("＋ Глава") { createChapterDialog() },
            LinearLayout.LayoutParams(0, 42, 1.05f))
        bottomBar.addView(smallButton("🔗 Ссылка") { openBrowser() },
            LinearLayout.LayoutParams(0, 42, 1.05f))
        bottomBar.addView(smallButton("◷") { showLinkHistory() },
            LinearLayout.LayoutParams(0, 42, 0.65f))
        root.addView(bottomBar, LinearLayout.LayoutParams(-1, 46))
        setContentView(root)
        refreshPages()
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

    private fun savePage(value: String, title: String = "") {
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
        arr.put(JSONObject().put("title", title.trim()).put("text", text).put("savedAt", System.currentTimeMillis()))
        prefs.edit().putString("pages", arr.toString()).putInt("lastPage", arr.length() - 1).apply()
        selectedPage = arr.length() - 1
        editor.setText("")
        refreshPages()
        refreshPages()
        Toast.makeText(this, "Сохранена глава №${selectedPage + 1}", Toast.LENGTH_SHORT).show()
    }

    private fun saveEditorPage() = savePage(editor.text.toString())

    private fun refreshPages() {
        if (!::chapterButton.isInitialized) return
        val arr = pages()
        if (arr.length() == 0) {
            chapterButton.text = "Главы ▾"
            return
        }
        val statePage = getSharedPreferences("reader_state", MODE_PRIVATE).getInt("page", -1)
        val index = if (statePage in 0 until arr.length()) statePage else selectedPage.coerceIn(0, arr.length() - 1)
        selectedPage = index
        val item = arr.optJSONObject(index)
        val title = item?.optString("title").orEmpty().trim()
        chapterButton.text = if (title.isNotBlank()) "Гл. ${index + 1}: $title ▾" else "Глава ${index + 1} ▾"
    }

    private fun createChapterDialog() {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 8, 16, 4)
        }
        val titleInput = EditText(this).apply {
            hint = "Название главы"
            singleLine = true
        }
        val textInput = EditText(this).apply {
            hint = "Вставь или напиши текст главы"
            gravity = Gravity.TOP or Gravity.START
            minLines = 8
            setTextSize(16f)
        }
        content.addView(titleInput, LinearLayout.LayoutParams(-1, 48))
        content.addView(textInput, LinearLayout.LayoutParams(-1, 0, 1f))
        val dialog = AlertDialog.Builder(this)
            .setTitle("Создать главу")
            .setView(content)
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Сохранить", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val body = textInput.text.toString()
                if (body.isBlank()) {
                    textInput.error = "Введи текст главы"
                } else {
                    savePage(body, titleInput.text.toString())
                    dialog.dismiss()
                }
            }
        }
        dialog.show()
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.92f).toInt(),
            (resources.displayMetrics.heightPixels * 0.82f).toInt())
    }

    private fun normalizeWebAddress(raw: String): String {
        val value = raw.trim()
        if (value.isEmpty()) return ""
        if (value.any { it.isWhitespace() } || !value.contains(".")) {
            return "https://www.google.com/search?q=" + Uri.encode(value)
        }
        return if (value.startsWith("http://", true) || value.startsWith("https://", true))
            value else "https://$value"
    }

    private fun recordBrowserHistory(url: String, title: String) {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return
        val old = try { JSONArray(prefs.getString("browser_history", "[]")) } catch (_: Exception) { JSONArray() }
        val updated = JSONArray()
        updated.put(JSONObject().put("url", url).put("title", title).put("visitedAt", System.currentTimeMillis()))
        for (i in 0 until old.length()) {
            val item = old.optJSONObject(i) ?: continue
            if (item.optString("url") != url && updated.length() < 80) updated.put(item)
        }
        prefs.edit().putString("browser_history", updated.toString()).apply()
    }

    private fun showLinkHistory() {
        val history = try { JSONArray(prefs.getString("browser_history", "[]")) } catch (_: Exception) { JSONArray() }
        if (history.length() == 0) {
            Toast.makeText(this, "История ссылок пока пуста", Toast.LENGTH_SHORT).show()
            return
        }
        val scroll = ScrollView(this)
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12, 4, 12, 4)
        }
        for (i in 0 until history.length()) {
            val item = history.optJSONObject(i) ?: continue
            val url = item.optString("url")
            val title = item.optString("title").ifBlank { url }
            list.addView(smallButton(title + "\\n" + url) {
                historyDialog?.dismiss()
                openBrowser(url)
            }, LinearLayout.LayoutParams(-1, 58))
        }
        scroll.addView(list)
        historyDialog = AlertDialog.Builder(this).setTitle("История ссылок")
            .setView(scroll).setNegativeButton("Закрыть", null).create()
        historyDialog?.show()
    }

    private var historyDialog: AlertDialog? = null

    private fun openBrowser(initialUrl: String = "") {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(8, 8, 8, 4)
        }
        val addressBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val address = EditText(this).apply {
            hint = "Адрес сайта или поисковый запрос"
            singleLine = true
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_URI
            setText(initialUrl)
        }
        val webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.loadsImagesAutomatically = true
            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    val current = url.orEmpty()
                    if (current.isNotBlank()) {
                        if (!address.hasFocus()) address.setText(current)
                        recordBrowserHistory(current, view?.title.orEmpty())
                    }
                }
            }
        }
        val go = smallButton("Перейти") {
            val target = normalizeWebAddress(address.text.toString())
            if (target.isNotBlank()) webView.loadUrl(target)
        }
        addressBar.addView(address, LinearLayout.LayoutParams(0, 48, 1f))
        addressBar.addView(go, LinearLayout.LayoutParams(84, 48))
        container.addView(addressBar, LinearLayout.LayoutParams(-1, 50))
        container.addView(webView, LinearLayout.LayoutParams(-1, 0, 1f))
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        actions.addView(smallButton("← Назад") {
            if (webView.canGoBack()) webView.goBack()
        }, LinearLayout.LayoutParams(0, 44, 0.8f))
        actions.addView(smallButton("＋ Сохранить как главу") {
            webView.evaluateJavascript(
                "(function(){return JSON.stringify({title:document.title||'',text:(document.body&&document.body.innerText)||''})})()"
            ) { result ->
                try {
                    val encoded = JSONArray("[$result]").optString(0)
                    val data = JSONObject(encoded)
                    val body = data.optString("text").trim()
                    val title = data.optString("title").ifBlank { webView.title.orEmpty() }
                    if (body.isBlank()) {
                        Toast.makeText(this, "На странице не найден текст", Toast.LENGTH_SHORT).show()
                    } else {
                        savePage(body, title)
                    }
                } catch (_: Exception) {
                    Toast.makeText(this, "Не удалось извлечь текст страницы", Toast.LENGTH_SHORT).show()
                }
            }
        }, LinearLayout.LayoutParams(0, 44, 1.5f))
        actions.addView(smallButton("Закрыть") {
            browserDialog?.dismiss()
        }, LinearLayout.LayoutParams(0, 44, 0.8f))
        container.addView(actions, LinearLayout.LayoutParams(-1, 46))
        browserDialog = AlertDialog.Builder(this).setTitle("Встроенный браузер")
            .setView(container).create()
        browserDialog?.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP && webView.canGoBack()) {
                webView.goBack()
                true
            } else false
        }
        browserDialog?.setOnDismissListener {
            webView.stopLoading()
            webView.destroy()
        }
        browserDialog?.show()
        browserDialog?.window?.setLayout(-1, -1)
        if (initialUrl.isNotBlank()) webView.loadUrl(normalizeWebAddress(initialUrl))
    }

    private var browserDialog: AlertDialog? = null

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