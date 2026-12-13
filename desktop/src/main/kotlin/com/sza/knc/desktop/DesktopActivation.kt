package com.sza.knc.desktop

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinBase
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinError
import com.sun.jna.platform.win32.WinNT
import com.sun.jna.platform.win32.WinUser
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary
import com.sun.jna.win32.W32APIOptions
import java.awt.Frame
import java.awt.Window
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.SwingUtilities

/**
 * Pure wire-format codec and strict parser for APP-ACTIVATION 0.16 JSON Lines messages.
 */
object DesktopActivationProtocol {
    const val SCHEMA_VERSION = 1
    const val MAX_PAYLOAD_BYTES = 4096
    const val CONNECT_TIMEOUT_MS = 800
    const val DEFAULT_MUTEX_NAME = "Local\\SZA.KnC.SingleInstance"
    const val DEFAULT_PIPE_PREFIX = "KnC_Activation"
    const val COMMAND_FOCUS = "focus"
    const val COMMAND_OPEN = "open"
    const val ORIGIN_LAUNCHER = "launcher"
    private val ALLOWED_COMMANDS = setOf(COMMAND_FOCUS, COMMAND_OPEN)

    data class ActivationMessage(
        val schemaVersion: Int,
        val command: String,
        val args: List<String>,
        val workingDir: String?,
        val origin: String?,
    )

    fun pipeNameFor(userSid: String, sessionId: Int, prefix: String = DEFAULT_PIPE_PREFIX): String {
        val safePrefix = prefix.replace(Regex("[^A-Za-z0-9_-]"), "_").ifEmpty { DEFAULT_PIPE_PREFIX }
        val safeSid = userSid.replace(Regex("[^A-Za-z0-9-]"), "_").ifEmpty { "user" }
        return "\\\\.\\pipe\\${safePrefix}_${safeSid}_$sessionId"
    }

    fun encodeFocusMessage(workingDir: String?): String {
        val dirJson = workingDir?.let(::jsonString) ?: "null"
        return "{\"schemaVersion\":$SCHEMA_VERSION,\"command\":\"$COMMAND_FOCUS\",\"args\":[],\"workingDir\":$dirJson,\"origin\":\"$ORIGIN_LAUNCHER\"}\n"
    }

    /**
     * Parses a single JSON Lines activation message strictly. Malformed JSON, empty payloads,
     * oversized payloads (>4096 B), unknown commands, or newer schemaVersion return null.
     */
    fun parseLine(rawLine: String): ActivationMessage? {
        val trimmed = rawLine.trimEnd('\r', '\n')
        if (trimmed.isBlank()) return null
        if (trimmed.toByteArray(StandardCharsets.UTF_8).size > MAX_PAYLOAD_BYTES) return null
        val obj = try {
            StrictJsonObjectParser(trimmed).parseObject()
        } catch (_: IllegalArgumentException) {
            return null
        } ?: return null

        val rawSchema = obj["schemaVersion"] as? Long ?: return null
        if (rawSchema != SCHEMA_VERSION.toLong()) return null
        val schema = SCHEMA_VERSION
        val command = obj["command"] as? String ?: return null
        if (command !in ALLOWED_COMMANDS) return null
        val rawArgs = obj["args"]
        val args = when (rawArgs) {
            null -> emptyList()
            is List<*> -> {
                if (rawArgs.any { it !is String }) return null
                rawArgs.map { it as String }
            }
            else -> return null
        }
        val workingDir = when (val wd = obj["workingDir"]) {
            null -> null
            is String -> wd
            else -> return null
        }
        val origin = when (val org = obj["origin"]) {
            null -> null
            is String -> org
            else -> return null
        }
        return ActivationMessage(
            schemaVersion = schema,
            command = command,
            args = args,
            workingDir = workingDir,
            origin = origin,
        )
    }

