package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.ui.components.MultiDeviceControlSection
import com.example.ui.viewmodel.InventoryViewModel

/** Dedicated destination for pairing, connected-device history, and per-device permissions. */
@Composable
fun DeviceManagementScreen(viewModel: InventoryViewModel) {
    val isMainDevice by viewModel.isMainDevice.collectAsState()
    val devicePermissions by viewModel.devicePermissions.collectAsState()
    val transferBusy by viewModel.isOwnershipTransferBusy.collectAsState()
    val canTransferOwnership = !isMainDevice && !devicePermissions.isKicked &&
        devicePermissions.warehousePermissions.any { it.canView && it.canTransferMainOwnership }
    var showTransferConfirmation by remember { mutableStateOf(false) }

    LaunchedEffect(isMainDevice) {
        if (isMainDevice) showTransferConfirmation = false
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("إدارة الأجهزة المرتبطة", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(
            "إنشاء روابط الأجهزة الفرعية ومراجعة اتصالها وتحديد صلاحيات كل جهاز بصورة مستقلة.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        if (canTransferOwnership) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        "نقل ملكية الحساب الرئيسي",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "منحك المستخدم الرئيسي الحالي هذه الصلاحية. عند تأكيد النقل يصبح حسابك هو المالك الرئيسي، ويتحول حساب المالك السابق إلى مستخدم فرعي مع الاحتفاظ بمساحة العمل والمخازن والبيانات والأجهزة المرتبطة.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = { showTransferConfirmation = true },
                        enabled = !transferBusy,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("نقل ملكية الحساب الرئيسي إليّ")
                    }
                }
            }
        }

        Spacer(Modifier.height(2.dp))
        MultiDeviceControlSection(viewModel = viewModel)
    }

    if (showTransferConfirmation) {
        AlertDialog(
            onDismissRequest = { if (!transferBusy) showTransferConfirmation = false },
            title = { Text("تأكيد نقل ملكية الحساب الرئيسي") },
            text = {
                Text(
                    "سيصبح حسابك هو الحساب الرئيسي وصاحب صلاحية إدارة مساحة العمل. سيتحول المستخدم الرئيسي الحالي إلى مستخدم فرعي، وسيحتفظ ببياناته وعضويته، وتُمنح له صلاحية مشاهدة وتقارير المخازن. هل تؤكد تنفيذ النقل؟"
                )
            },
            confirmButton = {
                Button(
                    onClick = { viewModel.transferMainOwnership() },
                    enabled = !transferBusy
                ) {
                    Text(if (transferBusy) "جارٍ نقل الملكية..." else "تأكيد النقل")
                }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = { showTransferConfirmation = false },
                    enabled = !transferBusy
                ) {
                    Text("إلغاء")
                }
            }
        )
    }
}
