package com.example.ui.components

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.util.ReportHeaderSettings
import com.example.util.ReportHeaderSettingsStore
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@Composable
fun ReportHeaderSettingsEditor(
    settings: ReportHeaderSettings,
    onSettingsChange: (ReportHeaderSettings) -> Unit,
    organizationName: String,
    reportTitle: String
) {
    val context = LocalContext.current
    val automaticDateTime = SimpleDateFormat("yyyy/MM/dd • HH:mm", Locale.getDefault()).format(Date())

    fun update(transform: (ReportHeaderSettings) -> ReportHeaderSettings) {
        val changed = transform(settings)
        ReportHeaderSettingsStore.save(context, changed)
        onSettingsChange(changed)
    }

    val organizationPreview = if (settings.customizationEnabled) {
        settings.organizationName.trim().ifBlank { organizationName.ifBlank { "اسم المؤسسة / المنشأة" } }
    } else organizationName.ifBlank { "اسم المؤسسة / المنشأة" }
    val reportPreview = if (settings.customizationEnabled) {
        settings.reportTitle.trim().ifBlank { reportTitle.ifBlank { "عنوان التقرير" } }
    } else reportTitle.ifBlank { "عنوان التقرير" }
    val datePreview = if (settings.customizationEnabled) {
        settings.reportDateTime.trim().ifBlank { automaticDateTime }
    } else automaticDateTime

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.22f)
        )
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "عناوين التقرير العلوية",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        if (settings.customizationEnabled) "عدّل العناوين الظاهرة أدناه" else "تُعرض العناوين الأساسية تلقائياً",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Button(
                    onClick = {
                        update { it.copy(customizationEnabled = !it.customizationEnabled) }
                    },
                    shape = RoundedCornerShape(9.dp)
                ) {
                    Text(
                        if (settings.customizationEnabled) "إخفاء الحقول" else "إعادة تسمية العناوين"
                    )
                }
            }

            if (settings.customizationEnabled) {
                Text(
                    "اترك أي خانة فارغة لاستخدام النص التلقائي.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("المؤسسة", style = MaterialTheme.typography.labelSmall)
                        OutlinedTextField(
                            value = settings.organizationName,
                            onValueChange = { value -> update { current -> current.copy(organizationName = value) } },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodySmall,
                            placeholder = { Text("الاسم التلقائي", fontSize = 9.sp, maxLines = 1) }
                        )
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("عنوان التقرير", style = MaterialTheme.typography.labelSmall)
                        OutlinedTextField(
                            value = settings.reportTitle,
                            onValueChange = { value -> update { current -> current.copy(reportTitle = value) } },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodySmall,
                            placeholder = { Text("العنوان التلقائي", fontSize = 9.sp, maxLines = 1) }
                        )
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("التاريخ والوقت", style = MaterialTheme.typography.labelSmall)
                        OutlinedTextField(
                            value = settings.reportDateTime,
                            onValueChange = { value -> update { current -> current.copy(reportDateTime = value) } },
                            modifier = Modifier.fillMaxWidth(),
                            trailingIcon = {
                                IconButton(
                                    onClick = {
                                        val initialCalendar = Calendar.getInstance()
                                        val parsedDate = listOf(
                                            "yyyy/MM/dd • HH:mm",
                                            "yyyy/MM/dd HH:mm"
                                        ).firstNotNullOfOrNull { pattern ->
                                            runCatching {
                                                SimpleDateFormat(pattern, Locale.getDefault()).parse(settings.reportDateTime)
                                            }.getOrNull()
                                        }
                                        if (parsedDate != null) initialCalendar.time = parsedDate

                                        DatePickerDialog(
                                            context,
                                            { _, year, month, day ->
                                                val selectedCalendar = Calendar.getInstance().apply {
                                                    set(Calendar.YEAR, year)
                                                    set(Calendar.MONTH, month)
                                                    set(Calendar.DAY_OF_MONTH, day)
                                                }
                                                TimePickerDialog(
                                                    context,
                                                    { _, hour, minute ->
                                                        selectedCalendar.set(Calendar.HOUR_OF_DAY, hour)
                                                        selectedCalendar.set(Calendar.MINUTE, minute)
                                                        selectedCalendar.set(Calendar.SECOND, 0)
                                                        val formatted = SimpleDateFormat(
                                                            "yyyy/MM/dd • HH:mm",
                                                            Locale.getDefault()
                                                        ).format(selectedCalendar.time)
                                                        update { current -> current.copy(reportDateTime = formatted) }
                                                    },
                                                    initialCalendar.get(Calendar.HOUR_OF_DAY),
                                                    initialCalendar.get(Calendar.MINUTE),
                                                    true
                                                ).show()
                                            },
                                            initialCalendar.get(Calendar.YEAR),
                                            initialCalendar.get(Calendar.MONTH),
                                            initialCalendar.get(Calendar.DAY_OF_MONTH)
                                        ).show()
                                    }
                                ) {
                                    Icon(Icons.Default.DateRange, contentDescription = "اختيار التاريخ والوقت")
                                }
                            },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodySmall,
                            placeholder = { Text("التاريخ التلقائي", fontSize = 9.sp, maxLines = 1) }
                        )
                    }
                }

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        HeaderVisibilityRow(
                            label = "اسم المؤسسة",
                            checked = settings.showOrganizationName,
                            onCheckedChange = { checked -> update { current -> current.copy(showOrganizationName = checked) } }
                        )
                        HeaderAlignmentPicker(settings.organizationAlignment) { alignment ->
                            update { current -> current.copy(organizationAlignment = alignment) }
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        HeaderVisibilityRow(
                            label = "عنوان التقرير",
                            checked = settings.showReportTitle,
                            onCheckedChange = { checked -> update { current -> current.copy(showReportTitle = checked) } }
                        )
                        HeaderAlignmentPicker(settings.reportTitleAlignment) { alignment ->
                            update { current -> current.copy(reportTitleAlignment = alignment) }
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        HeaderVisibilityRow(
                            label = "التاريخ والوقت",
                            checked = settings.showReportDateTime,
                            onCheckedChange = { checked -> update { current -> current.copy(showReportDateTime = checked) } }
                        )
                        HeaderAlignmentPicker(settings.reportDateTimeAlignment) { alignment ->
                            update { current -> current.copy(reportDateTimeAlignment = alignment) }
                        }
                    }
                }

            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(8.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        "معاينة الترويسة المباشرة",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold
                    )
                    if (!settings.customizationEnabled || settings.showOrganizationName) {
                        PreviewHeaderLine(
                            text = organizationPreview,
                            alignment = if (settings.customizationEnabled) settings.organizationAlignment else "RIGHT",
                            bold = true
                        )
                    }
                    if (!settings.customizationEnabled || settings.showReportTitle) {
                        PreviewHeaderLine(
                            text = reportPreview,
                            alignment = if (settings.customizationEnabled) settings.reportTitleAlignment else "RIGHT",
                            bold = true
                        )
                    }
                    if (!settings.customizationEnabled || settings.showReportDateTime) {
                        PreviewHeaderLine(
                            text = "تاريخ التقرير والوقت: " + datePreview,
                            alignment = if (settings.customizationEnabled) settings.reportDateTimeAlignment else "RIGHT",
                            bold = false
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ReportHeaderLivePreview(
    settings: ReportHeaderSettings,
    organizationName: String,
    reportTitle: String
) {
    val automaticDateTime = SimpleDateFormat("yyyy/MM/dd • HH:mm", Locale.getDefault()).format(Date())
    val organizationPreview = if (settings.customizationEnabled) {
        settings.organizationName.trim().ifBlank { organizationName.ifBlank { "اسم المؤسسة / المنشأة" } }
    } else organizationName.ifBlank { "اسم المؤسسة / المنشأة" }
    val reportPreview = if (settings.customizationEnabled) {
        settings.reportTitle.trim().ifBlank { reportTitle.ifBlank { "عنوان التقرير" } }
    } else reportTitle.ifBlank { "عنوان التقرير" }
    val datePreview = if (settings.customizationEnabled) {
        settings.reportDateTime.trim().ifBlank { automaticDateTime }
    } else automaticDateTime

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                "معاينة الترويسة المباشرة",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold
            )
            if (!settings.customizationEnabled || settings.showOrganizationName) {
                PreviewHeaderLine(
                    text = organizationPreview,
                    alignment = if (settings.customizationEnabled) settings.organizationAlignment else "RIGHT",
                    bold = true
                )
            }
            if (!settings.customizationEnabled || settings.showReportTitle) {
                PreviewHeaderLine(
                    text = reportPreview,
                    alignment = if (settings.customizationEnabled) settings.reportTitleAlignment else "RIGHT",
                    bold = true
                )
            }
            if (!settings.customizationEnabled || settings.showReportDateTime) {
                PreviewHeaderLine(
                    text = "تاريخ التقرير والوقت: $datePreview",
                    alignment = if (settings.customizationEnabled) settings.reportDateTimeAlignment else "RIGHT",
                    bold = false
                )
            }
        }
    }
}

