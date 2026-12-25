package com.famliy.shared

/** Arabic keyboards type digits such as ٧; the server expects 7. */
fun asciiDigits(text: String): String = text.map { if (it.isDigit()) it.digitToInt().digitToChar() else it }.joinToString("")

/** The number in the form the server stores, or null when it is not a phone number. */
fun normalizedPhone(text: String): String? =
    asciiDigits(text).filterNot { it.isWhitespace() || it in "-()" }.takeIf { it.matches(Regex("\\+?[0-9]{5,15}")) }
