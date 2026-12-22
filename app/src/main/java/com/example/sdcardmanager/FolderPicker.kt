package com.example.sdcardmanager

import android.content.Context
import android.os.Environment
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.io.File

/** حافظه داخلی و کارت‌های حافظه متصل. */
fun storageRoots(context: Context): List<Pair<String, File>> =
    context.getExternalFilesDirs(null).filterNotNull().map { dir ->
        val root = File(dir.path.substringBefore("/Android/"))
        val internal = root == Environment.getExternalStorageDirectory()
        (if (internal) "حافظه داخلی" else "کارت حافظه ${root.name}") to root
    }

@Composable
fun FolderPicker(onPick: (File) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val roots = remember { storageRoots(context) }
    var current by remember { mutableStateOf<File?>(null) }
    val folder = current
    val entries = remember(folder) {
        if (folder == null) roots
        else folder.listFiles { f -> f.isDirectory }.orEmpty()
            .sortedBy { it.name.lowercase() }.map { it.name to it }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(folder?.path ?: "انتخاب حافظه") },
        text = {
            Column {
                if (folder != null) {
                    TextButton(onClick = {
                        current = if (roots.any { it.second == folder }) null else folder.parentFile
                    }) { Text("بازگشت") }
                }
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(entries) { (label, file) ->
                        Text(label, Modifier.fillMaxWidth().clickable { current = file }.padding(12.dp))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = folder != null, onClick = { folder?.let(onPick) }) { Text("انتخاب این پوشه") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("انصراف") } }
    )
}
