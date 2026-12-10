package com.phoneuse.update

import com.phoneuse.i18n.tr
import java.util.Locale

/** The download's numbers as the card writes them: "24.2MB", "12.4MB / 24.2MB · 51%". */
object UpdateText {

    fun size(bytes: Long): String = when {
        bytes <= 0 -> "—"
        bytes >= 1024L * 1024 * 1024 -> String.format(Locale.US, "%.1fGB", bytes / (1024.0 * 1024 * 1024))
        bytes >= 1024L * 1024 -> String.format(Locale.US, "%.1fMB", bytes / (1024.0 * 1024))
        bytes >= 1024 -> String.format(Locale.US, "%.0fKB", bytes / 1024.0)
        else -> "${bytes}B"
    }

    /** 0–100; 0 while the total is still unknown. */
    fun percent(done: Long, total: Long): Int = when {
        total <= 0L -> 0
        done <= 0L -> 0
        done >= total -> 100
        else -> (done * 100 / total).toInt()
    }

    fun progress(done: Long, total: Long): String = if (total > 0) {
        tr(
            "${size(done)} / ${size(total)} · ${percent(done, total)}%",
            "${size(done)} / ${size(total)} · ${percent(done, total)}%",
        )
    } else {
        size(done)
    }

    /** What the installer's own screen will say next, in the card's words. */
    fun versionLine(version: SemVer): String = "v$version"
}
