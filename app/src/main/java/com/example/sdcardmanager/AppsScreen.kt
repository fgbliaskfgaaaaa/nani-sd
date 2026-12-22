package com.example.sdcardmanager

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.provider.Settings
import android.text.format.Formatter
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

private class InstalledApp(val label: String, val packageName: String, val apks: List<File>) {
    val size = apks.sumOf { it.length() }
}

private fun loadApps(context: Context): List<InstalledApp> {
    val pm = context.packageManager
    return pm.getInstalledApplications(0)
        .filter { it.flags and ApplicationInfo.FLAG_SYSTEM == 0 }
        .map { info ->
            val paths = listOf(info.sourceDir) + info.splitSourceDirs.orEmpty()
            InstalledApp(info.loadLabel(pm).toString(), info.packageName, paths.map(::File))
        }
        .sortedBy { it.label.lowercase() }
}

/** فایل‌های APK (بدون داده‌های برنامه) را در پوشه مقصد ذخیره می‌کند. */
private fun backup(app: InstalledApp, target: File) {
    val dir = File(target, "APK Backups/${app.packageName}")
    if (!dir.isDirectory && !dir.mkdirs()) throw IOException("ساخت پوشه پشتیبان ناموفق بود")
    for (apk in app.apks) {
        val temp = File(dir, apk.name + ".tmp")
        try {
            apk.copyTo(temp, overwrite = true)
            if (!temp.renameTo(File(dir, apk.name))) throw IOException("ذخیره ${apk.name} ناموفق بود")
        } finally {
            temp.delete()
        }
    }
}

@Composable
fun AppsScreen(target: File?) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var apps by remember { mutableStateOf<List<InstalledApp>?>(null) }
    var message by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { apps = withContext(Dispatchers.IO) { loadApps(context) } }

    Column(Modifier.padding(horizontal = 20.dp)) {
        Text(
            if (target == null) "برای پشتیبان‌گیری، ابتدا در بخش فایل‌ها پوشه مقصد را انتخاب کنید."
            else "پشتیبان APK در: ${target.path}/APK Backups"
        )
        if (message.isNotEmpty()) Text(message)
        val list = apps
        if (list == null) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        } else {
            LazyColumn {
                items(list, key = { it.packageName }) { app ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                        Text(app.label, style = MaterialTheme.typography.titleMedium)
                        Text(Formatter.formatFileSize(context, app.size))
                        Row {
                            TextButton(enabled = target != null && !working, onClick = {
                                val dst = target ?: return@TextButton
                                working = true
                                message = "در حال پشتیبان‌گیری از ${app.label}..."
                                scope.launch {
                                    message = try {
                                        withContext(Dispatchers.IO) { backup(app, dst) }
                                        "پشتیبان ${app.label} ذخیره شد."
                                    } catch (e: IOException) {
                                        "خطا: ${e.localizedMessage}"
                                    }
                                    working = false
                                }
                            }) { Text("پشتیبان APK") }
                            TextButton(onClick = {
                                context.startActivity(
                                    Intent(
                                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.parse("package:${app.packageName}")
                                    )
                                )
                            }) { Text("مدیریت / حذف") }
                        }
                    }
                    HorizontalDivider()
                }
            }
        }
    }
}
