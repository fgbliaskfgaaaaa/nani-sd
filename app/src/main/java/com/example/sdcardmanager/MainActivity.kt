package com.example.sdcardmanager

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import java.io.File

class MainActivity : ComponentActivity() {
    private var storageGranted by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                MaterialTheme { Root() }
            }
        }
    }

    // کاربر ممکن است مجوز را در تنظیمات تغییر داده باشد
    override fun onResume() {
        super.onResume()
        storageGranted = if (Build.VERSION.SDK_INT >= 30) {
            Environment.isExternalStorageManager()
        } else {
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
                PackageManager.PERMISSION_GRANTED
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun Root() {
        val prefs = remember { getSharedPreferences("folders", Context.MODE_PRIVATE) }
        var source by remember { mutableStateOf(prefs.getString("sourcePath", null)?.let(::File)) }
        var target by remember { mutableStateOf(prefs.getString("targetPath", null)?.let(::File)) }
        var tab by remember { mutableIntStateOf(0) }

        val notificationRequest = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { }
        val storageRequest = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { storageGranted = it }
        LaunchedEffect(Unit) {
            if (Build.VERSION.SDK_INT >= 33) {
                notificationRequest.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        Scaffold(topBar = {
            TopAppBar(title = { Text("مدیریت کارت حافظه microSD") })
        }) { padding ->
            Column(Modifier.padding(padding)) {
                TabRow(selectedTabIndex = tab) {
                    Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("فایل‌ها") })
                    Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("برنامه‌ها") })
                }
                when {
                    !storageGranted -> Column(
                        Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Text("برای کپی و انتقال، برنامه به دسترسی مدیریت همه فایل‌ها نیاز دارد.")
                        Button(onClick = {
                            if (Build.VERSION.SDK_INT >= 30) {
                                startActivity(
                                    Intent(
                                        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                        Uri.parse("package:$packageName")
                                    )
                                )
                            } else {
                                storageRequest.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                            }
                        }) { Text("دادن دسترسی") }
                    }
                    tab == 1 -> AppsScreen(target)
                    else -> Files(
                        source, target,
                        onSource = { source = it; prefs.edit().putString("sourcePath", it.path).apply() },
                        onTarget = { target = it; prefs.edit().putString("targetPath", it.path).apply() }
                    )
                }
            }
        }
    }

    @Composable
    private fun Files(source: File?, target: File?, onSource: (File) -> Unit, onTarget: (File) -> Unit) {
        var picking by remember { mutableStateOf<((File) -> Unit)?>(null) }
        var confirmMove by remember { mutableStateOf(false) }
        val ready = source != null && target != null && !Transfer.busy
        fun start(move: Boolean) {
            val src = source ?: return
            val dst = target ?: return
            val problem = Locations.problem(src, dst, move)
            if (problem != null) Transfer.status = "خطا: $problem"
            else TransferService.start(this, src.path, dst.path, move)
        }

        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Button(onClick = { picking = onSource }, enabled = !Transfer.busy,
                modifier = Modifier.fillMaxWidth()) { Text("انتخاب پوشه مبدأ") }
            Text(source?.path ?: "مبدأ انتخاب نشده است")
            OutlinedButton(onClick = { picking = onTarget }, enabled = !Transfer.busy,
                modifier = Modifier.fillMaxWidth()) { Text("انتخاب پوشه مقصد") }
            Text(target?.path ?: "مقصد انتخاب نشده است")

            if (Transfer.busy) {
                LinearProgressIndicator(progress = { Transfer.progress }, modifier = Modifier.fillMaxWidth())
                TextButton(onClick = { TransferService.cancel(this@MainActivity) },
                    modifier = Modifier.fillMaxWidth()) { Text("لغو") }
            }
            Button(enabled = ready, modifier = Modifier.fillMaxWidth(),
                onClick = { start(false) }) { Text("کپی به کارت حافظه") }
            OutlinedButton(enabled = ready, modifier = Modifier.fillMaxWidth(),
                onClick = { confirmMove = true }) { Text("انتقال (کپی و سپس حذف مبدأ)") }
            HorizontalDivider()
            Text(Transfer.status)
        }

        picking?.let { pick ->
            FolderPicker(onPick = { pick(it); picking = null }, onDismiss = { picking = null })
        }
        if (confirmMove) {
            AlertDialog(
                onDismissRequest = { confirmMove = false },
                title = { Text("انتقال فایل‌ها؟") },
                text = { Text("پس از کپی و بررسی همه فایل‌ها، نسخه اصلی آن‌ها از مبدأ حذف می‌شود.") },
                confirmButton = {
                    TextButton(onClick = { confirmMove = false; start(true) }) { Text("انتقال") }
                },
                dismissButton = { TextButton(onClick = { confirmMove = false }) { Text("انصراف") } }
            )
        }
    }
}
