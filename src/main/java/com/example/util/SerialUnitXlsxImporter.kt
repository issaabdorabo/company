package com.example.util

import android.content.Context
import android.net.Uri
import java.text.Normalizer
import java.util.Locale

data class SerialUnitExcelRow(
    val itemName: String,
    val serialNumber: String,
    val subUnit: String,
    val status: String,
    val mainUnit: String,
    val statusDate: String,
    val notes: String,
    val rowNumber: Int = 0
)

/** Reads serial-unit rows from the shared XLSX reader and validates the agreed column names. */
object SerialUnitXlsxImporter {
    val requiredHeaders = listOf("الصنف", "الرقم المميز", "الوحدة الفرعية", "الحالة", "الوحدة الرئيسية", "التاريخ", "الملاحظة")

    /** Normalize Arabic catalogue and warehouse names for robust matching. */
    fun normalizeNameForMatching(value: String): String {
        val normalized = Normalizer.normalize(value, Normalizer.Form.NFKC)
            .replace('\uFEFF', ' ')
            .replace('\u00A0', ' ')
            .replace(Regex("[\\u064B-\\u065F\\u0670\\u0640]"), "")
            .replace(Regex("[أإآٱ]"), "ا")
            .replace('ى', 'ي')
        return normalized.trim().replace(Regex("\\s+"), " ").lowercase(Locale.ROOT)
    }

    fun listSheetNames(context: Context, uri: Uri): List<String> =
        PersonnelXlsxImporter.listSheetNames(context, uri)

    fun read(context: Context, uri: Uri, sheetName: String? = null): List<SerialUnitExcelRow> =
        parse(PersonnelXlsxImporter.read(context, uri, sheetName))

    /** Kept separate from file I/O so row parsing and blank identifier behavior can be tested. */
    fun parse(sheet: PersonnelExcelSheet): List<SerialUnitExcelRow> {
        val normalizedHeaders = sheet.headers.map(::normalizeNameForMatching)
        val visibleHeaders = normalizedHeaders.filter { it.isNotBlank() }
        require(visibleHeaders.distinct().size == visibleHeaders.size) {
            "يوجد اسم عمود مكرر في الصف الأول من ملف Excel."
        }
        val headerByNormalizedName = sheet.headers.filter { it.isNotBlank() }
            .associateBy(::normalizeNameForMatching)
        val missing = requiredHeaders.filterNot { normalizeNameForMatching(it) in headerByNormalizedName }
        require(missing.isEmpty()) {
            "الأعمدة التالية غير موجودة في ملف Excel: " + missing.joinToString("، ")
        }
        val actualHeaders = requiredHeaders.associateWith {
            headerByNormalizedName.getValue(normalizeNameForMatching(it))
        }
        val rows = sheet.rows.mapIndexedNotNull { index, row ->
            fun cell(header: String): String = row[actualHeaders.getValue(header)].orEmpty().trim()
            val item = cell("الصنف")
            val serial = normalizeWholeNumberSerial(cell("الرقم المميز"), index + 2)
            val subUnit = cell("الوحدة الفرعية")
            val status = cell("الحالة")
            val main = cell("الوحدة الرئيسية")
            val date = cell("التاريخ")
            val notes = cell("الملاحظة")
            if (listOf(item, serial, subUnit, status, main, date, notes).all { it.isBlank() }) {
                return@mapIndexedNotNull null
            }
            // Blank serial numbers are valid; missing item/warehouse names are reported per row
            // by the import preview so they do not block valid rows elsewhere in the workbook.
            SerialUnitExcelRow(
                itemName = item,
                serialNumber = serial,
                subUnit = subUnit,
                status = status,
                mainUnit = main,
                statusDate = normalizeDate(date),
                notes = notes,
                rowNumber = index + 2
            )
        }
        require(rows.isNotEmpty()) { "لا توجد صفوف وحدات صالحة للاستيراد." }
        return rows
    }

    /** Converts exact integer Excel cells such as 120.0 to "120"; rejects fractions. */
    fun normalizeWholeNumberSerial(raw: String, rowNumber: Int): String {
        val value = buildString(raw.trim().length) {
            raw.trim().forEach { ch ->
                append(
                    when (ch) {
                        in '٠'..'٩' -> '0' + (ch - '٠')
                        in '۰'..'۹' -> '0' + (ch - '۰')
                        in '０'..'９' -> '0' + (ch - '０')
                        else -> ch
                    }
                )
            }
        }
        if (value.isBlank()) return ""
        if (value.matches(Regex("[0-9]+"))) return value
        Regex("^([0-9]+)\\.0+$").matchEntire(value)?.groupValues?.get(1)?.let { return it }
        val number = runCatching { java.math.BigDecimal(value) }.getOrNull()
        require(number != null && number.signum() >= 0 && number.stripTrailingZeros().scale() <= 0) {
            "الرقم المميز في الصف $rowNumber يجب أن يكون عدداً صحيحاً دون كسور."
        }
        return number.stripTrailingZeros().toBigIntegerExact().toString()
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
