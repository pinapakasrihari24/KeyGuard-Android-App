package com.keyguard.vault

object CsvImporter {

    fun parseLoginsFromCsv(csvText: String): List<LoginCredential> {
        val rows = parseCsvRows(csvText)
        if (rows.size < 2) return emptyList()

        val headers = rows.first().map { it.trim().lowercase().removePrefix("\uFEFF") }

        fun indexOfAny(vararg names: String): Int {
            for (n in names) {
                val idx = headers.indexOf(n)
                if (idx >= 0) return idx
            }
            return -1
        }

        val titleIdx = indexOfAny("name", "title", "service", "account")
        val urlIdx = indexOfAny("url", "login_uri", "website", "uri", "web site")
        val userIdx = indexOfAny("username", "login_username", "user", "email", "login")
        val passIdx = indexOfAny("password", "login_password", "pass")
        val notesIdx = indexOfAny("note", "notes", "extra")
        val totpIdx = indexOfAny("login_totp", "totp", "otp", "2fa")
        val folderIdx = indexOfAny("folder", "group", "grouping")

        if (passIdx < 0 && userIdx < 0) return emptyList()

        val result = mutableListOf<LoginCredential>()
        for (i in 1 until rows.size) {
            val row = rows[i]
            fun col(idx: Int): String = if (idx in row.indices) row[idx].trim() else ""

            val password = col(passIdx)
            val username = col(userIdx)
            val url = col(urlIdx)
            val title = col(titleIdx).ifBlank {
                url.removePrefix("https://").removePrefix("http://").substringBefore("/").ifBlank { "Imported Account" }
            }
            if (password.isBlank() && username.isBlank()) continue

            result.add(
                LoginCredential(
                    title = title,
                    websiteOrApp = url,
                    username = username,
                    password = password,
                    folder = col(folderIdx).ifBlank { "Imported" },
                    notes = col(notesIdx),
                    totpSecret = col(totpIdx)
                )
            )
        }
        return result
    }

    /** RFC 4180 compliant CSV parser handling quoted commas and escaped quotes. */
    fun parseCsvRows(text: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        val currentRow = mutableListOf<String>()
        val field = StringBuilder()
        var inQuotes = false
        var i = 0

        while (i < text.length) {
            val c = text[i]
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') {
                        field.append('"')
                        i++
                    } else {
                        inQuotes = false
                    }
                } else {
                    field.append(c)
                }
            } else {
                when (c) {
                    '"' -> inQuotes = true
                    ',' -> {
                        currentRow.add(field.toString())
                        field.clear()
                    }
                    '\r' -> { /* ignore CR */ }
                    '\n' -> {
                        currentRow.add(field.toString())
                        field.clear()
                        if (currentRow.any { it.isNotBlank() }) rows.add(currentRow.toList())
                        currentRow.clear()
                    }
                    else -> field.append(c)
                }
            }
            i++
        }
        if (field.isNotEmpty() || currentRow.isNotEmpty()) {
            currentRow.add(field.toString())
            if (currentRow.any { it.isNotBlank() }) rows.add(currentRow.toList())
        }
        return rows
    }
}
