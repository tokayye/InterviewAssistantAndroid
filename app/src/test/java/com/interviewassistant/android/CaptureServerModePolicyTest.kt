package com.interviewassistant.android

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Offline guard for the P0-2 capture-server audio-mode state machine. The server runs as a
 * shell-UID dex process, so this test pins the ordering and safety invariants in its source while
 * CaptureServerAssetTest pins the compiled asset contents and digests.
 */
class CaptureServerModePolicyTest {
    private val sourceText: String by lazy { serverSource() }

    @Test
    fun modeMonitorPollsGetModeEvery200MsAndNeverChangesAudioMode() {
        assertTrue(sourceText.contains("MODE_POLL_MS = 200"))
        val monitor = methodBody("private void modeMonitorLoop()")
        assertTrue(monitor.contains("readAudioMode()"))
        assertTrue(monitor.contains("evaluateAudioMode(mode)"))
        assertTrue(monitor.contains("sleepInterruptible(MODE_POLL_MS)"))
        val readMode = methodBody("private int readAudioMode()")
        assertTrue(readMode.contains("manager.getMode()"))

        for (forbidden in listOf(
            "setMode",
            "requestAudioFocus",
            "setSpeakerphoneOn",
            "setCommunicationDevice",
            "startBluetoothSco",
            "setBluetoothScoOn",
            "AudioSource.MIC",
        )) {
            assertFalse("Forbidden capture-server API: $forbidden", sourceText.contains(forbidden))
        }
    }

    @Test
    fun cellularEntryReleasesDualMixAndPlaybackBeforeEnablingCellularRecord() {
        val eval = methodBody("private void evaluateAudioMode(int mode)")
        val cellStart = eval.indexOf("if (CAPTURE_MODE_CELLULAR.equals(target))")
        val ringStart = eval.indexOf("if (CAPTURE_MODE_RINGTONE.equals(target))")
        assertTrue(cellStart >= 0)
        assertTrue(ringStart > cellStart)
        val cell = eval.substring(cellStart, ringStart)

        val deactivate = cell.indexOf("deactivateDualMix(\"cellular_call\")")
        val release = cell.indexOf("releaseCellular(\"cellular_call_preempt\")")
        val activate = cell.indexOf("activateCellular(\"cellular_call\")")
        assertTrue("cellular branch must deactivate dual mix first", deactivate >= 0)
        assertTrue("cellular branch must release previous cellular record", release > deactivate)
        assertTrue("cellular record must start only after dual mix is gone", activate > release)
        assertFalse(Regex("(?<!de)activateDualMix\\(").containsMatchIn(cell))

        val deactivateMix = methodBody("private void deactivateDualMix(String reason)")
        val releaseTrack = deactivateMix.indexOf("releasePlaybackTrack(track)")
        val unregisterP1 = deactivateMix.indexOf("unregisterPolicySafe(p1")
        val unregisterP2 = deactivateMix.indexOf("unregisterPolicySafe(p2")
        assertTrue("dual-mix teardown must stop and release the soft-passthrough AudioTrack", releaseTrack >= 0)
        assertTrue("dual-mix teardown must unregister mix1 policy", unregisterP1 > releaseTrack)
        assertTrue("dual-mix teardown must unregister mix2 policy", unregisterP2 > unregisterP1)
    }

