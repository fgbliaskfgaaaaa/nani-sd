package com.example.sdcardmanager

import java.io.File

object Locations {
    fun isSameOrInside(child: File, parent: File): Boolean {
        val c = child.canonicalPath.lowercase()
        val p = parent.canonicalPath.lowercase().trimEnd('/')
        return c == p || c.startsWith("$p/")
    }

    /** پیام خطا، یا null اگر این دو پوشه قابل استفاده باشند. */
    fun problem(source: File, target: File, move: Boolean): String? = when {
        !source.isDirectory -> "پوشه مبدأ در دسترس نیست."
        !target.isDirectory -> "پوشه مقصد در دسترس نیست."
        isSameOrInside(target, source) -> "مقصد نمی‌تواند خود پوشه مبدأ یا داخل آن باشد."
        move && isSameOrInside(source, target) -> "در انتقال، مبدأ نمی‌تواند داخل مقصد باشد."
        else -> null
    }
}
