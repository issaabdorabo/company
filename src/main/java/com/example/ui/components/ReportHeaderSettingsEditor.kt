package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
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

@Composable
fun ReportHeaderSettingsEditor(
    settings: ReportHeaderSettings,
    onSettingsChange: (ReportHeaderSettings) -> Unit,
    organizationName: String,
    reportTitle: String,
    warehouseName: String
) {
    val context = LocalContext.current

    fun update(transform: (ReportHeaderSettings) -> ReportHeaderSettings) {
        val changed = transform(settings)
        ReportHeaderSettingsStore.save(context, changed)
        onSettingsChange(changed)
    }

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
            Text(
                "تخصيص ترويسة التقرير",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
            Text(
                "اترك الاسم فارغاً لاستخدام الاسم التلقائي. التغييرات محفوظة وتنعكس على المعاينة وملف PDF.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            HeaderVisibilityRow(
                label = "اسم المؤسسة / المنشأة",
                checked = settings.showOrganizationName,
                onCheckedChange = { checked -> update { current -> current.copy(showOrganizationName = checked) } }
            )
            OutlinedTextField(
                value = settings.organizationName,
                onValueChange = { value -> update { it.copy(organizationName = value) } },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("عنوان المؤسسة") },
                placeholder = { Text(organizationName.ifBlank { "اسم المؤسسة تلقائياً" }) }
            )
            HeaderAlignmentPicker(settings.organizationAlignment) { alignment ->
                update { current -> current.copy(organizationAlignment = alignment) }
            }

            Spacer(Modifier.height(2.dp))
            HeaderVisibilityRow(
                label = "عنوان التقرير",
                checked = settings.showReportTitle,
                onCheckedChange = { checked -> update { current -> current.copy(showReportTitle = checked) } }
            )
            OutlinedTextField(
                value = settings.reportTitle,
                onValueChange = { value -> update { it.copy(reportTitle = value) } },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("اسم التقرير") },
                placeholder = { Text(reportTitle.ifBlank { "عنوان التقرير تلقائياً" }) }
            )
            HeaderAlignmentPicker(settings.reportTitleAlignment) { alignment ->
                update { current -> current.copy(reportTitleAlignment = alignment) }
            }

            Spacer(Modifier.height(2.dp))
            HeaderVisibilityRow(
                label = "سطر المخزن",
                checked = settings.showWarehouse,
                onCheckedChange = { checked -> update { current -> current.copy(showWarehouse = checked) } }
            )
            OutlinedTextField(
                value = settings.warehouseLabel,
                onValueChange = { value -> update { it.copy(warehouseLabel = value) } },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("تسمية المخزن") },
                placeholder = { Text("المخزن") }
            )
            HeaderAlignmentPicker(settings.warehouseAlignment) { alignment ->
                update { current -> current.copy(warehouseAlignment = alignment) }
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
                    if (settings.showOrganizationName) {
                        PreviewHeaderLine(
                            text = settings.organizationName.ifBlank {
                                organizationName.ifBlank { "اسم المؤسسة / المنشأة" }
                            },
                            alignment = settings.organizationAlignment,
                            bold = true
                        )
                    }
                    if (settings.showReportTitle) {
                        PreviewHeaderLine(
                            text = settings.reportTitle.ifBlank {
                                reportTitle.ifBlank { "عنوان التقرير" }
                            },
                            alignment = settings.reportTitleAlignment,
                            bold = true
                        )
                    }
                    if (settings.showWarehouse) {
                        val label = settings.warehouseLabel.ifBlank { "المخزن" }
                        PreviewHeaderLine(
                            text = "$label: ${warehouseName.ifBlank { "اسم المخزن" }}",
                            alignment = settings.warehouseAlignment,
                            bold = false
                        )
                    }
                }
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
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        FilterChip(
            selected = current == "RIGHT",
            onClick = { onSelect("RIGHT") },
            label = { Text("يمين", fontSize = 11.sp) }
        )
        FilterChip(
            selected = current == "CENTER",
            onClick = { onSelect("CENTER") },
            label = { Text("وسط", fontSize = 11.sp) }
        )
        FilterChip(
            selected = current == "LEFT",
            onClick = { onSelect("LEFT") },
            label = { Text("يسار", fontSize = 11.sp) }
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
