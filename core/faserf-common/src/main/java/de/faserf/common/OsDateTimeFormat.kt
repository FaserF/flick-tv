package de.faserf.common

import android.content.Context
import android.text.format.DateFormat
import android.text.format.DateUtils
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * OS-aware date and time formatting helpers that follow the device's
 * 12h/24h preference and active locale automatically.
 */
object OsDateTimeFormat {
    fun is24Hour(context: Context): Boolean = DateFormat.is24HourFormat(context)

    fun formatTime(context: Context, date: Date = Date()): String =
        DateFormat.getTimeFormat(context).format(date)

    fun formatShortDate(context: Context, date: Date = Date()): String =
        DateUtils.formatDateTime(
            context,
            date.time,
            DateUtils.FORMAT_SHOW_WEEKDAY or
                DateUtils.FORMAT_ABBREV_WEEKDAY or
                DateUtils.FORMAT_SHOW_DATE or
                DateUtils.FORMAT_ABBREV_MONTH,
        )

    fun formatFullDate(context: Context, date: Date = Date()): String =
        DateUtils.formatDateTime(
            context,
            date.time,
            DateUtils.FORMAT_SHOW_WEEKDAY or
                DateUtils.FORMAT_SHOW_DATE or
                DateUtils.FORMAT_SHOW_YEAR,
        )

    fun formatSecondsSuffix(date: Date = Date(), locale: Locale = Locale.getDefault()): String =
        SimpleDateFormat(":ss", locale).format(date)

    fun timePattern(is24Hour: Boolean, locale: Locale = Locale.getDefault()): String =
        runCatching {
            DateFormat.getBestDateTimePattern(locale, if (is24Hour) "Hm" else "hm")
        }.getOrElse {
            if (is24Hour) "HH:mm" else "h:mm a"
        }

    fun localeShortTime(date: Date = Date(), locale: Locale = Locale.getDefault()): String =
        java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT, locale).format(date)
}
