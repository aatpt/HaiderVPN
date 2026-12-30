package com.haider.vpn.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object VpnLogStore {
    private const val MAX_LINES = 220
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)
    private val lock = Any()
    private val buffer = ArrayDeque<String>(MAX_LINES)

    private val _logs = MutableStateFlow<List<String>>(emptyList())
    val logs: StateFlow<List<String>> = _logs

    fun add(tag: String, msg: String) {
        val clean = msg.trim()
        if (clean.isEmpty()) return
        val ts = synchronized(lock) { fmt.format(Date()) }
        val line = "[$ts][$tag] $clean"
        synchronized(lock) {
            if (buffer.size >= MAX_LINES) buffer.removeFirst()
            buffer.addLast(line)
            _logs.value = buffer.toList()
        }
    }

    fun clear() {
        synchronized(lock) {
            buffer.clear()
            _logs.value = emptyList()
        }
    }

    fun dumpText(): String = synchronized(lock) { buffer.joinToString("\n") }

    fun lastErrors(limit: Int = 4): String = synchronized(lock) {
        buffer.takeLast(limit).joinToString(" | ")
    }
}
