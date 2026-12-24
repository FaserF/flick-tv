package de.faserf.common

import android.content.Context
import android.text.format.DateFormat
import android.text.format.DateUtils
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Configurable date and time formatting helpers across Screensaver, TV Launcher,
 * Phone Launcher, and Live Wallpapers.
 * Defaults to **24h** (`HH:mm`) and **DD.MM.YYYY** (`dd.MM.yyyy`).
 */
object OsDateTimeFormat {
    fun timeFormatMode(context: Context): String = runCatching {
        EcosystemConfigStore.get(context).current.dynamicWallpaper.timeFormatMode
    }.getOrDefault("24h")

    fun dateFormatMode(context: Context): String = runCatching {
        EcosystemConfigStore.get(context).current.dynamicWallpaper.dateFormatMode
    }.getOrDefault("dd.MM.yyyy")

    fun is24Hour(context: Context): Boolean = when (timeFormatMode(context)) {
        "12h" -> false
        "system" -> DateFormat.is24HourFormat(context)
        else -> true
    }

    fun formatTime(context: Context, date: Date = Date(), locale: Locale = Locale.getDefault()): String =
        SimpleDateFormat(if (is24Hour(context)) "HH:mm" else "h:mm a", locale).format(date)

    fun formatShortDate(context: Context, date: Date = Date(), locale: Locale = Locale.getDefault()): String {
        val pattern = when (dateFormatMode(context)) {
            "yyyy-MM-dd" -> "EEE, yyyy-MM-dd"
            "MM/dd/yyyy" -> "EEE, MM/dd/yyyy"
            "locale_long" -> return DateUtils.formatDateTime(
                context,
                date.time,
                DateUtils.FORMAT_SHOW_WEEKDAY or
                    DateUtils.FORMAT_ABBREV_WEEKDAY or
                    DateUtils.FORMAT_SHOW_DATE or
                    DateUtils.FORMAT_ABBREV_MONTH,
            )
            else -> "EEE, dd.MM.yyyy"
        }
        return SimpleDateFormat(pattern, locale).format(date)
    }

    fun formatFullDate(context: Context, date: Date = Date(), locale: Locale = Locale.getDefault()): String {
        val pattern = when (dateFormatMode(context)) {
            "yyyy-MM-dd" -> "EEEE, yyyy-MM-dd"
            "MM/dd/yyyy" -> "EEEE, MM/dd/yyyy"
            "locale_long" -> return DateUtils.formatDateTime(
                context,
                date.time,
                DateUtils.FORMAT_SHOW_WEEKDAY or
                    DateUtils.FORMAT_SHOW_DATE or
                    DateUtils.FORMAT_SHOW_YEAR,
            )
            else -> "EEEE, dd.MM.yyyy"
        }
        return SimpleDateFormat(pattern, locale).format(date)
    }

    fun formatSecondsSuffix(date: Date = Date(), locale: Locale = Locale.getDefault()): String =
        SimpleDateFormat(":ss", locale).format(date)

    fun timePattern(is24Hour: Boolean, locale: Locale = Locale.getDefault()): String =
        runCatching {
            DateFormat.getBestDateTimePattern(locale, if (is24Hour) "Hm" else "hm")
        }.getOrElse {
            if (is24Hour) "HH:mm" else "h:mm a"
        }

    fun localeShortTime(date: Date = Date(), locale: Locale = Locale.getDefault()): String =
        SimpleDateFormat("HH:mm", locale).format(date)
}