    private fun jsonString(value: String): String = buildString(value.length + 2) {
        append('"')
        for (ch in value) {
            when (ch) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch.code < 0x20) append("\\u%04x".format(ch.code)) else append(ch)
            }
        }
        append('"')
    }

    private class StrictJsonObjectParser(private val text: String) {
        private var index = 0

        fun parseObject(): Map<String, Any?>? {
            skipWhitespace()
            if (index >= text.length || text[index] != '{') return null
            val obj = parseObjectInternal()
            skipWhitespace()
            if (index != text.length) return null
            return obj
        }

        private fun parseValue(): Any? {
            skipWhitespace()
            if (index >= text.length) throw IllegalArgumentException("Unexpected end")
            return when (text[index]) {
                '{' -> parseObjectInternal()
                '[' -> parseArrayInternal()
                '"' -> parseStringInternal()
                't', 'f' -> parseBooleanInternal()
                'n' -> parseNullInternal()
                '-', in '0'..'9' -> parseNumberInternal()
                else -> throw IllegalArgumentException("Unexpected char")
            }
        }

        private fun parseObjectInternal(): Map<String, Any?> {
            expect('{')
            val map = linkedMapOf<String, Any?>()
            skipWhitespace()
            if (index < text.length && text[index] == '}') {
                index++
                return map
            }
            while (true) {
                skipWhitespace()
                val key = parseStringInternal()
                skipWhitespace()
                expect(':')
                val value = parseValue()
                map[key] = value
                skipWhitespace()
                if (index >= text.length) throw IllegalArgumentException("Unterminated object")
                when (text[index]) {
                    ',' -> index++
                    '}' -> {
                        index++
                        return map
                    }
                    else -> throw IllegalArgumentException("Expected ',' or '}'")
                }
            }
        }

        private fun parseArrayInternal(): List<Any?> {
            expect('[')
            val list = mutableListOf<Any?>()
            skipWhitespace()
            if (index < text.length && text[index] == ']') {
                index++
                return list
            }
            while (true) {
                list += parseValue()
                skipWhitespace()
                if (index >= text.length) throw IllegalArgumentException("Unterminated array")
                when (text[index]) {
                    ',' -> index++
                    ']' -> {
                        index++
                        return list
                    }
                    else -> throw IllegalArgumentException("Expected ',' or ']'")
                }
            }
        }

        private fun parseStringInternal(): String {
            expect('"')
            val sb = StringBuilder()
            while (index < text.length) {
                val ch = text[index++]
                when (ch) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (index >= text.length) throw IllegalArgumentException("Unterminated escape")
                        when (val esc = text[index++]) {
                            '"', '\\', '/' -> sb.append(esc)
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (index + 4 > text.length) throw IllegalArgumentException("Invalid unicode escape")
                                sb.append(text.substring(index, index + 4).toInt(16).toChar())
                                index += 4
                            }
                            else -> throw IllegalArgumentException("Unknown escape")
                        }
                    }
                    else -> sb.append(ch)
                }
            }
            throw IllegalArgumentException("Unterminated string")
        }

        private fun parseBooleanInternal(): Boolean =
            if (text.startsWith("true", index)) {
                index += 4
                true
            } else if (text.startsWith("false", index)) {
                index += 5
                false
            } else {
                throw IllegalArgumentException("Invalid boolean")
            }

        private fun parseNullInternal(): Any? {
            if (text.startsWith("null", index)) {
                index += 4
                return null
            }
            throw IllegalArgumentException("Invalid null")
        }

        private fun parseNumberInternal(): Number {
            val start = index
            if (text[index] == '-') index++
            while (index < text.length && text[index] in '0'..'9') index++
            var isFloat = false
            if (index < text.length && text[index] == '.') {
                isFloat = true
                index++
                while (index < text.length && text[index] in '0'..'9') index++
            }
            if (index < text.length && (text[index] == 'e' || text[index] == 'E')) {
                isFloat = true
                index++
                if (index < text.length && (text[index] == '+' || text[index] == '-')) index++
                while (index < text.length && text[index] in '0'..'9') index++
            }
            val raw = text.substring(start, index)
            if (raw.isEmpty() || raw == "-") throw IllegalArgumentException("Invalid number")
            return try {
                if (isFloat) raw.toDouble() else raw.toLong()
            } catch (_: NumberFormatException) {
                throw IllegalArgumentException("Invalid number")
            }
        }

        private fun skipWhitespace() {
            while (index < text.length && text[index] in charArrayOf(' ', '\t', '\r', '\n')) index++
        }

        private fun expect(ch: Char) {
            if (index >= text.length || text[index] != ch) throw IllegalArgumentException("Expected '$ch'")
            index++
        }
    }
}

