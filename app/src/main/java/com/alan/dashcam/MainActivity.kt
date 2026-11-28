package com.alan.dashcam

import android.Manifest
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import android.app.Activity
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.rememberCoroutineScope
import com.alan.dashcam.data.DownloadEngine
import com.alan.dashcam.data.PlaybackSession
import com.alan.dashcam.data.RestoreService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import com.alan.dashcam.ui.PlayTarget
import com.alan.dashcam.ui.EditScreen
import com.alan.dashcam.ui.LiveScreen
import com.alan.dashcam.ui.SettingsScreen
import com.alan.dashcam.ui.PlayerScreen
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.alan.dashcam.data.Saved
import com.alan.dashcam.ui.CAccent
import com.alan.dashcam.ui.CAccentSoft
import com.alan.dashcam.ui.CCard
import com.alan.dashcam.ui.CMuted
import com.alan.dashcam.ui.DashTheme
import com.alan.dashcam.ui.DiagScreen
import com.alan.dashcam.ui.DownloadsScreen
import com.alan.dashcam.ui.FilesScreen
import com.alan.dashcam.ui.HomeScreen

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Saved.init(applicationContext)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        setContent { DashTheme { Root(vm) } }
        // 被从「最近任务」划掉时，用它让记录仪恢复
        try { startService(Intent(this, RestoreService::class.java)) } catch (e: Exception) { }
    }

    override fun onDestroy() {
        super.onDestroy()
        // 其他方式退出时的兜底：没有下载任务就让记录仪恢复
        if (isFinishing && !DownloadEngine.busy) {
            CoroutineScope(Dispatchers.IO).launch { try { PlaybackSession.forceExit() } catch (e: Exception) { } }
        }
    }
}

@Composable
private fun Root(vm: MainViewModel) {
    val ctx = LocalContext.current
    var tab by remember { mutableIntStateOf(0) }
    var player by remember { mutableStateOf<PlayTarget?>(null) }
    var live by remember { mutableStateOf(false) }
    var settings by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<List<SavedVideo>?>(null) }
    var started by remember { mutableIntStateOf(1) }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33) permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    LaunchedEffect(Unit) { vm.toasts.collect { Toast.makeText(ctx, it, Toast.LENGTH_SHORT).show() } }
    LaunchedEffect(Unit) { vm.navigate.collect { tab = it } }

    LifecycleEventEffect(Lifecycle.Event.ON_START) { started = 1; vm.filesVisible(tab == 1) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { started = 0; vm.filesVisible(false) }
    DisposableEffect(tab) {
        vm.filesVisible(tab == 1 && started == 1)
        onDispose { }
    }

    // 退出确认：先让记录仪恢复，再关闭 App
    var confirmExit by remember { mutableStateOf(false) }
    var exiting by remember { mutableStateOf(false) }
    val exitScope = rememberCoroutineScope()
    BackHandler(enabled = player == null && editing == null && !live && !settings && !exiting) { confirmExit = true }

    val items = listOf("首页", "文件", "下载", "诊断")
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (tab) {
                0 -> HomeScreen(vm, { tab = it }, { live = true }, { settings = true })
                1 -> FilesScreen(vm) { f -> player = PlayTarget(f.name, f.time.toString().replace("T", " "), f.path, null) }
                2 -> DownloadsScreen(vm, { v -> player = PlayTarget(v.name, "", null, v.uri) }, { l -> editing = l })
                else -> DiagScreen(vm)
            }
        }
        NavigationBar(containerColor = CCard) {
            items.forEachIndexed { i, t ->
                NavigationBarItem(
                    selected = tab == i,
                    onClick = { tab = i },
                    icon = {
                        Icon(
                            when (i) {
                                0 -> Icons.Filled.Home
                                1 -> Icons.AutoMirrored.Filled.List
                                2 -> Icons.Filled.KeyboardArrowDown
                                else -> Icons.Filled.Settings
                            },
                            null,
                        )
                    },
                    label = { Text(t) },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = CAccent,
                        selectedTextColor = CAccent,
                        indicatorColor = CAccentSoft,
                        unselectedIconColor = CMuted,
                        unselectedTextColor = CMuted,
                    ),
                )
            }
        }
    }
    player?.let { t -> PlayerScreen(t) { player = null } }
    editing?.let { l -> EditScreen(l) { editing = null } }
    if (live) LiveScreen { live = false }
    if (settings) SettingsScreen(vm) { settings = false }
    if (confirmExit) {
        val downloading = DownloadEngine.busy
        AlertDialog(
            onDismissRequest = { if (!exiting) confirmExit = false },
            title = { Text("退出 App？") },
            text = {
                Text(
                    when {
                        exiting -> "正在让记录仪恢复…"
                        downloading -> "下载还在进行，退出后会在后台继续下载，下载完成后记录仪会自动恢复。"
                        else -> "退出前会先让记录仪恢复正常录像状态，请稍等一下。"
                    },
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !exiting,
                    onClick = {
                        exiting = true
                        exitScope.launch {
                            if (!downloading) withTimeoutOrNull(5000) { PlaybackSession.forceExit() }
                            (ctx as? Activity)?.finish()
                        }
                    },
                ) { Text("退出") }
            },
            dismissButton = { TextButton(enabled = !exiting, onClick = { confirmExit = false }) { Text("取消") } },
        )
    }
}