@Composable
private fun HeaderVisibilityRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(checked = checked, onCheckedChange = onCheckedChange)
        Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.width(4.dp))
        Text(
            if (checked) "ظاهر" else "مخفي",
            style = MaterialTheme.typography.labelSmall,
            color = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun HeaderAlignmentPicker(
    current: String,
    onSelect: (String) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        FilterChip(
            modifier = Modifier.weight(1f),
            selected = current == "RIGHT",
            onClick = { onSelect("RIGHT") },
            label = { Text("يمين", fontSize = 12.sp) }
        )
        FilterChip(
            modifier = Modifier.weight(1f),
            selected = current == "CENTER",
            onClick = { onSelect("CENTER") },
            label = { Text("وسط", fontSize = 12.sp) }
        )
        FilterChip(
            modifier = Modifier.weight(1f),
            selected = current == "LEFT",
            onClick = { onSelect("LEFT") },
            label = { Text("يسار", fontSize = 12.sp) }
        )
    }
}

@Composable
private fun PreviewHeaderLine(
    text: String,
    alignment: String,
    bold: Boolean
) {
    val horizontalAlignment = when (alignment) {
        "CENTER" -> Alignment.CenterHorizontally
        "LEFT" -> Alignment.End
        else -> Alignment.Start
    }
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = horizontalAlignment
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal
        )
    }
}
