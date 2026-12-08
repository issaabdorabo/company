package com.example.util

import com.example.data.model.PersonnelLookupOption
import com.example.data.model.PersonnelRecord
import kotlin.math.roundToInt

const val PERSONNEL_OUTSIDE_LIMIT_OPTION_TYPE = "OUTSIDE_LIMIT"
private const val PERSONNEL_OUTSIDE_LIMIT_SEPARATOR = '\u001F'

data class PersonnelOutsideRate(
    val mainUnit: String,
    val total: Int,
    val outside: Int,
    val percentage: Int
)

fun encodePersonnelOutsideLimit(mainUnit: String, percentage: Int): String =
    mainUnit.trim() + PERSONNEL_OUTSIDE_LIMIT_SEPARATOR + percentage.coerceIn(0, 100)

fun personnelOutsideLimitUnit(encodedName: String): String =
    encodedName.substringBefore(PERSONNEL_OUTSIDE_LIMIT_SEPARATOR, encodedName).trim()

fun parsePersonnelOutsideLimits(options: List<PersonnelLookupOption>): Map<String, Int> =
    options.asSequence()
        .filter { it.optionType == PERSONNEL_OUTSIDE_LIMIT_OPTION_TYPE }
        .sortedBy { it.createdAt }
        .mapNotNull { option ->
            val separator = option.name.lastIndexOf(PERSONNEL_OUTSIDE_LIMIT_SEPARATOR)
            if (separator <= 0) return@mapNotNull null
            val unit = option.name.substring(0, separator).trim()
            val percentage = option.name.substring(separator + 1).toIntOrNull()
            if (unit.isBlank() || percentage == null || percentage !in 0..100) null
            else unit to percentage
        }
        .toMap()

fun calculatePersonnelOutsideRates(records: List<PersonnelRecord>): List<PersonnelOutsideRate> =
    records.groupBy { it.mainUnit.trim().ifBlank { "غير محددة" } }
        .map { (unit, people) ->
            val outside = people.count { it.personStatus != "موجود" }
            PersonnelOutsideRate(
                mainUnit = unit,
                total = people.size,
                outside = outside,
                percentage = if (people.isEmpty()) 0 else (outside * 100f / people.size).roundToInt()
            )
        }
        .sortedBy { it.mainUnit }

fun calculatePersonnelOutsideTotal(records: List<PersonnelRecord>): PersonnelOutsideRate {
    val outside = records.count { it.personStatus != "موجود" }
    return PersonnelOutsideRate(
        mainUnit = "جميع الفروع الرئيسية",
        total = records.size,
        outside = outside,
        percentage = if (records.isEmpty()) 0 else (outside * 100f / records.size).roundToInt()
    )
}
