package com.pyzip.console

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import java.io.File

private val BgBlue = Color(0xFFDBE8FB)
private val Orange = Color(0xFFD98A00)
private val RedC = Color(0xFFD32F2F)
private val GreenC = Color(0xFF2E7D32)
private val SlateC = Color(0xFF455A7A)
private val ConsoleBg = Color(0xFF0F1B2D)
private val Ink = Color(0xFF1B2A41)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Orange)) {
                PyZipApp()
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Btn(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onLong: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    Box(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (enabled) color else color.copy(alpha = 0.35f))
            .combinedClickable(enabled = enabled, onClick = onClick, onLongClick = onLong)
            .padding(horizontal = 6.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private fun colorFor(kind: Char): Color = when (kind) {
    'e' -> Color(0xFFFF6B6B)
    'i' -> Color(0xFF5EDC8A)
    'c' -> Color(0xFF7CC4FF)
    else -> Color.White
}

@Composable
fun ConsoleView(lines: List<LogLine>, autoScroll: Boolean, modifier: Modifier = Modifier) {
    val state = rememberLazyListState()
    LaunchedEffect(lines.size, autoScroll) {
        if (autoScroll && lines.isNotEmpty()) state.scrollToItem(lines.lastIndex)
    }
    if (lines.isEmpty()) {
        Text(
            "Tap UPLOAD ZIP, choose your project .zip, pick the entry file, then press START.",
            color = Color(0xFF9FB3CC), fontFamily = FontFamily.Monospace, fontSize = 12.sp,
            modifier = modifier.padding(10.dp)
        )
        return
    }
    LazyColumn(state = state, modifier = modifier.padding(8.dp)) {
        itemsIndexed(lines) { _, l ->
            Text(
                l.text.ifEmpty { " " }, color = colorFor(l.kind),
                fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 15.sp
            )
        }
    }
}

@Composable
fun PyZipApp(vm: MainViewModel = viewModel()) {
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val lines by vm.lines.collectAsStateWithLifecycle()
    val running by vm.running.collectAsStateWithLifecycle()
    val elapsed by vm.elapsed.collectAsStateWithLifecycle()
    val project by vm.project.collectAsStateWithLifecycle()
    val entry by vm.entry.collectAsStateWithLifecycle()
    val files by vm.files.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val msg by vm.message.collectAsStateWithLifecycle()

    var autoScroll by remember { mutableStateOf(vm.prefs.autoScroll) }
    var input by remember { mutableStateOf("") }
    var showFiles by remember { mutableStateOf(false) }
    var editFile by remember { mutableStateOf<File?>(null) }
    var editCmd by remember { mutableIntStateOf(-1) }
    var showBattery by remember { mutableStateOf(false) }
    var replaceMode by remember { mutableStateOf(false) }
    var entryMenu by remember { mutableStateOf(false) }
    var projMenu by remember { mutableStateOf(false) }
    val cmds = remember { mutableStateListOf(vm.prefs.cmd(1), vm.prefs.cmd(2), vm.prefs.cmd(3)) }

    val zipPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importZip(uri, replaceMode)
    }
    val notifPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
        if (!pm.isIgnoringBatteryOptimizations(ctx.packageName) && !vm.prefs.batteryAsked) showBattery = true
    }
    LaunchedEffect(msg) {
        msg?.let { Toast.makeText(ctx, it, Toast.LENGTH_LONG).show(); vm.message.value = null }
    }

    fun pickZip(replace: Boolean) {
        replaceMode = replace
        zipPicker.launch(arrayOf("*/*"))
    }

    fun send() {
        if (input.isNotEmpty()) { vm.sendInput(input); input = "" }
    }

    Column(
        Modifier.fillMaxSize().background(BgBlue).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        // ------------------------------------------------ top bar
        Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(Orange),
                        contentAlignment = Alignment.Center
                    ) { Text(">_", color = Color.White, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace) }
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text("PY ZIP CONSOLE", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = Ink)
                        Text(
                            if (project.isBlank()) "no project" else "$project // $entry",
                            fontSize = 11.sp, color = Orange, maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(fmtTime(elapsed), fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = Ink)
                    Spacer(Modifier.width(6.dp))
                    val badge = if (running) GreenC else RedC
                    Box(
                        Modifier.clip(RoundedCornerShape(50)).background(badge.copy(alpha = 0.15f))
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) { Text(if (running) "RUNNING" else "STOPPED", color = badge, fontSize = 10.sp, fontWeight = FontWeight.Bold) }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Btn("START", GreenC, Modifier.weight(1f), enabled = !running && !busy) { vm.start() }
                    Btn("STOP", RedC, Modifier.weight(1f), enabled = running) { vm.stop() }
                    Btn("EXIT", SlateC, Modifier.weight(1f)) { vm.stop(); (ctx as? Activity)?.finish() }
                }
            }
        }

        // ------------------------------------------------ project row
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Btn(if (busy) "WORKING..." else "UPLOAD ZIP", Orange, Modifier.weight(1.2f), enabled = !busy) { pickZip(false) }
            Box(Modifier.weight(1f)) {
                Btn("PROJECT \u25BE", SlateC, Modifier.fillMaxWidth()) { projMenu = true }
                DropdownMenu(expanded = projMenu, onDismissRequest = { projMenu = false }) {
                    val list = vm.projects()
                    if (list.isEmpty()) DropdownMenuItem(text = { Text("(none yet)") }, onClick = { projMenu = false })
                    list.forEach { n ->
                        DropdownMenuItem(text = { Text(n) }, onClick = { vm.setProject(n); projMenu = false })
                    }
                }
            }
            Box(Modifier.weight(1f)) {
                Btn(entry.ifBlank { "entry" } + " \u25BE", SlateC, Modifier.fillMaxWidth()) { entryMenu = true }
                DropdownMenu(expanded = entryMenu, onDismissRequest = { entryMenu = false }) {
                    val list = vm.pyFiles()
                    if (list.isEmpty()) DropdownMenuItem(text = { Text("(no .py files)") }, onClick = { entryMenu = false })
                    list.forEach { n ->
                        DropdownMenuItem(text = { Text(n) }, onClick = { vm.setEntry(n); entryMenu = false })
                    }
                }
            }
            Btn(if (showFiles) "CONSOLE" else "FILES", SlateC, Modifier.weight(0.9f)) {
                vm.refreshFiles(); showFiles = !showFiles
            }
        }

        // ------------------------------------------------ console / file tree
        Card(
            Modifier.weight(1f).fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = ConsoleBg),
            shape = RoundedCornerShape(16.dp)
        ) {
            if (showFiles) {
                LazyColumn(Modifier.fillMaxSize().padding(8.dp)) {
                    itemsIndexed(files) { _, n ->
                        val label = "  ".repeat(n.depth) + (if (n.file.isDirectory) "\uD83D\uDCC1 " else "\uD83D\uDCC4 ") + n.file.name
                        Text(
                            label, color = Color.White, fontFamily = FontFamily.Monospace, fontSize = 13.sp,
                            modifier = Modifier.fillMaxWidth()
                                .clickable(enabled = !n.file.isDirectory) { if (vm.canEdit(n.file)) editFile = n.file }
                                .padding(vertical = 5.dp)
                        )
                    }
                }
            } else {
                ConsoleView(lines, autoScroll, Modifier.fillMaxSize())
            }
        }

        // ------------------------------------------------ buttons
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (i in 0..2) {
                Btn("CMD ${i + 1}", Orange, Modifier.weight(1f), onLong = { editCmd = i }) { vm.sendInput(cmds[i]) }
            }
            Btn("STATUS", SlateC, Modifier.weight(1f)) { vm.status() }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Btn("SCROLL: " + if (autoScroll) "ON" else "OFF", Orange, Modifier.weight(1.2f)) {
                autoScroll = !autoScroll; vm.prefs.autoScroll = autoScroll
            }
            Btn("CLEAR", SlateC, Modifier.weight(1f)) { vm.clear() }
            Btn("COPY", SlateC, Modifier.weight(1f)) {
                clipboard.setText(AnnotatedString(lines.joinToString("\n") { it.text })); vm.toast("Copied")
            }
            Btn("SAVE LOG", SlateC, Modifier.weight(1.1f)) { vm.saveLog() }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Btn("INSTALL REQ", GreenC, Modifier.weight(1f), enabled = !running && !busy) { vm.installReqs() }
            Btn("RE-UPLOAD", Orange, Modifier.weight(1f), enabled = !busy) { pickZip(project.isNotBlank()) }
        }

        // ------------------------------------------------ input bar
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = input, onValueChange = { input = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text("\u276F type input for the script...", fontFamily = FontFamily.Monospace, fontSize = 12.sp) },
                singleLine = true,
                textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { send() }),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = Color.White, unfocusedContainerColor = Color.White,
                    focusedBorderColor = Orange, unfocusedBorderColor = Orange
                )
            )
            Spacer(Modifier.width(6.dp))
            Btn("SEND", Orange, Modifier.width(70.dp)) { send() }
        }
    }

    // ------------------------------------------------ dialogs
    if (editCmd >= 0) {
        var t by remember(editCmd) { mutableStateOf(cmds[editCmd]) }
        AlertDialog(
            onDismissRequest = { editCmd = -1 },
            title = { Text("Edit CMD ${editCmd + 1}") },
            text = { OutlinedTextField(value = t, onValueChange = { t = it }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = { cmds[editCmd] = t; vm.prefs.setCmd(editCmd + 1, t); editCmd = -1 }) { Text("SAVE") }
            },
            dismissButton = { TextButton(onClick = { editCmd = -1 }) { Text("CANCEL") } }
        )
    }

    if (showBattery) {
        AlertDialog(
            onDismissRequest = { showBattery = false; vm.prefs.batteryAsked = true },
            title = { Text("Keep scripts running") },
            text = { Text("Allow PY ZIP CONSOLE to ignore battery optimization so your script keeps running when the screen is off.") },
            confirmButton = {
                TextButton(onClick = {
                    showBattery = false; vm.prefs.batteryAsked = true
                    try {
                        ctx.startActivity(
                            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                                .setData(Uri.parse("package:${ctx.packageName}"))
                        )
                    } catch (_: Exception) {
                    }
                }) { Text("ALLOW") }
            },
            dismissButton = { TextButton(onClick = { showBattery = false; vm.prefs.batteryAsked = true }) { Text("LATER") } }
        )
    }

    editFile?.let { f ->
        var text by remember(f) { mutableStateOf(vm.readFile(f)) }
        Dialog(onDismissRequest = { editFile = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxSize().padding(8.dp), shape = RoundedCornerShape(16.dp), color = Color.White) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(vm.relPath(f), fontWeight = FontWeight.Bold, color = Ink, fontFamily = FontFamily.Monospace)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Btn("SAVE", GreenC, Modifier.weight(1f)) { vm.writeFile(f, text); editFile = null }
                        Btn("CLOSE", RedC, Modifier.weight(1f)) { editFile = null }
                    }
                    OutlinedTextField(
                        value = text, onValueChange = { text = it },
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                    )
                }
            }
        }
    }
}
