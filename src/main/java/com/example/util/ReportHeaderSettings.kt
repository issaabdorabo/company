package com.example.util

import android.content.Context

/**
 * Shared report-header presentation. Empty organization/reportTitle values mean
 * "use the application's current organization name / the report's generated title".
 */
data class ReportHeaderSettings(
    val organizationName: String = "",
    val showOrganizationName: Boolean = true,
    val organizationAlignment: String = "RIGHT",
    val reportTitle: String = "",
    val showReportTitle: Boolean = true,
    val reportTitleAlignment: String = "RIGHT",
    val reportDateTime: String = "",
    val showReportDateTime: Boolean = true,
    val reportDateTimeAlignment: String = "RIGHT",
    // Retained for reading older preference values; the third header line is now date/time.
    val warehouseLabel: String = "المخزن",
    val showWarehouse: Boolean = true,
    val warehouseAlignment: String = "RIGHT",
    val customizationEnabled: Boolean = false
)

object ReportHeaderSettingsStore {
    private const val PREFS = "report_header_settings"

    fun load(context: Context): ReportHeaderSettings {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return ReportHeaderSettings(
            organizationName = prefs.getString("organization_name", "").orEmpty(),
            showOrganizationName = prefs.getBoolean("show_organization_name", true),
            organizationAlignment = prefs.getString("organization_alignment", "RIGHT") ?: "RIGHT",
            reportTitle = prefs.getString("report_title", "").orEmpty(),
            showReportTitle = prefs.getBoolean("show_report_title", true),
            reportTitleAlignment = prefs.getString("report_title_alignment", "RIGHT") ?: "RIGHT",
            reportDateTime = prefs.getString("report_date_time", "").orEmpty(),
            showReportDateTime = prefs.getBoolean("show_report_date_time", true),
            reportDateTimeAlignment = prefs.getString("report_date_time_alignment", "RIGHT") ?: "RIGHT",
            warehouseLabel = prefs.getString("warehouse_label", "المخزن") ?: "المخزن",
            showWarehouse = prefs.getBoolean("show_warehouse", true),
            warehouseAlignment = prefs.getString("warehouse_alignment", "RIGHT") ?: "RIGHT",
            customizationEnabled = prefs.getBoolean("customization_enabled", false)
        )
    }

    fun save(context: Context, settings: ReportHeaderSettings) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("organization_name", settings.organizationName)
            .putBoolean("show_organization_name", settings.showOrganizationName)
            .putString("organization_alignment", settings.organizationAlignment)
            .putString("report_title", settings.reportTitle)
            .putBoolean("show_report_title", settings.showReportTitle)
            .putString("report_title_alignment", settings.reportTitleAlignment)
            .putString("report_date_time", settings.reportDateTime)
            .putBoolean("show_report_date_time", settings.showReportDateTime)
            .putString("report_date_time_alignment", settings.reportDateTimeAlignment)
            .putString("warehouse_label", settings.warehouseLabel)
            .putBoolean("show_warehouse", settings.showWarehouse)
            .putString("warehouse_alignment", settings.warehouseAlignment)
            .putBoolean("customization_enabled", settings.customizationEnabled)
            .apply()
    }
}
