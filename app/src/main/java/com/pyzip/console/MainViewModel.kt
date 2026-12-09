package com.pyzip.console

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class LogLine(val kind: Char, val text: String)
data class FileNode(val file: File, val depth: Int)

fun fmtTime(sec: Long): String =
    String.format(Locale.US, "%02d:%02d:%02d", sec / 3600, (sec % 3600) / 60, sec % 60)

private val ANSI = Regex("\u001B\\[[0-9;?]*[ -/]*[@-~]")

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val ctx: Context = app.applicationContext
    val prefs = Prefs(ctx)
    private val root = File(ctx.filesDir, "projects").also { it.mkdirs() }
    private val runDir = RunLog.dir(ctx)
    private val logFile = File(runDir, "console.log")
    private val stdinFile = File(runDir, "stdin.txt")
    private val runningFile = File(runDir, "running")
    private val lock = Any()
    private var offset = 0L

    val lines = MutableStateFlow<List<LogLine>>(emptyList())
    val running = MutableStateFlow(false)
    val elapsed = MutableStateFlow(0L)
    val project = MutableStateFlow(prefs.project)
    val entry = MutableStateFlow(prefs.entry)
    val files = MutableStateFlow<List<FileNode>>(emptyList())
    val busy = MutableStateFlow(false)
    val message = MutableStateFlow<String?>(null)

    init {
        refreshFiles()
        viewModelScope.launch(Dispatchers.IO) {
            while (true) {
                try {
                    readNew()
                    updateRunning()
                } catch (_: Exception) {
                }
                delay(200)
            }
        }
    }

    fun toast(s: String) { message.value = s }
    fun log(kind: Char, text: String) = RunLog.append(ctx, kind, text)

    // ---------------------------------------------------------------- log tail
    private fun readNew() { synchronized(lock) {
        if (!logFile.exists()) { offset = 0; return@synchronized }
        val len = logFile.length()
        if (len < offset) offset = 0
        if (len == offset) return@synchronized
        val want = (len - offset).coerceAtMost(1_000_000L).toInt()
        val bytes = ByteArray(want)
        RandomAccessFile(logFile, "r").use { it.seek(offset); it.readFully(bytes) }
        val last = bytes.lastIndexOf('\n'.code.toByte())
        if (last < 0) return@synchronized
        val text = String(bytes, 0, last, Charsets.UTF_8)
        offset += last + 1
        val fresh = text.split('\n')
            .filter { it.length >= 2 }
            .map { LogLine(it[0], ANSI.replace(it.substring(2), "")) }
        if (fresh.isNotEmpty()) lines.update { (it + fresh).takeLast(1000) }
    } }

    private fun isPyAlive(): Boolean {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        return am.runningAppProcesses?.any { it.processName == ctx.packageName + ":py" } == true
    }

    private fun updateRunning() {
        val alive = isPyAlive()
        val start = if (alive && runningFile.exists())
            runningFile.readText().trim().toLongOrNull() else null
        if (!alive && runningFile.exists()) runningFile.delete()
        running.value = start != null
        if (start != null) elapsed.value = ((System.currentTimeMillis() - start) / 1000).coerceAtLeast(0)
    }

    // ---------------------------------------------------------------- projects
    fun projectDir(): File = File(root, project.value)

    fun projects(): List<String> =
        root.listFiles()?.filter { it.isDirectory && !it.name.endsWith(".tmp") }?.map { it.name }?.sorted()
            ?: emptyList()

    fun relPath(f: File): String = f.relativeTo(projectDir()).path

    fun pyFiles(): List<String> =
        files.value.filter { !it.file.isDirectory && it.file.name.endsWith(".py") }.map { relPath(it.file) }

    fun setProject(name: String) {
        prefs.project = name
        project.value = name
        val dir = File(root, name)
        val e = if (File(dir, "main.py").isFile) "main.py"
        else dir.listFiles()?.firstOrNull { it.name.endsWith(".py") }?.name ?: "main.py"
        setEntry(e)
        refreshFiles()
    }

    fun setEntry(e: String) {
        entry.value = e
        prefs.entry = e
    }

    fun refreshFiles() {
        val dir = projectDir()
        if (project.value.isBlank() || !dir.isDirectory) { files.value = emptyList(); return }
        val out = ArrayList<FileNode>()
        fun walk(d: File, depth: Int) {
            val kids = d.listFiles()
                ?.filter { it.name != ".pylibs" && it.name != "__pycache__" }
                ?.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() })) ?: return
            for (k in kids) {
                if (out.size >= 600) return
                out.add(FileNode(k, depth))
                if (k.isDirectory && depth < 6) walk(k, depth + 1)
            }
        }
        walk(dir, 0)
        files.value = out
    }

    private fun displayName(uri: Uri): String {
        ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
            val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (i >= 0 && c.moveToFirst()) return c.getString(i) ?: "project.zip"
        }
        return "project.zip"
    }

    fun importZip(uri: Uri, replaceCurrent: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            busy.value = true
            try {
                if (running.value) stop()
                val name = if (replaceCurrent && project.value.isNotBlank()) project.value
                else displayName(uri).replace(Regex("\\.zip$", RegexOption.IGNORE_CASE), "")
                    .replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "project" }
                val input = ctx.contentResolver.openInputStream(uri) ?: throw IOException("Cannot open file")
                input.use { ZipUtil.extract(it, File(root, name)) }
                setProject(name)
                val n = File(root, name).walkTopDown().count { it.isFile }
                log('i', "[+] Imported '$name' ($n files). Entry: ${entry.value}")
                if (File(File(root, name), "requirements.txt").isFile)
                    log('i', "[i] requirements.txt found - tap INSTALL REQ to fetch packages")
            } catch (e: Exception) {
                log('e', "[!] Import failed: ${e.message}")
            } finally {
                busy.value = false
            }
        }
    }

    // ---------------------------------------------------------------- run control
    private fun startSvc(action: String, entryName: String) {
        val i = Intent(ctx, PyService::class.java).setAction(action)
            .putExtra("dir", projectDir().absolutePath)
            .putExtra("entry", entryName)
        ContextCompat.startForegroundService(ctx, i)
    }

    private fun trimLog() {
        synchronized(lock) {
            if (logFile.length() > 2_000_000) {
                logFile.delete()
                offset = 0
            }
        }
    }

    fun start() {
        if (project.value.isBlank()) { toast("Upload a zip first"); return }
        if (running.value) return
        val e = entry.value
        if (!File(projectDir(), e).isFile) { log('e', "[!] $e not found in project"); return }
        trimLog()
        stdinFile.delete()
        stdinFile.createNewFile()
        log('i', "[*] Starting $e ...")
        startSvc(PyService.ACTION_RUN, e)
    }

    fun installReqs() {
        if (project.value.isBlank()) { toast("Upload a zip first"); return }
        if (running.value) { toast("Stop the running script first"); return }
        if (!File(projectDir(), "requirements.txt").isFile) { toast("No requirements.txt in project"); return }
        trimLog()
        log('i', "[*] Installing requirements (pure-Python packages from PyPI)...")
        startSvc(PyService.ACTION_INSTALL, "")
    }

    fun stop() {
        ctx.stopService(Intent(ctx, PyService::class.java))
        runningFile.delete()
        running.value = false
        log('i', "[*] Stopped")
    }

    fun sendInput(text: String) {
        if (!running.value) { toast("Script is not running"); return }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                FileOutputStream(stdinFile, true).use {
                    it.write((text.replace("\n", " ") + "\n").toByteArray(Charsets.UTF_8))
                }
                log('c', "\u276F $text")
            } catch (e: Exception) {
                log('e', "[!] Could not send input: ${e.message}")
            }
        }
    }

    fun status() {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        val st = if (running.value) "RUNNING" else "STOPPED"
        log('i', "[i] project=${project.value.ifBlank { "-" }} entry=${entry.value} state=$st " +
                "time=${fmtTime(elapsed.value)} free_ram=${mi.availMem / 1048576}MB")
    }

    fun clear() {
        viewModelScope.launch(Dispatchers.IO) {
            synchronized(lock) {
                try { RandomAccessFile(logFile, "rw").use { it.setLength(0) } } catch (_: Exception) {}
                offset = 0
                lines.value = emptyList()
            }
        }
    }

    fun saveLog() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val dir = ctx.getExternalFilesDir(null) ?: ctx.filesDir
                val f = File(dir, "pyzip-log-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".txt")
                f.writeText(lines.value.joinToString("\n") { it.text })
                toast("Saved: ${f.absolutePath}")
            } catch (e: Exception) {
                toast("Save failed: ${e.message}")
            }
        }
    }

    // ---------------------------------------------------------------- editor
    fun canEdit(f: File): Boolean {
        if (!f.isFile) return false
        if (f.length() > 500_000) { toast("File too large to edit"); return false }
        val buf = ByteArray(4000)
        val n = f.inputStream().use { it.read(buf) }
        if (n > 0 && buf.take(n).any { it == 0.toByte() }) { toast("Binary file - cannot edit"); return false }
        return true
    }

    fun readFile(f: File): String = try { f.readText() } catch (e: Exception) { "" }

    fun writeFile(f: File, text: String) {
        try { f.writeText(text); toast("Saved ${f.name}") } catch (e: Exception) { toast("Save failed: ${e.message}") }
    }
}
