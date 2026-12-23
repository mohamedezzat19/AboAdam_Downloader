package com.aboadam.downloader

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

object HistoryStore {
    private const val PREFS = "download_history"
    private const val KEY = "items"

    @Synchronized
    fun add(context: Context, title: String, uri: String, mime: String, size: Long) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val old = runCatching { JSONArray(prefs.getString(KEY, "[]")) }.getOrDefault(JSONArray())
        val item = JSONObject().put("title", title).put("uri", uri)
            .put("mime", mime).put("size", size).put("time", System.currentTimeMillis())
        val next = JSONArray().put(item)
        for (i in 0 until minOf(old.length(), 99)) next.put(old.getJSONObject(i))
        prefs.edit().putString(KEY, next.toString()).apply()
    }

    fun all(context: Context): List<JSONObject> {
        val array = runCatching {
            JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "[]"))
        }.getOrDefault(JSONArray())
        return (0 until array.length()).mapNotNull { i -> runCatching { array.getJSONObject(i) }.getOrNull() }
    }
}
