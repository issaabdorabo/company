package com.example.util

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class ReportSignaturePosition(
    val xFraction: Float,
    val yFraction: Float
)

data class ReportSignatureLayoutSettings(
    val fontSizeSp: Float = 10f,
    val bold: Boolean = false,
    val positions: List<ReportSignaturePosition> = emptyList(),
    val labels: List<String> = emptyList()
)

object ReportSignatureLayoutStore {
    private const val PREFS_NAME = "report_signature_layout_settings"

    fun defaultPositions(count: Int): List<ReportSignaturePosition> =
        List(count.coerceAtLeast(0)) { index ->
            ReportSignaturePosition(
                xFraction = (index + 1f) / (count + 1f),
                yFraction = 0.72f
            )
        }

    fun load(
        context: Context,
        reportKey: String,
        count: Int,
        defaultLabels: List<String> = emptyList()
    ): ReportSignatureLayoutSettings {
        val fallbackPositions = defaultPositions(count)
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString("layout_$reportKey", null)
            ?: return ReportSignatureLayoutSettings(
                positions = fallbackPositions,
                labels = List(count) { defaultLabels.getOrNull(it).orEmpty() }
            )

        return runCatching {
            val json = JSONObject(raw)
            val savedPositions = json.optJSONArray("positions") ?: JSONArray()
            val savedLabels = json.optJSONArray("labels") ?: JSONArray()
            ReportSignatureLayoutSettings(
                fontSizeSp = json.optDouble("fontSizeSp", 10.0).toFloat().coerceIn(6f, 24f),
                bold = json.optBoolean("bold", false),
                positions = List(count.coerceAtLeast(0)) { index ->
                    val position = savedPositions.optJSONObject(index)
                    if (position == null) fallbackPositions[index]
                    else ReportSignaturePosition(
                        xFraction = position.optDouble("x", fallbackPositions[index].xFraction.toDouble())
                            .toFloat().coerceIn(0f, 1f),
                        yFraction = position.optDouble("y", fallbackPositions[index].yFraction.toDouble())
                            .toFloat().coerceIn(0f, 1f)
                    )
                },
                labels = List(count.coerceAtLeast(0)) { index ->
                    savedLabels.optString(index, defaultLabels.getOrNull(index).orEmpty())
                }
            )
        }.getOrDefault(
            ReportSignatureLayoutSettings(
                positions = fallbackPositions,
                labels = List(count) { defaultLabels.getOrNull(it).orEmpty() }
            )
        )
    }

    fun save(context: Context, reportKey: String, settings: ReportSignatureLayoutSettings) {
        val json = JSONObject().apply {
            put("fontSizeSp", settings.fontSizeSp.coerceIn(6f, 24f).toDouble())
            put("bold", settings.bold)
            put("positions", JSONArray().apply {
                settings.positions.forEach { position ->
                    put(
                        JSONObject()
                            .put("x", position.xFraction.coerceIn(0f, 1f).toDouble())
                            .put("y", position.yFraction.coerceIn(0f, 1f).toDouble())
                    )
                }
            })
            put("labels", JSONArray().apply { settings.labels.forEach(::put) })
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString("layout_$reportKey", json.toString())
            .apply()
    }
}
