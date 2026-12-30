package com.textvoice.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject

class ProcessTextActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val incoming = when (intent?.action) {
            Intent.ACTION_PROCESS_TEXT ->
                intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
            Intent.ACTION_SEND ->
                intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
            else -> null
        }.orEmpty().trim()

        if (incoming.isBlank()) {
            Toast.makeText(this, "Браузер не передал текст. Выдели главу или используй «Поделиться» → TextVoice.", Toast.LENGTH_LONG).show()
            finish()
            return
        }

        val prefs = getSharedPreferences("novel_library", MODE_PRIVATE)
        val pages = try { JSONArray(prefs.getString("pages", "[]")) } catch (_: Exception) { JSONArray() }
        var existing = -1
        for (i in 0 until pages.length()) {
            if (pages.optJSONObject(i)?.optString("text") == incoming) {
                existing = i
                break
            }
        }

        val index = if (existing >= 0) existing else pages.length().also {
            pages.put(JSONObject()
                .put("text", incoming)
                .put("savedAt", System.currentTimeMillis()))
        }

        // Commit synchronously before closing this no-display activity so the chapter
        // is already on disk when the user returns to TextVoice.
        val saved = prefs.edit()
            .putString("pages", pages.toString())
            .putInt("lastPage", index)
            .commit()

        val message = when {
            !saved -> "Не удалось сохранить главу. Проверь свободное место на телефоне."
            existing >= 0 -> "Эта глава уже есть в библиотеке"
            else -> "Глава сохранена в библиотеку TextVoice"
        }
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        finish()
    }
}