    @Test
    fun ringtoneYieldsImmediatelyAndDebouncesBeforeReactivatingVoip() {
        val eval = methodBody("private void evaluateAudioMode(int mode)")
        val ringStart = eval.indexOf("if (CAPTURE_MODE_RINGTONE.equals(target))")
        val voipStart = eval.indexOf("if (CAPTURE_MODE_VOIP.equals(current))")
        assertTrue(ringStart >= 0)
        assertTrue(voipStart > ringStart)
        val ring = eval.substring(ringStart, voipStart)
        assertTrue(ring.contains("deactivateDualMix(\"ringtone_yield\")"))
        assertTrue(ring.contains("releaseCellular(\"ringtone_yield\")"))
        assertTrue(ring.contains("RINGTONE_YIELD audioMode="))
        assertFalse(Regex("(?<!de)activateDualMix\\(").containsMatchIn(ring))
        assertFalse(ring.contains("activateCellular("))

        val debounceConst = Regex("MODE_A_DEBOUNCE_MS\\s*=\\s*(\\d+)L?").find(sourceText)!!.groupValues[1].toLong()
        assertTrue("debounce must be 800..1000ms, got $debounceConst", debounceConst in 800L..1000L)

        val leaveCallStart = eval.indexOf("if (CAPTURE_MODE_CELLULAR.equals(current) || CAPTURE_MODE_RINGTONE.equals(current))")
        val debounceStart = eval.indexOf("if (CAPTURE_MODE_DEBOUNCE.equals(current))")
        assertTrue(leaveCallStart >= 0)
        assertTrue(debounceStart > leaveCallStart)
        val leaveCall = eval.substring(leaveCallStart, debounceStart)
        val releaseCellular = leaveCall.indexOf("releaseCellular(\"return_to_voip\")")
        val enterDebounce = leaveCall.indexOf("transitionTo(CAPTURE_MODE_DEBOUNCE")
        val markSince = leaveCall.indexOf("modeADebounceSinceMs = System.currentTimeMillis()")
        assertTrue("leaving a call must release the cellular record first", releaseCellular >= 0)
        assertTrue(enterDebounce > releaseCellular)
        assertTrue(markSince > enterDebounce)

        val debounce = eval.substring(debounceStart)
        val waitCheck = debounce.indexOf("MODE_A_DEBOUNCE_MS")
        val reactivate = debounce.indexOf("transitionTo(CAPTURE_MODE_VOIP")
        val activateDualMix = debounce.indexOf("activateDualMix(")
        assertTrue(waitCheck >= 0)
        assertTrue(reactivate > waitCheck)
        assertTrue(activateDualMix > reactivate)
    }

    @Test
    fun cellularCaptureFallsBackToVoiceCallAndRebuildsOnDeadObject() {
        assertTrue(sourceText.contains("MediaRecorder.AudioSource.VOICE_DOWNLINK, MediaRecorder.AudioSource.VOICE_CALL"))
        val readLoop = methodBody("private void cellularReadLoop()")
        val deadObject = readLoop.indexOf("read == AudioRecord.ERROR_DEAD_OBJECT")
        assertTrue(deadObject >= 0)
        assertTrue(readLoop.indexOf("rebuildCellularRecord(record, \"ERROR_DEAD_OBJECT\")") > deadObject)
        assertTrue(Regex("MAX_CELLULAR_REBUILDS\\s*=\\s*[1-9]\\d*").containsMatchIn(sourceText))

        val rebuild = methodBody("private boolean rebuildCellularRecord(AudioRecord failedRecord, String reason)")
        val downlink = rebuild.indexOf("VOICE_DOWNLINK")
        val voiceCall = rebuild.indexOf("VOICE_CALL")
        assertTrue(downlink >= 0)
        assertTrue(voiceCall > downlink)
        assertTrue(rebuild.contains("reportCellularUnavailable("))
    }

    @Test
    fun cellularUnavailableIsReportedAndAudioPoliciesStayReleased() {
        val report = methodBody("private void reportCellularUnavailable(String reason)")
        assertTrue(report.contains("CELLULAR_CAPTURE_UNAVAILABLE"))
        assertTrue(report.contains("inputSource = SOURCE_UNAVAILABLE"))
        assertTrue(report.contains("policyReleased="))
        assertTrue(report.contains("audioMode="))
        assertTrue(report.contains("captureMode="))
    }

