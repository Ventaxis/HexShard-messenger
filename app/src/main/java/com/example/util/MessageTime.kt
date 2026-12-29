package com.example.util

import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale

/**
 * Display helper for chat timestamps.
 *
 * Message time strings are written by the sender's device into the message row
 * (`time_str`) and can arrive in different styles: "10:26 PM" from older builds
 * or 12-hour locales, "22:26" from 24-hour devices. The list and bubble must
 * read in one format, so the value is normalised to 24-hour HH:mm at render
 * time; anything unparseable falls back to the stored value untouched.
 */
object MessageTime {
    private val twelveHour = DateTimeFormatter.ofPattern("h:mm a", Locale.US)
    private val twentyFourHour = DateTimeFormatter.ofPattern("H:mm", Locale.US)
    private val output = DateTimeFormatter.ofPattern("HH:mm", Locale.US)

    /** Returns HH:mm for a stored time string, or the original string when unsure. */
    fun normalize(raw: String): String {
        val s = raw.trim()
        if (s.isEmpty()) return raw
        for (format in listOf(twelveHour, twentyFourHour)) {
            try {
                return LocalTime.parse(s, format).format(output)
            } catch (_: DateTimeParseException) {
                // try the next pattern
            }
        }
        return raw
    }

    /** Current wall-clock time in the same 24-hour format used by the chat UI. */
    fun now(): String = LocalTime.now().format(output)
}
