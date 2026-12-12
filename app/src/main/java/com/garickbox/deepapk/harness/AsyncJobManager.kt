package com.garickbox.deepapk.harness

import android.content.Context
import com.garickbox.deepapk.TermuxBridge
import com.garickbox.deepapk.TermuxJobHandle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

data class AsyncJobRecord(
    val id: String,
    val cmd: String,
    val status: String, // RUNNING | DONE | FAILED | CANCELLED
    val exitCode: Int? = null,
    val elapsedSec: Int = 0,
    val tailOutput: String = "",
    val startedAt: Long = System.currentTimeMillis()
)

object AsyncJobManager {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val seq = AtomicInteger(0)
    private val jobs = ConcurrentHashMap<String, AsyncJobRecord>()
    private val handles = ConcurrentHashMap<String, TermuxJobHandle>()
    private val pendingNotices = mutableListOf<String>()

    private val _jobsFlow = MutableStateFlow<List<AsyncJobRecord>>(emptyList())
    val jobsFlow: StateFlow<List<AsyncJobRecord>> = _jobsFlow

    private fun publish() {
        _jobsFlow.value = jobs.values.sortedByDescending { it.startedAt }
    }

    fun start(ctx: Context, cmd: String): AsyncJobRecord {
        val id = "j${seq.incrementAndGet()}"
        val cleanCmd = cmd.trim()
        val rec = AsyncJobRecord(id = id, cmd = cleanCmd, status = "RUNNING")
        jobs[id] = rec
        val handle = TermuxJobHandle()
        handles[id] = handle
        publish()

        val appCtx = ctx.applicationContext
        scope.launch {
            TermuxBridge.runScriptAndWatch(
                ctx = appCtx,
                scriptText = cleanCmd,
                interpreter = "bash",
                stallTimeoutSec = 180,
                totalTimeoutSec = 900,
                jobHandle = handle,
                onLogTail = { tail ->
                    jobs[id]?.let { cur ->
                        if (cur.status == "RUNNING") {
                            jobs[id] = cur.copy(tailOutput = tail.takeLast(8000))
                            publish()
                        }
                    }
                },
                onTick = { el, _ ->
                    jobs[id]?.let { cur ->
                        if (cur.status == "RUNNING") {
                            jobs[id] = cur.copy(elapsedSec = el)
                            publish()
                        }
                    }
                },
                onDone = { code, body, dur ->
                    handles.remove(id)
                    val st = when {
                        handle.cancelled || code == -4 -> "CANCELLED"
                        code == 0 -> "DONE"
                        else -> "FAILED"
                    }
                    val tail = body.takeLast(8000)
                    jobs[id] = (jobs[id] ?: rec).copy(
                        status = st,
                        exitCode = code,
                        elapsedSec = dur,
                        tailOutput = tail
                    )
                    synchronized(pendingNotices) {
                        pendingNotices.add("• [$id] $st (exit=$code, ${dur}с): ${cleanCmd.take(60)}")
                        if (pendingNotices.size > 10) pendingNotices.removeAt(0)
                    }
                    publish()
                }
            )
        }
        return rec
    }

    fun list(): List<AsyncJobRecord> = jobs.values.sortedByDescending { it.startedAt }

    fun get(id: String): AsyncJobRecord? = jobs[id.trim()]

    fun kill(ctx: Context, id: String): Boolean {
        val cleanId = id.trim()
        val handle = handles[cleanId] ?: return false
        handle.requestCancel(ctx.applicationContext)
        jobs[cleanId]?.let { cur ->
            jobs[cleanId] = cur.copy(status = "CANCELLED", exitCode = -4)
            publish()
        }
        return true
    }

    fun drainCompletionNotices(): String = synchronized(pendingNotices) {
        if (pendingNotices.isEmpty()) return@synchronized ""
        val txt = pendingNotices.joinToString("\n")
        pendingNotices.clear()
        txt
    }
}