    @Test
    fun statsAndTransitionsExposeCaptureModeSourceAndAudioMode() {
        val stats = methodBody("private void logStats(String kind, long tSeconds)")
        val finalStats = methodBody("private void logFinalStats(String reason)")
        for (field in listOf("captureMode=", "inputSource=", "modeTransitions=", "audioMode=")) {
            assertTrue("STATS missing $field", stats.contains(field))
            assertTrue("STATS_FINAL missing $field", finalStats.contains(field))
        }
        assertTrue(stats.contains("STATS kind="))
        assertTrue(finalStats.contains("STATS_FINAL reason="))

        val transition = methodBody("private void transitionTo(String next, int mode, String reason)")
        for (field in listOf("MODE_TRANSITION", "captureMode=", "inputSource=", "modeTransitions=", "audioMode=")) {
            assertTrue("MODE_TRANSITION missing $field", transition.contains(field))
        }
    }

    @Test
    fun forwardLoopOnlyEmitsRealChunksWhileCaptureIsActive() {
        val forward = methodBody("private void forwardLoop(OutputStream output)")
        val cellStart = forward.indexOf("} else if (CAPTURE_MODE_CELLULAR.equals(mode) && cellularActive.get())")
        val idleStart = forward.indexOf("} else {")
        assertTrue(cellStart > 0)
        assertTrue(idleStart > cellStart)
        val voip = forward.substring(0, cellStart)
        val cellular = forward.substring(cellStart, idleStart)
        val idle = forward.substring(idleStart)

        assertTrue("active chunks must be gated by a non-null mix1 chunk", voip.contains("if (a != null)"))
        assertTrue(voip.indexOf("outChunk = mixed;") > voip.indexOf("if (a != null)"))
        assertTrue("active chunks must be gated by a non-null cellular chunk", cellular.contains("if (a != null)"))
        assertTrue(cellular.indexOf("outChunk = mixed;") > cellular.indexOf("if (a != null)"))
        assertTrue("empty polls must not emit an extra silence chunk", forward.contains("if (outChunk == null) continue;"))
        assertFalse("must not pad every poll iteration with silence", forward.contains("boolean hasChunk"))
        assertTrue("idle modes keep the socket alive with paced silence", idle.contains("nextSilenceTickMs = System.currentTimeMillis() + 20L"))
        assertTrue(idle.contains("sleepInterruptible(waitMs)"))
    }

    @Test
    fun modeConstantsAndSourcesMatchTheStateMachineContract() {
        assertEquals(200L, Regex("MODE_POLL_MS\\s*=\\s*(\\d+)L?").find(sourceText)!!.groupValues[1].toLong())
        assertTrue(sourceText.contains("CAPTURE_MODE_VOIP = \"VOIP_MEETING\""))
        assertTrue(sourceText.contains("CAPTURE_MODE_RINGTONE = \"RINGTONE_YIELD\""))
        assertTrue(sourceText.contains("CAPTURE_MODE_CELLULAR = \"CELLULAR_CALL\""))
        assertTrue(sourceText.contains("AudioManager.MODE_IN_CALL"))
        assertTrue(sourceText.contains("AudioManager.MODE_RINGTONE"))
        assertTrue(sourceText.contains("AudioRecord.READ_BLOCKING"))
    }

    private fun methodBody(marker: String): String {
        val start = sourceText.indexOf(marker)
        require(start >= 0) { "Marker not found: $marker" }
        val open = sourceText.indexOf('{', start)
        require(open >= 0) { "Method body not found: $marker" }
        var depth = 0
        var index = open
        while (index < sourceText.length) {
            when (sourceText[index]) {
                '{' -> depth += 1
                '}' -> {
                    depth -= 1
                    if (depth == 0) return sourceText.substring(open, index + 1)
                }
            }
            index += 1
        }
        error("Unbalanced method body: $marker")
    }

    private fun serverSource(): String {
        val relative = "tools/capture-server/com/interviewassistant/capture/SoftPassthroughServer.java"
        return listOf(File(relative), File("../$relative"))
            .firstOrNull { it.isFile }
            ?.readText()
            ?: error("SoftPassthroughServer.java not found")
    }
}
