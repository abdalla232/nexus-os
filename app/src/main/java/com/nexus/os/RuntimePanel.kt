package com.nexus.os

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.Process
import android.os.SystemClock
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.nexus.ipc.IRuntimeProbe
import kotlinx.coroutines.*
import java.io.File

private const val RUNTIME = "com.nexus.runtime"
private const val MARKER = "nexus-ipc-probe"
private data class ProbeResult(val shellUid: Int, val runtimeUid: Int, val runtimeToShell: String,
    val shellToRuntime: String, val markerReady: Boolean, val shellMarkerReady: Boolean, val pathsMatch: Boolean, val elapsedMs: Long) {
    private fun blocked(s: String) = s == "DENIED" || s == "NOT_FOUND"
    val passed get() = shellUid != runtimeUid && markerReady && shellMarkerReady && pathsMatch && blocked(runtimeToShell) && blocked(shellToRuntime)
}
private fun tryOpenMarker(path: String): String = try {
    val fd = Os.open(path, OsConstants.O_RDONLY or OsConstants.O_NOFOLLOW or OsConstants.O_CLOEXEC, 0)
    Os.close(fd); "OPENED"
} catch (e: ErrnoException) {
    when(e.errno) {
        OsConstants.EACCES, OsConstants.EPERM -> "DENIED"
        OsConstants.ENOENT -> "NOT_FOUND"
        else -> "ERROR"
    }
} catch (_: Exception) { "ERROR" }

private suspend fun runProbe(ctx: Context): ProbeResult = withContext(Dispatchers.Main) {
    val started = SystemClock.elapsedRealtime()
    val peer = ctx.packageManager.getApplicationInfo(RUNTIME, 0)
    check(peer.uid != Process.myUid()) { "UID not distinct" }
    check(ctx.packageManager.checkSignatures(ctx.packageName, RUNTIME) == PackageManager.SIGNATURE_MATCH) { "Signing mismatch" }
    val marker = File(ctx.filesDir, MARKER)
    val ready = CompletableDeferred<IBinder>()
    val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) { ready.complete(binder) }
        override fun onServiceDisconnected(name: ComponentName) { ready.completeExceptionally(IllegalStateException("Disconnected")) }
        override fun onNullBinding(name: ComponentName) { ready.completeExceptionally(IllegalStateException("Null binding")) }
        override fun onBindingDied(name: ComponentName) { ready.completeExceptionally(IllegalStateException("Binding died")) }
    }
    var bound = false
    try {
        withContext(Dispatchers.IO) { ctx.openFileOutput(MARKER, Context.MODE_PRIVATE).use { it.write("NEXUS SHELL TEST MARKER".toByteArray()) } }
        val intent = Intent("com.nexus.runtime.PROBE_V1").setComponent(ComponentName(RUNTIME, "$RUNTIME.ProbeService"))
        bound = ctx.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        check(bound) { "Bind failed" }
        val binder = withTimeout(5000) { ready.await() }
        withContext(Dispatchers.IO) {
            val ownBefore = tryOpenMarker(marker.absolutePath)
            val response = IRuntimeProbe.Stub.asInterface(binder).probe()
            check(response.getInt("protocol") == 2 && response.getString("package") == RUNTIME) { "Protocol mismatch" }
            check(response.getInt("uid") == peer.uid && response.getInt("callerUid") == Process.myUid()) { "UID mismatch" }
            val expectedPeer = File(peer.dataDir, "files/$MARKER").absolutePath
            val pathsMatch = response.getString("runtimePath") == expectedPeer &&
                response.getString("shellPathProbed") == marker.absolutePath
            val reverse = tryOpenMarker(expectedPeer)
            val ownAfter = tryOpenMarker(marker.absolutePath)
            ProbeResult(Process.myUid(), peer.uid, response.getString("runtimeToShell") ?: "ERROR",
                reverse, response.getBoolean("markerReady"), ownBefore == "OPENED" && ownAfter == "OPENED",
                pathsMatch, SystemClock.elapsedRealtime()-started)
        }
    } finally {
        if (bound) ctx.unbindService(connection)
        withContext(NonCancellable + Dispatchers.IO) { marker.delete() }
    }
}

@Composable
internal fun RuntimePanel(arabic: Boolean) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<ProbeResult?>(null) }
    var error by remember { mutableStateOf("") }
    fun tr(ar: String, en: String) = if (arabic) ar else en
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Nexus Runtime", style = MaterialTheme.typography.headlineSmall)
            Text("com.nexus.runtime", style = MaterialTheme.typography.labelMedium)
            Text(tr("طرفية محلية ضمن Runtime منفصل. جلسة واحدة مع سجل أوامر ومفاتيح مساعدة. ليست Termux ولا PTY.", "Local terminal in separate Runtime. One session, history and helper keys. Not Termux or a PTY."))
            Button(enabled = !busy, onClick = {
                busy = true; error = ""; result = null
                scope.launch {
                    try { result = runProbe(context) }
                    catch (e: CancellationException) { if (e is TimeoutCancellationException) error = tr("انتهت مهلة الاتصال", "Binding timed out") else throw e }
                    catch (e: PackageManager.NameNotFoundException) { error = tr("ثبت Nexus Runtime أولاً", "Install Nexus Runtime first") }
                    catch (e: Exception) { error = e.message ?: e.javaClass.simpleName }
                    finally { busy = false }
                }
            }) { Text(tr("اختبار Runtime", "Test Runtime")) }
            OutlinedButton(enabled = !busy, onClick = {
                try { context.startActivity(Intent().setComponent(ComponentName(RUNTIME, "$RUNTIME.RuntimeActivity")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                catch (_: Exception) { error = tr("ثبت Nexus Runtime أولاً", "Install Nexus Runtime first") }
            }) { Text(tr("فتح Runtime والطرفية", "Open Runtime and terminal")) }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
            result?.let { r ->
                Text("Shell UID: " + r.shellUid)
                Text("Runtime UID: " + r.runtimeUid)
                Text("Runtime → Shell: " + r.runtimeToShell)
                Text("Shell → Runtime: " + r.shellToRuntime)
                Text("Runtime marker: " + r.markerReady)
                Text("Shell marker: " + r.shellMarkerReady)
                Text("Paths match: " + r.pathsMatch)
                if (r.passed && (r.runtimeToShell == "NOT_FOUND" || r.shellToRuntime == "NOT_FOUND")) {
                    Text(tr("الملفات موجودة لدى مالكيها ومخفية عن التطبيق الآخر.", "Markers exist for their owners but are hidden from the peer."), style = MaterialTheme.typography.bodySmall)
                }
                Text("IPC: " + r.elapsedMs + " ms")
                Text(if (r.passed) tr("نجح اختبار العزل المحدد", "Scoped isolation probe passed")
                    else tr("لم يثبت العزل في هذا الاختبار", "Isolation not demonstrated by this probe"),
                    color = if (r.passed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
            }
        }
    }
}