/** Primary-instance activation handle owning the session mutex and pipe listener thread. */
class DesktopActivationHandle internal constructor(
    val pipeName: String,
    private val mutexHandle: WinNT.HANDLE,
    private val stopped: AtomicBoolean,
    private val listenerThread: Thread,
    private val pendingActivation: AtomicBoolean,
    private val handlerRef: java.util.concurrent.atomic.AtomicReference<(() -> Unit)?>,
) : AutoCloseable {
    fun setActivationHandler(handler: () -> Unit) {
        handlerRef.set(handler)
        if (pendingActivation.getAndSet(false)) {
            handler()
        }
    }

    override fun close() {
        if (!stopped.compareAndSet(false, true)) return
        DesktopSingleInstance.nudgePipeForShutdown(pipeName)
        try {
            listenerThread.join(1500L)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        try {
            Kernel32.INSTANCE.CloseHandle(mutexHandle)
        } catch (exception: Exception) {
            DesktopLog.warn("Could not close single-instance mutex handle", exception)
        }
    }
}

/**
 * Windows session-local single-instance owner and Named Pipe forwarder (APP-ACTIVATION 0.16).
 * Uses section 10 Way 2 (`AllowSetForegroundWindow`) without `AttachThreadInput` and never
 * opens any network socket.
 */
object DesktopSingleInstance {
    sealed interface AcquireResult {
        data class Primary(val handle: DesktopActivationHandle) : AcquireResult
        data object ForwardedToPrimary : AcquireResult
        data class FallbackToNormal(val reason: String) : AcquireResult
    }

    private interface KnCUser32 : StdCallLibrary {
        fun AllowSetForegroundWindow(dwProcessId: Int): Boolean
        fun BringWindowToTop(hWnd: WinDef.HWND): Boolean
        fun IsIconic(hWnd: WinDef.HWND): Boolean

        companion object {
            val INSTANCE: KnCUser32 = Native.load("user32", KnCUser32::class.java, W32APIOptions.DEFAULT_OPTIONS)
        }
    }

    private interface KnCAdvapi32 : StdCallLibrary {
        fun ConvertStringSecurityDescriptorToSecurityDescriptor(
            StringSecurityDescriptor: String,
            StringSDRevision: Int,
            SecurityDescriptor: PointerByReference,
            SecurityDescriptorSize: IntByReference?,
        ): Boolean

        companion object {
            const val SDDL_REVISION_1 = 1
            val INSTANCE: KnCAdvapi32 = Native.load("advapi32", KnCAdvapi32::class.java, W32APIOptions.DEFAULT_OPTIONS)
        }
    }

    fun acquireOrForward(
        mutexName: String = DesktopActivationProtocol.DEFAULT_MUTEX_NAME,
        pipePrefix: String = DesktopActivationProtocol.DEFAULT_PIPE_PREFIX,
        workingDir: String? = System.getProperty("user.dir"),
    ): AcquireResult {
        if (!isWindowsHost()) return AcquireResult.FallbackToNormal("non-windows")
        return try {
            val userSid = resolveCurrentUserSid()
            val sessionId = resolveCurrentSessionId()
            val pipeName = DesktopActivationProtocol.pipeNameFor(userSid, sessionId, pipePrefix)

            val mutex = Kernel32.INSTANCE.CreateMutex(null, true, mutexName)
            if (mutex == null) {
                val err = Kernel32.INSTANCE.GetLastError()
                DesktopLog.warn("Single-instance mutex creation failed (error=$err); starting normally")
                return AcquireResult.FallbackToNormal("mutex-failed-$err")
            }
            val alreadyExists = Kernel32.INSTANCE.GetLastError() == WinError.ERROR_ALREADY_EXISTS
            if (alreadyExists) {
                Kernel32.INSTANCE.CloseHandle(mutex)
                val forwarded = forwardFocusToPrimary(pipeName, workingDir)
                return if (forwarded) {
                    AcquireResult.ForwardedToPrimary
                } else {
                    AcquireResult.FallbackToNormal("primary-unresponsive")
                }
            }

            val firstPipe = createPipeInstance(pipeName, userSid)
            if (firstPipe == null || firstPipe == WinBase.INVALID_HANDLE_VALUE) {
                val err = Kernel32.INSTANCE.GetLastError()
                DesktopLog.warn("Initial CreateNamedPipe failed (error=$err); closing mutex and starting normally")
                Kernel32.INSTANCE.CloseHandle(mutex)
                return AcquireResult.FallbackToNormal("pipe-failed-$err")
            }

            val stopped = AtomicBoolean(false)
            val pending = AtomicBoolean(false)
            val handlerRef = java.util.concurrent.atomic.AtomicReference<(() -> Unit)?>(null)
            val thread = Thread(
                { runPipeServerLoop(pipeName, userSid, firstPipe, stopped, pending, handlerRef) },
                "knc-desktop-activation",
            ).apply {
                isDaemon = true
                start()
            }
            AcquireResult.Primary(
                DesktopActivationHandle(
                    pipeName = pipeName,
                    mutexHandle = mutex,
                    stopped = stopped,
                    listenerThread = thread,
                    pendingActivation = pending,
                    handlerRef = handlerRef,
                ),
            )
        } catch (throwable: Throwable) {
            DesktopLog.warn("Single-instance activation unavailable; starting normally", throwable)
            AcquireResult.FallbackToNormal("activation-exception")
        }
    }

    /** Restores and focuses [window] on the AWT EDT without AttachThreadInput. */
    fun restoreForegroundWindow(window: Window) {
        if (!isWindowsHost()) {
            SwingUtilities.invokeLater {
                if (window is Frame && (window.extendedState and Frame.ICONIFIED) != 0) {
                    window.extendedState = window.extendedState and Frame.ICONIFIED.inv()
                }
                window.toFront()
                window.requestFocus()
            }
            return
        }
        SwingUtilities.invokeLater {
            try {
                if (window is Frame && (window.extendedState and Frame.ICONIFIED) != 0) {
                    window.extendedState = window.extendedState and Frame.ICONIFIED.inv()
                }
                val ptr = Native.getWindowPointer(window)
                if (ptr != null) {
                    val hwnd = WinDef.HWND(ptr)
                    if (KnCUser32.INSTANCE.IsIconic(hwnd)) {
                        User32.INSTANCE.ShowWindow(hwnd, WinUser.SW_RESTORE)
                    }
                    KnCUser32.INSTANCE.BringWindowToTop(hwnd)
                    User32.INSTANCE.SetForegroundWindow(hwnd)
                }
            } catch (throwable: Throwable) {
                DesktopLog.warn("Foreground restore fallback to AWT toFront", throwable)
            }
            window.toFront()
            window.requestFocus()
        }
    }

    internal fun nudgePipeForShutdown(pipeName: String) {
        try {
            if (Kernel32.INSTANCE.WaitNamedPipe(pipeName, 200)) {
                val h = Kernel32.INSTANCE.CreateFile(
                    pipeName,
                    WinNT.GENERIC_WRITE,
                    0,
                    null,
                    WinNT.OPEN_EXISTING,
                    0,
                    null,
                )
                if (h != null && h != WinBase.INVALID_HANDLE_VALUE) {
                    Kernel32.INSTANCE.CloseHandle(h)
                }
            }
        } catch (_: Throwable) {
            // Best-effort unblock on shutdown.
        }
    }

    private fun forwardFocusToPrimary(pipeName: String, workingDir: String?): Boolean {
        val timeout = DesktopActivationProtocol.CONNECT_TIMEOUT_MS
        if (!Kernel32.INSTANCE.WaitNamedPipe(pipeName, timeout)) {
            val err = Kernel32.INSTANCE.GetLastError()
            DesktopLog.warn("Timed out waiting for primary activation pipe (error=$err)")
            return false
        }
        val hPipe = Kernel32.INSTANCE.CreateFile(
            pipeName,
            WinNT.GENERIC_WRITE,
            0,
            null,
            WinNT.OPEN_EXISTING,
            0,
            null,
        )
        if (hPipe == null || hPipe == WinBase.INVALID_HANDLE_VALUE) {
            val err = Kernel32.INSTANCE.GetLastError()
            DesktopLog.warn("Could not connect to primary activation pipe (error=$err)")
            return false
        }
        return try {
            val serverPid = WinDef.ULONGByReference()
            if (Kernel32.INSTANCE.GetNamedPipeServerProcessId(hPipe, serverPid)) {
                val pid = serverPid.value.toInt()
                if (pid > 0) {
                    KnCUser32.INSTANCE.AllowSetForegroundWindow(pid)
                }
            }
            val payload = DesktopActivationProtocol.encodeFocusMessage(workingDir).toByteArray(StandardCharsets.UTF_8)
            val written = IntByReference()
            val ok = Kernel32.INSTANCE.WriteFile(hPipe, payload, payload.size, written, null)
            Kernel32.INSTANCE.FlushFileBuffers(hPipe)
            ok && written.value == payload.size
        } catch (throwable: Throwable) {
            DesktopLog.warn("Failed to forward activation payload", throwable)
            false
        } finally {
            Kernel32.INSTANCE.CloseHandle(hPipe)
        }
    }

    private fun createPipeInstance(pipeName: String, userSid: String): WinNT.HANDLE? {
        var sdPointer: Pointer? = null
        val secAttrs = tryBuildPerUserSecurityAttributes(userSid)?.also { (_, ptr) ->
            sdPointer = ptr
        }?.first
        return try {
            Kernel32.INSTANCE.CreateNamedPipe(
                pipeName,
                WinBase.PIPE_ACCESS_INBOUND,
                WinBase.PIPE_TYPE_BYTE or WinBase.PIPE_READMODE_BYTE or WinBase.PIPE_WAIT or WinBase.PIPE_REJECT_REMOTE_CLIENTS,
                WinBase.PIPE_UNLIMITED_INSTANCES,
                DesktopActivationProtocol.MAX_PAYLOAD_BYTES,
                DesktopActivationProtocol.MAX_PAYLOAD_BYTES,
                DesktopActivationProtocol.CONNECT_TIMEOUT_MS,
                secAttrs,
            )
        } finally {
            sdPointer?.let { Kernel32.INSTANCE.LocalFree(it) }
        }
    }

    private fun runPipeServerLoop(
        pipeName: String,
        userSid: String,
        initialPipe: WinNT.HANDLE,
        stopped: AtomicBoolean,
        pending: AtomicBoolean,
        handlerRef: java.util.concurrent.atomic.AtomicReference<(() -> Unit)?>,
    ) {
        var currentPipe: WinNT.HANDLE? = initialPipe
        while (!stopped.get()) {
            val hPipe = currentPipe ?: createPipeInstance(pipeName, userSid)
            currentPipe = null

            if (hPipe == null || hPipe == WinBase.INVALID_HANDLE_VALUE) {
                val err = Kernel32.INSTANCE.GetLastError()
                DesktopLog.warn("CreateNamedPipe failed (error=$err)")
                if (stopped.get()) break
                try {
                    Thread.sleep(200L)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                }
                continue
            }

            try {
                val connected = Kernel32.INSTANCE.ConnectNamedPipe(hPipe, null) ||
                    Kernel32.INSTANCE.GetLastError() == WinError.ERROR_PIPE_CONNECTED
                if (stopped.get()) break
                // Prepare the next listening instance before handling/closing so no client meets ERROR_FILE_NOT_FOUND.
                currentPipe = createPipeInstance(pipeName, userSid)
                if (connected) {
                    handlePipeConnection(hPipe, pending, handlerRef)
                }
            } catch (throwable: Throwable) {
                DesktopLog.warn("Isolated activation pipe connection failure", throwable)
            } finally {
                try {
                    Kernel32.INSTANCE.DisconnectNamedPipe(hPipe)
                } catch (throwable: Throwable) {
                    DesktopLog.warn("DisconnectNamedPipe cleanup failed", throwable)
                }
                Kernel32.INSTANCE.CloseHandle(hPipe)
            }
        }
        currentPipe?.let { Kernel32.INSTANCE.CloseHandle(it) }
    }

    private fun handlePipeConnection(
        hPipe: WinNT.HANDLE,
        pending: AtomicBoolean,
        handlerRef: java.util.concurrent.atomic.AtomicReference<(() -> Unit)?>,
    ) {
        val raw = readBoundedPipePayload(hPipe) ?: return
        if (raw.isEmpty()) return
        val firstLine = raw.toString(StandardCharsets.UTF_8).lineSequence().firstOrNull().orEmpty()
        val msg = DesktopActivationProtocol.parseLine(firstLine)
        if (msg == null) {
            DesktopLog.warn("Ignored malformed or unsupported activation payload")
            return
        }
        val handler = handlerRef.get()
        if (handler != null) {
            handler()
        } else {
            pending.set(true)
        }
    }

    private fun readBoundedPipePayload(hPipe: WinNT.HANDLE): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(1024)
        val readRef = IntByReference()
        while (true) {
            val ok = Kernel32.INSTANCE.ReadFile(hPipe, buf, buf.size, readRef, null)
            val count = readRef.value
            if (count > 0) {
                if (out.size() + count > DesktopActivationProtocol.MAX_PAYLOAD_BYTES + 2) {
                    DesktopLog.warn("Ignored oversized activation payload")
                    return null
                }
                out.write(buf, 0, count)
                if (buf.take(count).any { it == '\n'.code.toByte() }) {
                    break
                }
            }
            if (!ok || count == 0) {
                break
            }
        }
        return out.toByteArray()
    }

    private fun tryBuildPerUserSecurityAttributes(userSid: String): Pair<WinBase.SECURITY_ATTRIBUTES, Pointer>? {
        if (!userSid.startsWith("S-1-")) return null
        val sddl = "D:(A;;GA;;;$userSid)"
        val sdRef = PointerByReference()
        val ok = try {
            KnCAdvapi32.INSTANCE.ConvertStringSecurityDescriptorToSecurityDescriptor(
                sddl,
                KnCAdvapi32.SDDL_REVISION_1,
                sdRef,
                null,
            )
        } catch (_: Throwable) {
            false
        }
        if (!ok || sdRef.value == null) return null
        val sa = WinBase.SECURITY_ATTRIBUTES()
        sa.dwLength = WinDef.DWORD(sa.size().toLong())
        sa.lpSecurityDescriptor = sdRef.value
        sa.bInheritHandle = false
        return sa to sdRef.value
    }

    private fun resolveCurrentUserSid(): String = try {
        val account = Advapi32Util.getAccountByName(System.getProperty("user.name"))
        account.sidString
    } catch (_: Throwable) {
        System.getProperty("user.name").orEmpty().ifBlank { "user" }
    }

    private fun resolveCurrentSessionId(): Int {
        val sessionRef = IntByReference(0)
        return try {
            val pid = Kernel32.INSTANCE.GetCurrentProcessId()
            if (Kernel32.INSTANCE.ProcessIdToSessionId(pid, sessionRef)) sessionRef.value else 0
        } catch (_: Throwable) {
            0
        }
    }

    private fun isWindowsHost(): Boolean =
        System.getProperty("os.name").orEmpty().lowercase(Locale.ROOT).contains("win")
}
