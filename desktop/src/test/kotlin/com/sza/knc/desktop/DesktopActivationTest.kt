package com.sza.knc.desktop

import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.WinNT
import com.sun.jna.ptr.IntByReference
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopActivationTest {
    @Test
    fun focusMessageRoundTripsAndIgnoresUnknownFields() {
        val line = DesktopActivationProtocol.encodeFocusMessage("C:\\Games\\KnC")
        val parsed = assertNotNull(DesktopActivationProtocol.parseLine(line))
        assertEquals(1, parsed.schemaVersion)
        assertEquals(DesktopActivationProtocol.COMMAND_FOCUS, parsed.command)
        assertEquals("C:\\Games\\KnC", parsed.workingDir)
        assertEquals(DesktopActivationProtocol.ORIGIN_LAUNCHER, parsed.origin)

        val referencePayload = """{"schemaVersion":1,"command":"open","args":["https://example.com"],"workingDir":"C:\\Media","origin":"uri-handler","extraField":42}"""
        val openParsed = assertNotNull(DesktopActivationProtocol.parseLine(referencePayload))
        assertEquals("open", openParsed.command)
        assertEquals(listOf("https://example.com"), openParsed.args)
    }

    @Test
    fun malformedUnknownOversizedAndFutureSchemaPayloadsAreRejected() {
        assertNull(DesktopActivationProtocol.parseLine(""))
        assertNull(DesktopActivationProtocol.parseLine("   \n"))
        assertNull(DesktopActivationProtocol.parseLine("{not-json"))
        assertNull(DesktopActivationProtocol.parseLine("""{"command":"focus"}"""))
        assertNull(DesktopActivationProtocol.parseLine("""{"schemaVersion":null,"command":"focus"}"""))
        assertNull(DesktopActivationProtocol.parseLine("""{"schemaVersion":"1","command":"focus"}"""))
        assertNull(DesktopActivationProtocol.parseLine("""{"schemaVersion":1.0,"command":"focus"}"""))
        assertNull(DesktopActivationProtocol.parseLine("""{"schemaVersion":1.5,"command":"focus"}"""))
        assertNull(DesktopActivationProtocol.parseLine("""{"schemaVersion":1e0,"command":"focus"}"""))
        assertNull(DesktopActivationProtocol.parseLine("""{"schemaVersion":4294967297,"command":"focus"}"""))
        assertNull(DesktopActivationProtocol.parseLine("""{"schemaVersion":-4294967295,"command":"focus"}"""))
        assertNull(DesktopActivationProtocol.parseLine("""{"schemaVersion":999999999999999999999999,"command":"focus"}"""))
        assertNull(DesktopActivationProtocol.parseLine("""{"schemaVersion":0,"command":"focus"}"""))
        assertNull(DesktopActivationProtocol.parseLine("""{"schemaVersion":-1,"command":"focus"}"""))
        assertNull(DesktopActivationProtocol.parseLine("""{"schemaVersion":2,"command":"focus"}"""))
        assertNull(DesktopActivationProtocol.parseLine("""{"schemaVersion":1,"command":"delete-everything"}"""))
        assertNull(DesktopActivationProtocol.parseLine("""{"schemaVersion":1,"command":"focus","args":[123]}"""))
        val oversized = """{"schemaVersion":1,"command":"focus","workingDir":"${"x".repeat(DesktopActivationProtocol.MAX_PAYLOAD_BYTES)}"}"""
        assertNull(DesktopActivationProtocol.parseLine(oversized))
    }

    @Test
    fun pipeNameFollowsPerUserPerSessionShape() {
        val name = DesktopActivationProtocol.pipeNameFor("S-1-5-21-12345", 2)
        assertEquals("\\\\.\\pipe\\KnC_Activation_S-1-5-21-12345_2", name)
    }

    @Test
    fun singleInstanceForwardsFocusAndIsolatesMalformedPipePayloadsOnWindows() {
        val isWin = System.getProperty("os.name").orEmpty().lowercase(Locale.ROOT).contains("win")
        if (!isWin) return

        val suffix = UUID.randomUUID().toString().replace("-", "").take(12)
        val mutexName = "Local\\KnC.Test.$suffix"
        val pipePrefix = "KnC_Test_$suffix"
        val primary = assertIs<DesktopSingleInstance.AcquireResult.Primary>(
            DesktopSingleInstance.acquireOrForward(mutexName = mutexName, pipePrefix = pipePrefix),
        )
        try {
            val activated = CountDownLatch(1)
            primary.handle.setActivationHandler { activated.countDown() }

            // Send zero-byte connection + malformed line to verify listener isolation before valid launch.
            sendRawToPipe(primary.handle.pipeName, ByteArray(0))
            sendRawToPipe(primary.handle.pipeName, "{bad-json\n".toByteArray(StandardCharsets.UTF_8))

            val secondary = DesktopSingleInstance.acquireOrForward(mutexName = mutexName, pipePrefix = pipePrefix)
            assertIs<DesktopSingleInstance.AcquireResult.ForwardedToPrimary>(secondary)
            assertTrue(activated.await(3, TimeUnit.SECONDS), "Primary instance must receive focus activation after malformed payloads")
        } finally {
            primary.handle.close()
        }
    }

    private fun sendRawToPipe(pipeName: String, bytes: ByteArray) {
        assertTrue(Kernel32.INSTANCE.WaitNamedPipe(pipeName, 1000))
        val hPipe = Kernel32.INSTANCE.CreateFile(
            pipeName,
            WinNT.GENERIC_WRITE,
            0,
            null,
            WinNT.OPEN_EXISTING,
            0,
            null,
        )
        assertNotNull(hPipe)
        try {
            if (bytes.isNotEmpty()) {
                val written = IntByReference()
                Kernel32.INSTANCE.WriteFile(hPipe, bytes, bytes.size, written, null)
                Kernel32.INSTANCE.FlushFileBuffers(hPipe)
            }
        } finally {
            Kernel32.INSTANCE.CloseHandle(hPipe)
        }
    }
}
