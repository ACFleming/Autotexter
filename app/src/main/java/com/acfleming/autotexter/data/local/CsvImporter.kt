package com.acfleming.autotexter.data.local

import android.content.Context
import android.net.Uri

data class CsvParseResult(
    val headers: List<String>,
    val rows: List<Map<String, String>>,
    val detectedPhoneHeader: String?
)

private val PHONE_KEYWORDS = listOf("phone", "number", "mobile", "cell", "tel", "contact")

class CsvImporter(private val context: Context) {

    fun parse(uri: Uri): CsvParseResult {
        val lines = context.contentResolver.openInputStream(uri)
            ?.bufferedReader()
            ?.readLines()
            ?.filter { it.isNotBlank() }
            ?: error("Could not open file")

        if (lines.isEmpty()) error("CSV file is empty")

        val headers = parseCsvLine(lines.first())
        if (headers.isEmpty()) error("CSV has no headers")

        val rows = lines.drop(1).mapNotNull { line ->
            val values = parseCsvLine(line)
            if (values.size != headers.size) null
            else headers.zip(values).toMap()
        }

        val detectedPhoneHeader = headers.firstOrNull { header ->
            PHONE_KEYWORDS.any { keyword -> header.lowercase().contains(keyword) }
        }

        return CsvParseResult(
            headers = headers,
            rows = rows,
            detectedPhoneHeader = detectedPhoneHeader
        )
    }

    suspend fun importContacts(
        dao: ContactDao,
        rows: List<Map<String, String>>,
        phoneHeader: String
    ) {
        val contacts = rows.mapNotNull { row ->
            val phone = row[phoneHeader]?.trim()
            if (phone.isNullOrBlank()) return@mapNotNull null
            Contact(
                phone = phone,
                columns = row.filterKeys { it != phoneHeader }
            )
        }
        dao.deleteAll()
        dao.insertAll(contacts)
    }

    // Handles quoted fields with commas inside
    private fun parseCsvLine(line: String): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false
        for (ch in line) {
            when {
                ch == '"' -> inQuotes = !inQuotes
                ch == ',' && !inQuotes -> {
                    result.add(current.toString().trim())
                    current.clear()
                }
                else -> current.append(ch)
            }
        }
        result.add(current.toString().trim())
        return result
    }
}
