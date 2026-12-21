package com.example.util

import java.util.Locale

/**
 * Converts low-level connectivity/backend errors into concise Arabic guidance.
 * The app does not change Android's DNS configuration; it only identifies the
 * failure and explains the safe device-side checks to the user.
 */
object ArabicErrorFormatter {
    fun translate(message: String?): String {
        val raw = message?.trim().orEmpty()
        if (raw.isBlank()) return "تعذر إكمال العملية. حاول مرة أخرى."

        val lower = raw.lowercase(Locale.ROOT)

        if (lower.contains("23505") ||
            lower.contains("unique_violation") ||
            lower.contains("duplicate key") ||
            lower.contains("unique constraint")
        ) {
            val serialNumber = Regex("""الرقم المميز\s*\(([^)]+)\)""")
                .find(raw)?.groupValues?.getOrNull(1)
            val serialConflict = lower.contains("serial") || lower.contains("الرقم المميز")
            return if (serialConflict) {
                val numberLabel = serialNumber?.let { " ($it)" }.orEmpty()
                "تعارض في الرقم المميز$numberLabel: هذا الرقم مستخدم لوحدة أخرى للصنف نفسه. " +
                    "راجع شاشة فحص الأرقام المميزة، وافحص الوحدات في جميع المخازن قبل إعادة المزامنة."
            } else {
                "تعذر حفظ البيانات لوجود قيمة مكررة في حقل يجب أن يكون فريداً. " +
                    "راجع رقم الفرد أو الرقم المميز والسجل الذي يستخدم القيمة نفسها."
            }
        }

        if (listOf(
                "cancellationexception",
                "cancellation exception",
                "job was cancelled",
                "job cancelled",
                "coroutine was cancelled"
            ).any(lower::contains)
        ) {
            return "تم إلغاء العملية قبل اكتمالها، وغالباً يحدث ذلك عند مغادرة الشاشة أو بدء طلب أحدث. هذا الإلغاء الطبيعي لا يعني انهيار التطبيق. أعد المحاولة فقط إذا لم تظهر نتيجة العملية."
        }

        if (listOf(
                "unable to resolve host",
                "no address associated with hostname",
                "unknownhostexception",
                "unknown host",
                "dns resolution",
                "temporary failure in name resolution"
            ).any(lower::contains)
        ) {
            return "تعذر العثور على عنوان خادم Supabase عبر DNS. تأكد من اتصال الإنترنت، ثم افتح إعدادات الشبكة في Android واجعل DNS الخاص (Private DNS) على «تلقائي». أوقف VPN أو مانع الإعلانات مؤقتاً إن وجد، ثم اضغط «فحص الاتصال» أو «مزامنة الآن»."
        }

        if (listOf("timeout", "timed out", "sockettimeout", "request timeout").any(lower::contains)) {
            return "انتهت مهلة الاتصال بالخدمة السحابية. تحقق من استقرار الإنترنت ثم أعد المحاولة. بقيت بياناتك المحلية محفوظة."
        }
        if (listOf(
                "connection reset", "connection reset by peer", "connection closed",
                "socket closed", "unexpected end of stream", "eofexception",
                "broken pipe", "connection aborted"
            ).any(lower::contains)
        ) {
            return "انقطع الاتصال بالخادم أثناء تبادل البيانات. بيانات المخزون المحفوظة على الجهاز لم تُحذف؛ تحقق من استقرار الشبكة ثم أعد المزامنة."
        }
        if (listOf("502", "bad gateway", "503", "service unavailable", "504", "gateway timeout", "500 internal server error").any(lower::contains)) {
            return "الخدمة السحابية لا تستجيب حالياً أو تواجه ضغطاً مؤقتاً. سيحتفظ التطبيق بالتغييرات محلياً ويعيد المزامنة عند استقرار الخدمة."
        }
        if (listOf("device_revoked", "device_not_authorized").any(lower::contains)) {
            return "تم إيقاف هذا الجهاز أو إلغاء اعتماده من المستخدم الرئيسي. أرسل طلب ربط جديداً وانتظر الموافقة."
        }
        if (listOf("not_workspace_member", "member_not_active", "workspace_member_inactive").any(lower::contains)) {
            return "هذا الحساب غير مرتبط حالياً بمساحة العمل. أرسل طلب انضمام جديداً إلى المستخدم الرئيسي."
        }
        if (listOf("401", "unauthorized", "jwt expired", "invalid jwt", "auth_required").any(lower::contains)) {
            return "انتهت جلسة تسجيل الدخول أو لم تعد صالحة. سجّل الدخول بحساب Google مرة أخرى."
        }
        if (listOf("403", "forbidden", "permission denied", "owner_required", "warehouse_access_denied", "global_catalog_write_denied").any(lower::contains)) {
            return "رفض الخادم الطلب بسبب عدم كفاية الصلاحيات. اطلب من المستخدم الرئيسي مراجعة صلاحية الجهاز والمخزن."
        }
        if (listOf("warehouse_required", "warehouse_not_in_workspace").any(lower::contains)) {
            return "تعذر تحديد المخزن المرتبط بالعملية. راجع اختيار المخزن وصلاحيات الجهاز."
        }
        if (listOf("429", "too many requests", "rate limit").any(lower::contains)) {
            return "الخدمة السحابية تستقبل طلبات كثيرة حالياً. انتظر قليلاً ثم أعد المحاولة."
        }
        if (listOf("ssl", "certificate", "certpath", "handshake").any(lower::contains)) {
            return "تعذر إنشاء اتصال آمن بالخدمة السحابية. تحقق من ضبط التاريخ والوقت تلقائياً في الجهاز ثم أعد المحاولة."
        }
        if (listOf(
                "network is unreachable", "connection refused", "failed to connect",
                "no internet", "unable to connect", "network request failed",
                "failed to execute http call"
            ).any(lower::contains)
        ) {
            return "لا يمكن الوصول إلى الخادم حالياً. تحقق من اتصال Wi-Fi أو بيانات الهاتف، وأوقف VPN أو مانع الإعلانات مؤقتاً إن وجد، ثم أعد المحاولة."
        }

        // Preserve Arabic application messages, but do not leak embedded HTTP/exception text.
        val containsTechnicalEnglish = listOf(
            "http request", "failed with message", "exception", "unknownhost",
            "java.net", "io.ktor", "postgrest", "supabase.co", "device_revoked",
            "device_not_authorized", "not_workspace_member", "member_not_active",
            "warehouse_access_denied", "warehouse_required", "global_catalog_write_denied"
        ).any(lower::contains)
        if (raw.any { it in '\u0600'..'\u06FF' } && !containsTechnicalEnglish) return raw

        return "تعذر الاتصال بالخدمة السحابية. تحقق من الإنترنت ثم أعد المحاولة."
    }
}
