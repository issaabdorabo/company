package com.example.util

import android.content.Context
import android.net.Uri

data class SerialUnitExcelRow(
    val itemName: String,
    val serialNumber: String,
    val subUnit: String,
    val mainUnit: String,
    val statusDate: String,
    val notes: String
)

/** Reads the agreed serial-unit Excel template and validates its six Arabic columns. */
object SerialUnitXlsxImporter {
    private val requiredHeaders = listOf("الصنف", "الرقم المميز", "الوحدة الفرعية", "الوحدة الرئيسية", "التاريخ", "الملاحظة")

    fun read(context: Context, uri: Uri): List<SerialUnitExcelRow> {
        val sheet = PersonnelXlsxImporter.read(context, uri)
        val missing = requiredHeaders.filterNot { it in sheet.headers }
        require(missing.isEmpty()) { "الأعمدة التالية غير موجودة في ملف Excel: ${missing.joinToString("، ")}" }
        val rows = sheet.rows.mapNotNull { row ->
            val item = row["الصنف"].orEmpty().trim()
            val serial = row["الرقم المميز"].orEmpty().trim()
            val main = row["الوحدة الرئيسية"].orEmpty().trim()
            if (item.isBlank() && serial.isBlank() && main.isBlank()) return@mapNotNull null
            require(item.isNotBlank()) { "يوجد صف بدون اسم الصنف." }
            require(serial.isNotBlank()) { "يوجد صف بدون رقم مميز للصنف «$item»." }
            require(main.isNotBlank()) { "يوجد صف بدون اسم الوحدة الرئيسية (المخزن) للصنف «$item»." }
            SerialUnitExcelRow(
                itemName = item,
                serialNumber = serial,
                subUnit = row["الوحدة الفرعية"].orEmpty().trim(),
                mainUnit = main,
                statusDate = normalizeDate(row["التاريخ"].orEmpty()),
                notes = row["الملاحظة"].orEmpty().trim()
            )
        }
        require(rows.isNotEmpty()) { "لا توجد صفوف وحدات صالحة للاستيراد." }
        val duplicate = rows.groupBy { it.itemName.lowercase() to it.serialNumber.lowercase() }.entries.firstOrNull { it.value.size > 1 }
        require(duplicate == null) { "الرقم المميز «${duplicate?.value?.firstOrNull()?.serialNumber}» مكرر داخل الملف للصنف نفسه." }
        return rows
    }

    private fun normalizeDate(raw: String): String {
        val value = raw.trim()
        val serial = value.toDoubleOrNull() ?: return value
        if (!serial.isFinite() || serial < 1.0 || serial > 2_958_465.0) return value
        val calendar = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"), java.util.Locale.US)
        calendar.clear()
        calendar.set(1899, java.util.Calendar.DECEMBER, 30)
        calendar.add(java.util.Calendar.DAY_OF_YEAR, serial.toInt())
        return java.text.SimpleDateFormat("yyyy/MM/dd", java.util.Locale.US).apply {
            timeZone = java.util.TimeZone.getTimeZone("UTC")
        }.format(calendar.time)
    }
}
