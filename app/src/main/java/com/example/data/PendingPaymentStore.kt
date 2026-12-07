package com.example.data

import com.example.model.PaymentMode
import com.example.model.PaymentSubmissionState
import com.example.model.PendingPaymentIntent
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

interface PendingPaymentStore {
    suspend fun loadForTeacher(teacherUid: String): List<PendingPaymentIntent>
    suspend fun upsertIntent(intent: PendingPaymentIntent)
    suspend fun removeIntent(teacherUid: String, requestId: String)
    suspend fun clearForTeacher(teacherUid: String)
    suspend fun clearAll()
}

class InMemoryPendingPaymentStore : PendingPaymentStore {
    private val mutex = Mutex()
    private val intentsByTeacher = linkedMapOf<String, MutableMap<String, PendingPaymentIntent>>()

    override suspend fun loadForTeacher(teacherUid: String): List<PendingPaymentIntent> = mutex.withLock {
        intentsByTeacher[teacherUid]?.values?.sortedByDescending { it.createdAtEpochMs }.orEmpty()
    }

    override suspend fun upsertIntent(intent: PendingPaymentIntent) {
        mutex.withLock {
            val map = intentsByTeacher.getOrPut(intent.teacherUid) { linkedMapOf() }
            map[intent.requestId] = intent
        }
    }

    override suspend fun removeIntent(teacherUid: String, requestId: String) {
        mutex.withLock {
            intentsByTeacher[teacherUid]?.remove(requestId)
        }
    }

    override suspend fun clearForTeacher(teacherUid: String) {
        mutex.withLock {
            intentsByTeacher.remove(teacherUid)
        }
    }

    override suspend fun clearAll() {
        mutex.withLock {
            intentsByTeacher.clear()
        }
    }
}

/**
 * Pure-Kotlin file-backed store for pending payment intents, scoped strictly by teacherUid.
 * Survives process death / app restart for the same signed-in teacher and is cleared on sign-out.
 */
