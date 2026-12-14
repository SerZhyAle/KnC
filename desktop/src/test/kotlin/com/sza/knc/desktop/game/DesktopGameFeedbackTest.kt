package com.sza.knc.desktop.game

import com.sza.knc.content.GameCue
import java.io.BufferedInputStream
import javax.sound.sampled.AudioSystem
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DesktopGameFeedbackTest {
    @Test
    fun everyCueIsPackagedAsAShortReadableSound() {
        GameCue.entries.forEach { cue ->
            val resource = assertNotNull(javaClass.classLoader.getResourceAsStream(cue.assetPath), "$cue is missing")
            AudioSystem.getAudioInputStream(BufferedInputStream(resource)).use { audio ->
                val seconds = audio.frameLength / audio.format.frameRate
                assertTrue(seconds > 0f && seconds < 1f, "$cue lasts $seconds s")
            }
        }
    }
}
