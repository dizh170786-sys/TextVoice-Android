package com.textvoice.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import org.json.JSONArray
import org.json.JSONObject

class ProcessTextActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent?.action == Intent.ACTION_PROCESS_TEXT) {
            val selected = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()?.trim().orEmpty()
            if (selected.isNotBlank()) {
                val prefs = getSharedPreferences("novel_library", MODE_PRIVATE)
                val pages = try { JSONArray(prefs.getString("pages", "[]")) } catch (_: Exception) { JSONArray() }
                var existing = -1
                for (i in 0 until pages.length()) {
                    if (pages.optJSONObject(i)?.optString("text") == selected) { existing = i; break }
                }
                val index = if (existing >= 0) existing else pages.length().also {
                    pages.put(JSONObject().put("text", selected).put("savedAt", System.currentTimeMillis()))
                }
                prefs.edit().putString("pages", pages.toString()).putInt("lastPage", index).apply()
            }
        }
        finish()
    }
}