class FilePendingPaymentStore(
    baseDir: File,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : PendingPaymentStore {

    private val storageDir = File(baseDir, "pending_payment_intents")
    private val mutex = Mutex()

    override suspend fun loadForTeacher(teacherUid: String): List<PendingPaymentIntent> {
        if (teacherUid.isBlank()) return emptyList()
        return mutex.withLock {
            withContext(ioDispatcher) {
                readTeacherFile(teacherUid)
                    .filter { it.teacherUid == teacherUid }
                    .sortedByDescending { it.createdAtEpochMs }
            }
        }
    }

    override suspend fun upsertIntent(intent: PendingPaymentIntent) {
        if (intent.teacherUid.isBlank() || intent.requestId.isBlank()) return
        mutex.withLock {
            withContext(ioDispatcher) {
                val list = readTeacherFile(intent.teacherUid)
                    .filter { it.teacherUid == intent.teacherUid }
                    .associateBy { it.requestId }
                    .toMutableMap()
                list[intent.requestId] = intent
                writeTeacherFile(intent.teacherUid, list.values.toList())
            }
        }
    }

    override suspend fun removeIntent(teacherUid: String, requestId: String) {
        if (teacherUid.isBlank() || requestId.isBlank()) return
        mutex.withLock {
            withContext(ioDispatcher) {
                val remaining = readTeacherFile(teacherUid)
                    .filter { it.teacherUid == teacherUid && it.requestId != requestId }
                if (remaining.isEmpty()) {
                    teacherFile(teacherUid).delete()
                } else {
                    writeTeacherFile(teacherUid, remaining)
                }
            }
        }
    }

    override suspend fun clearForTeacher(teacherUid: String) {
        if (teacherUid.isBlank()) return
        mutex.withLock {
            withContext(ioDispatcher) {
                val file = teacherFile(teacherUid)
                if (file.exists()) {
                    file.delete()
                }
                val tmpFile = File(storageDir, "${file.name}.tmp")
                if (tmpFile.exists()) {
                    tmpFile.delete()
                }
            }
        }
    }

    override suspend fun clearAll() {
        mutex.withLock {
            withContext(ioDispatcher) {
                if (storageDir.exists()) {
                    storageDir.listFiles()?.forEach { it.delete() }
                }
            }
        }
    }

    private fun teacherFile(teacherUid: String): File {
        val hexUid = teacherUid.toByteArray(Charsets.UTF_8).joinToString("") { byte ->
            val v = byte.toInt() and 0xFF
            v.toString(16).padStart(2, '0')
        }
        return File(storageDir, "intents_$hexUid.tsv")
    }

    private fun readTeacherFile(teacherUid: String): List<PendingPaymentIntent> {
        val file = teacherFile(teacherUid)
        if (!file.exists()) return emptyList()
        return try {
            file.readLines(Charsets.UTF_8).mapNotNull { line ->
                if (line.isBlank()) null else decodeLine(line)
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun writeTeacherFile(teacherUid: String, intents: List<PendingPaymentIntent>) {
        if (!storageDir.exists()) {
            storageDir.mkdirs()
        }
        val target = teacherFile(teacherUid)
        val tmp = File(storageDir, "${target.name}.tmp")
        val content = intents.joinToString("\n") { encodeLine(it) }
        tmp.writeText(content, Charsets.UTF_8)
        if (!tmp.renameTo(target)) {
            target.writeText(content, Charsets.UTF_8)
            tmp.delete()
        }
    }

    private fun encodeLine(intent: PendingPaymentIntent): String {
        val fields = listOf(
            escape(intent.teacherUid),
            escape(intent.requestId),
            escape(intent.studentId),
            escape(intent.studentNameSnapshot),
            escape(intent.studentRollSnapshot),
            escape(intent.billingMonth),
            intent.amount.toString(),
            escape(intent.paymentDate),
            intent.mode.name,
            escape(intent.note),
            intent.submissionState.name,
            escape(intent.statusMessage),
            escape(intent.conflictDetails),
            intent.createdAtEpochMs.toString()
        )
        return fields.joinToString("\t")
    }

    private fun decodeLine(line: String): PendingPaymentIntent? {
        val parts = line.split("\t")
        if (parts.size < 14) return null
        val amount = parts[6].toLongOrNull() ?: return null
        val createdAt = parts[13].toLongOrNull() ?: 0L
        val state = PaymentSubmissionState.entries.firstOrNull { it.name == parts[10] }
            ?: PaymentSubmissionState.UNCERTAIN_NEEDS_CONFIRMATION
        return PendingPaymentIntent(
            teacherUid = unescape(parts[0]),
            requestId = unescape(parts[1]),
            studentId = unescape(parts[2]),
            studentNameSnapshot = unescape(parts[3]),
            studentRollSnapshot = unescape(parts[4]),
            billingMonth = unescape(parts[5]),
            amount = amount,
            paymentDate = unescape(parts[7]),
            mode = PaymentMode.fromRaw(parts[8]),
            note = unescape(parts[9]),
            submissionState = state,
            statusMessage = unescape(parts[11]),
            conflictDetails = unescape(parts[12]),
            createdAtEpochMs = createdAt
        )
    }

    private fun escape(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            when (ch) {
                '\\' -> sb.append("\\\\")
                '\t' -> sb.append("\\t")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun unescape(raw: String): String {
        val sb = StringBuilder(raw.length)
        var i = 0
        while (i < raw.length) {
            val ch = raw[i]
            if (ch == '\\' && i + 1 < raw.length) {
                when (raw[i + 1]) {
                    '\\' -> sb.append('\\')
                    't' -> sb.append('\t')
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    else -> sb.append(raw[i + 1])
                }
                i += 2
            } else {
                sb.append(ch)
                i++
            }
        }
        return sb.toString()
    }
}
