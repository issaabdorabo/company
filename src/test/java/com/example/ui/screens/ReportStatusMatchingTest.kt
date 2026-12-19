package com.example.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportStatusMatchingTest {

    @Test
    fun reportStatusMatching_ignoresSurroundingAndRepeatedWhitespace() {
        assertTrue(reportStatusMatches("  مفقود   مؤقتاً ", "مفقود مؤقتاً"))
        assertFalse(reportStatusMatches("مفقود", "تالف"))
    }

    @Test
    fun reportStatusMatching_ignoresArabicDiacriticsAndTatweel() {
        assertTrue(reportStatusMatches("تَالِف", "تالـف"))
    }

    @Test
    fun matrixStatusCounter_countsCustomStatusesWithoutSerialNumberRequirements() {
        val rowStatuses = listOf("مفقود", "جاهز", "مفقود ", "تالف")

        assertEquals(2, countReportRowsForStatus(rowStatuses, "مفقود"))
        assertEquals(1, countReportRowsForStatus(rowStatuses, "تالف"))
        assertEquals(0, countReportRowsForStatus(rowStatuses, "مستلم"))
    }
}
