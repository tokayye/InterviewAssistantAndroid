package com.interviewassistant.capture;

import android.content.Context;
import android.content.ContextWrapper;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaRecorder;
import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.os.Looper;
import android.os.Process;

import java.io.OutputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Shell-uid (2000) capture server with mode-aware capture sources and in-process soft passthrough.
 *
 * VOIP_MEETING (AudioManager mode is neither MODE_IN_CALL nor MODE_RINGTONE):
 *   Mix 1 matches only USAGE_VOICE_COMMUNICATION, excluding this server uid, pure
 *   ROUTE_FLAG_LOOP_BACK; captured call audio is played back in-process through a low-latency
 *   AudioTrack (USAGE_VOICE_COMMUNICATION + CONTENT_TYPE_SPEECH).
 *   Mix 2 matches non-voice playback usages with ROUTE_FLAG_LOOP_BACK_RENDER so ordinary media
 *   stays audible and is captured.
 * RINGTONE_YIELD (MODE_RINGTONE):
 *   Dual-mix policies and the soft-passthrough AudioTrack are released immediately.
 * CELLULAR_CALL (MODE_IN_CALL):
 *   Dual-mix policies and the AudioTrack are released first, then a single AudioRecord using
 *   VOICE_DOWNLINK (fallback VOICE_CALL) captures the cellular downlink into the same 48 kHz
 *   stereo PCM socket pipeline. A dead record is rebuilt safely (bounded), and a total HAL
 *   failure is logged as unavailable without touching call routing.
 * Leaving RINGTONE/CELLULAR releases the cellular record immediately and re-activates dual-mix
 * capture after a short debounce (900 ms).
 *
 * The server only reads AudioManager.getMode(); it never changes audio mode, focus, routing,
 * speakerphone, Bluetooth SCO or the microphone.
 *
 * Fail-safe: if the active capture path or socket forwarding stalls beyond the watchdog window,
 * or the playback AudioTrack cannot be rebuilt within the bounded retry budget, the server
 * releases tracks/records, unregisters policies and exits so AudioService binderDied cleanup
 * restores the original system route.
 */
public final class SoftPassthroughServer {
    private static final int SAMPLE_RATE = 48000;
    private static final int CHANNELS = 2;
    private static final int BYTES_PER_FRAME = CHANNELS * 2;
    private static final int CHUNK_BYTES = SAMPLE_RATE * BYTES_PER_FRAME / 50; // 20 ms = 3840 bytes
    private static final int QUEUE_CAPACITY = 16;
    private static final long WATCHDOG_STALL_MS = 300;
    private static final long STARTUP_GRACE_MS = 1500;
    private static final long ROUTE_SETTLE_MS = 1200;
    private static final long REBUILD_GRACE_MS = 1500;
    private static final long MODE_POLL_MS = 200;
    private static final long MODE_A_DEBOUNCE_MS = 900;
    private static final int MAX_TRACK_REBUILDS = 5;
    private static final int MAX_CELLULAR_REBUILDS = 5;
    private static final long STATS_FIRST_DELAY_MS = 500;
    private static final long STATS_INTERVAL_MS = 1000;
    private static final int USAGE_VOICE_COMMUNICATION = AudioAttributes.USAGE_VOICE_COMMUNICATION;
    private static final int[] NON_VOICE_USAGES = {4, 11, 12, 13, 16, 14, 1, 5, 10, 6, 0, 3};

    private static final String CAPTURE_MODE_INIT = "INIT";
    private static final String CAPTURE_MODE_VOIP = "VOIP_MEETING";
    private static final String CAPTURE_MODE_RINGTONE = "RINGTONE_YIELD";
    private static final String CAPTURE_MODE_CELLULAR = "CELLULAR_CALL";
    private static final String CAPTURE_MODE_DEBOUNCE = "VOIP_DEBOUNCE";
    private static final String SOURCE_DUAL_MIX = "MIX1_MIX2";
    private static final String SOURCE_NONE = "NONE";
    private static final String SOURCE_UNAVAILABLE = "UNAVAILABLE";

    private final AtomicBoolean running = new AtomicBoolean(true);
    private final AtomicBoolean shutdownStarted = new AtomicBoolean(false);
    private final AtomicLong lastMix1ReadMs = new AtomicLong();
    private final AtomicLong lastMix2ReadMs = new AtomicLong();
    private final AtomicLong lastPlaybackWriteMs = new AtomicLong();
    private final AtomicLong lastForwardWriteMs = new AtomicLong();
    private final AtomicLong mix1Dropped = new AtomicLong();
    private final AtomicLong mix2Dropped = new AtomicLong();
    private final AtomicLong playDropped = new AtomicLong();
    private final AtomicLong mix1Frames = new AtomicLong();
    private final AtomicLong mix2Frames = new AtomicLong();
    private final AtomicLong playBytes = new AtomicLong();
    private final AtomicLong socketBytes = new AtomicLong();
    private final AtomicLong mix1Nonzero = new AtomicLong();
    private final AtomicLong mix2Nonzero = new AtomicLong();
    private final AtomicLong mix1Peak = new AtomicLong();
    private final AtomicLong mix2Peak = new AtomicLong();
    private final AtomicLong trackRebuilds = new AtomicLong();
    private final AtomicLong startupGraceUntilMs = new AtomicLong();
    private final AtomicLong playbackGraceUntilMs = new AtomicLong();
    private final AtomicLong dualMixGraceUntilMs = new AtomicLong();
    private final AtomicBoolean rebuildRequested = new AtomicBoolean(false);
    private final AtomicBoolean playbackReady = new AtomicBoolean(false);
    private final Object playbackLock = new Object();
    private volatile String rebuildRequestReason;

    private final AtomicLong modeEpoch = new AtomicLong();
    private final AtomicLong modeTransitions = new AtomicLong();
    private final AtomicLong cellularFrames = new AtomicLong();
    private final AtomicLong cellularNonzero = new AtomicLong();
    private final AtomicLong cellularPeak = new AtomicLong();
    private final AtomicLong cellularDropped = new AtomicLong();
    private final AtomicLong cellularRebuilds = new AtomicLong();
    private final AtomicLong cellularReadMs = new AtomicLong();
    private final AtomicLong cellularGraceUntilMs = new AtomicLong();
    private final AtomicBoolean mix1Active = new AtomicBoolean(false);
    private final AtomicBoolean mix2Active = new AtomicBoolean(false);
    private final AtomicBoolean cellularActive = new AtomicBoolean(false);
    private final AtomicBoolean cellularRebuildRequested = new AtomicBoolean(false);
    private volatile String cellularRebuildReason;
    private final ArrayBlockingQueue<byte[]> cellularForwardQueue = new ArrayBlockingQueue<>(QUEUE_CAPACITY);
    private volatile String captureMode = CAPTURE_MODE_INIT;
    private volatile String inputSource = SOURCE_NONE;
    private volatile int audioMode = -1;
    private volatile long modeADebounceSinceMs;
    private volatile String modeADebounceFrom;
    private volatile boolean modePollFailureLogged;
    private volatile AudioManager audioManager;
    private volatile AudioRecord cellularRecord;
    private volatile int cellularSourceInUse;

    private final Object modeLock = new Object();
    private volatile boolean dualMixActive;
    private volatile Object policy1;
    private volatile Object policy2;
    private volatile AudioRecord record1;
    private volatile AudioRecord record2;

    private final ArrayBlockingQueue<byte[]> mix1ForwardQueue = new ArrayBlockingQueue<>(QUEUE_CAPACITY);
    private final ArrayBlockingQueue<byte[]> mix2ForwardQueue = new ArrayBlockingQueue<>(QUEUE_CAPACITY);
    private final ArrayBlockingQueue<byte[]> playbackQueue = new ArrayBlockingQueue<>(QUEUE_CAPACITY);
    private volatile AudioTrack playbackTrack;
    private volatile LocalServerSocket serverSocket;
    private volatile LocalSocket clientSocket;
    private Context shellContext;
    private volatile String shutdownReason;

    private Object lastMix1Mix;
    private Object lastMix2Mix;

    public static void main(String[] args) {
        Looper.prepareMainLooper();
        SoftPassthroughServer server = new SoftPassthroughServer();
        try {
            server.run(args);
        } catch (Throwable error) {
            log("FATAL " + error.getClass().getName() + ": " + error.getMessage());
            error.printStackTrace(System.out);
            server.failSafe("startup_error");
            server.cleanupAndExit();
        }
    }

    private void run(String[] args) throws Exception {
        String scid = null;
        long testDeadTrackMs = 0;
        for (String arg : args) {
            if (arg.startsWith("scid=")) scid = arg.substring(5);
            if (arg.startsWith("testDeadTrackMs=")) {
                try {
                    long value = Long.parseLong(arg.substring("testDeadTrackMs=".length()));
                    if (value > 0) testDeadTrackMs = value;
                } catch (NumberFormatException ignored) {
                }
            }
        }
        if (scid == null || !scid.matches("[0-9a-f]{8}")) {
            throw new IllegalArgumentException("Missing or invalid scid argument");
        }
        int myUid = Process.myUid();
        if (myUid != 2000) {
            throw new IllegalStateException("Capture server must run as shell uid 2000, got " + myUid);
        }
        log("START uid=" + myUid + " scid=" + scid + " sdk=" + android.os.Build.VERSION.SDK_INT
                + (testDeadTrackMs > 0 ? " testDeadTrackMs=" + testDeadTrackMs : ""));
        shellContext = createShellContext();
        audioManager = (AudioManager) shellContext.getSystemService(Context.AUDIO_SERVICE);

        serverSocket = new LocalServerSocket("scrcpy_" + scid);
        log("LISTENING scrcpy_" + scid);
        LocalSocket accepted = serverSocket.accept();
        clientSocket = accepted;
        log("CLIENT_CONNECTED");

        OutputStream output = accepted.getOutputStream();
        long now = System.currentTimeMillis();
        lastMix1ReadMs.set(now);
        lastMix2ReadMs.set(now);
        lastPlaybackWriteMs.set(now);
        lastForwardWriteMs.set(now);
        cellularReadMs.set(now);
        startupGraceUntilMs.set(now + STARTUP_GRACE_MS);
        dualMixGraceUntilMs.set(now + STARTUP_GRACE_MS);
        playbackGraceUntilMs.set(now + STARTUP_GRACE_MS);
        cellularGraceUntilMs.set(now + STARTUP_GRACE_MS);

        startThread("ia-forward", () -> forwardLoop(output));
        startThread("ia-playback", this::playbackLoop);
        startThread("ia-watchdog", this::watchdogLoop);
        startThread("ia-stats", this::statsLoop);

        int initialMode = readAudioMode();
        audioMode = initialMode;
        if (initialMode == AudioManager.MODE_IN_CALL) {
            transitionTo(CAPTURE_MODE_CELLULAR, initialMode, "startup_cellular");
            activateCellular("startup_cellular");
        } else if (initialMode == AudioManager.MODE_RINGTONE) {
            transitionTo(CAPTURE_MODE_RINGTONE, initialMode, "startup_ringtone");
            log("RINGTONE_YIELD audioMode=" + initialMode + " reason=startup_ringtone");
        } else {
            transitionTo(CAPTURE_MODE_VOIP, initialMode, "startup_voip");
            activateDualMix("startup_voip", true);
        }
        if (!running.get()) {
            cleanupAndExit();
            return;
        }
        log("READY soft_passthrough=true playbackTrackRebuilds=" + trackRebuilds.get()
                + " captureMode=" + captureMode + " inputSource=" + inputSource
                + " audioMode=" + audioMode + " modeTransitions=" + modeTransitions.get());
        startThread("ia-mode-monitor", this::modeMonitorLoop);
        if (testDeadTrackMs > 0) {
            final long injectionDelayMs = testDeadTrackMs;
            startThread("ia-test-dead-track", () -> {
                sleepWhileRunning(injectionDelayMs);
                if (!running.get()) return;
                AudioTrack stale = playbackTrack;
                log("TEST_DEAD_TRACK_INJECTED afterMs=" + injectionDelayMs + " hasTrack=" + (stale != null));
                if (stale != null) {
                    try {
                        stale.release();
                    } catch (Throwable error) {
                        log("TEST_DEAD_TRACK_RELEASE_ERROR " + describeError(error));
                    }
                }
            });
        }
        while (running.get()) {
            Thread.sleep(50);
        }
        cleanupAndExit();
    }

    private void sleepWhileRunning(long millis) {
        long deadline = System.currentTimeMillis() + millis;
        while (running.get()) {
            long remaining = deadline - System.currentTimeMillis();
            if (remaining <= 0) return;
            try {
                Thread.sleep(Math.min(remaining, 50));
            } catch (InterruptedException ignored) {
                return;
            }
        }
    }

    private static void sleepInterruptible(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ignored) {
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Audio mode state machine (poll AudioManager.getMode() only; never change system audio mode)
    // ---------------------------------------------------------------------------------------------

    private int readAudioMode() {
        try {
            AudioManager manager = audioManager;
            if (manager == null) {
                manager = (AudioManager) shellContext.getSystemService(Context.AUDIO_SERVICE);
                audioManager = manager;
            }
            if (manager == null) return AudioManager.MODE_NORMAL;
            return manager.getMode();
        } catch (Throwable error) {
            if (!modePollFailureLogged) {
                modePollFailureLogged = true;
                log("AUDIO_MODE_POLL_FAILED " + describeError(error));
            }
            return AudioManager.MODE_NORMAL;
        }
    }

    private void modeMonitorLoop() {
        while (running.get()) {
            try {
                int mode = readAudioMode();
                audioMode = mode;
                evaluateAudioMode(mode);
            } catch (Throwable error) {
                if (running.get()) log("MODE_MONITOR_ERROR " + describeError(error));
            }
            sleepInterruptible(MODE_POLL_MS);
        }
    }

    private void evaluateAudioMode(int mode) {
        String target = mode == AudioManager.MODE_IN_CALL ? CAPTURE_MODE_CELLULAR
                : mode == AudioManager.MODE_RINGTONE ? CAPTURE_MODE_RINGTONE
                : CAPTURE_MODE_VOIP;
        String current = captureMode;
        if (CAPTURE_MODE_CELLULAR.equals(target)) {
            modeADebounceSinceMs = 0L;
            modeADebounceFrom = null;
            if (CAPTURE_MODE_CELLULAR.equals(current)) return;
            // Mode B ordering: release both dual-mix policies and the soft-passthrough AudioTrack
            // before enabling the single cellular downlink record.
            deactivateDualMix("cellular_call");
            releaseCellular("cellular_call_preempt");
            transitionTo(CAPTURE_MODE_CELLULAR, mode, "cellular_call");
            activateCellular("cellular_call");
            return;
        }
        if (CAPTURE_MODE_RINGTONE.equals(target)) {
            modeADebounceSinceMs = 0L;
            modeADebounceFrom = null;
            if (CAPTURE_MODE_RINGTONE.equals(current)) return;
            deactivateDualMix("ringtone_yield");
            releaseCellular("ringtone_yield");
            transitionTo(CAPTURE_MODE_RINGTONE, mode, "ringtone_yield");
            log("RINGTONE_YIELD audioMode=" + mode + " captureMode=" + captureMode);
            return;
        }
        if (CAPTURE_MODE_VOIP.equals(current)) {
            modeADebounceSinceMs = 0L;
            modeADebounceFrom = null;
            return;
        }
        if (CAPTURE_MODE_INIT.equals(current)) {
            transitionTo(CAPTURE_MODE_VOIP, mode, "voip_start");
            activateDualMix("voip_start", false);
            return;
        }
        if (CAPTURE_MODE_CELLULAR.equals(current) || CAPTURE_MODE_RINGTONE.equals(current)) {
            releaseCellular("return_to_voip");
            transitionTo(CAPTURE_MODE_DEBOUNCE, mode, "voip_debounce");
            modeADebounceSinceMs = System.currentTimeMillis();
            modeADebounceFrom = current;
            log("VOIP_REACTIVATION_DEBOUNCE from=" + current + " delayMs=" + MODE_A_DEBOUNCE_MS
                    + " audioMode=" + mode);
            return;
        }
        if (CAPTURE_MODE_DEBOUNCE.equals(current)) {
            long since = modeADebounceSinceMs;
            if (since <= 0L) {
                modeADebounceSinceMs = System.currentTimeMillis();
                return;
            }
            if (System.currentTimeMillis() - since < MODE_A_DEBOUNCE_MS) return;
            modeADebounceSinceMs = 0L;
            String from = modeADebounceFrom == null ? CAPTURE_MODE_DEBOUNCE : modeADebounceFrom;
            modeADebounceFrom = null;
            transitionTo(CAPTURE_MODE_VOIP, mode, "voip_reactivated_after_debounce");
            log("VOIP_REACTIVATED from=" + from + " debounceMs=" + MODE_A_DEBOUNCE_MS + " audioMode=" + mode);
            activateDualMix("voip_reactivated_after_debounce", false);
        }
    }

    private void transitionTo(String next, int mode, String reason) {
        String previous = captureMode;
        captureMode = next;
        if (!CAPTURE_MODE_VOIP.equals(next)) inputSource = SOURCE_NONE;
        modeEpoch.incrementAndGet();
        long transitions = modeTransitions.incrementAndGet();
        log("MODE_TRANSITION from=" + previous + " to=" + next + " reason=" + reason
                + " audioMode=" + mode + " captureMode=" + captureMode + " inputSource=" + inputSource
                + " modeTransitions=" + transitions);
    }

    // ---------------------------------------------------------------------------------------------
    // Mode A: dual mix + soft passthrough
    // ---------------------------------------------------------------------------------------------

    private boolean activateDualMix(String reason, boolean blockingPlayback) {
        final long epoch = modeEpoch.get();
        synchronized (modeLock) {
            if (dualMixActive) return true;
            if (!CAPTURE_MODE_VOIP.equals(captureMode)) return false;
            Object newPolicy2 = null;
            Object newPolicy1 = null;
            AudioRecord newRecord2 = null;
            AudioRecord newRecord1 = null;
            try {
                // Register and start Mix2 (non-voice) first, then Mix1 (voice). Both AudioRecords
                // must be recording before any playback track exists so the AudioPolicy/AudioFlinger
                // route reconfiguration cannot kill a freshly created low-latency AudioTrack.
                newPolicy2 = registerPolicy("mix2_media", buildMix(false));
                newPolicy1 = registerPolicy("mix1_voice", buildMix(true));
                Object mix2 = lastBuiltMix(false);
                Object mix1 = lastBuiltMix(true);
                newRecord2 = createSink(newPolicy2, mix2, "mix2");
                newRecord1 = createSink(newPolicy1, mix1, "mix1");
                policy2 = newPolicy2;
                policy1 = newPolicy1;
                record2 = newRecord2;
                record1 = newRecord1;
                long now = System.currentTimeMillis();
                lastMix1ReadMs.set(now);
                lastMix2ReadMs.set(now);
                lastPlaybackWriteMs.set(now);
                dualMixGraceUntilMs.set(now + STARTUP_GRACE_MS);
                playbackGraceUntilMs.set(now + ROUTE_SETTLE_MS + STARTUP_GRACE_MS);
                mix1Active.set(true);
                mix2Active.set(true);
                newRecord2.startRecording();
                newRecord1.startRecording();
                if (newRecord1.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING
                        || newRecord2.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                    throw new IllegalStateException("AudioRecord did not enter RECORDING state");
                }
                log("RECORDERS_STARTED mix1State=" + newRecord1.getRecordingState()
                        + " mix2State=" + newRecord2.getRecordingState() + " reason=" + reason);
                dualMixActive = true;
                inputSource = SOURCE_DUAL_MIX;
                final AudioRecord sink1 = newRecord1;
                final AudioRecord sink2 = newRecord2;
                startThread("ia-mix1-read", () -> readLoop(sink1, "mix1", mix1Active));
                startThread("ia-mix2-read", () -> readLoop(sink2, "mix2", mix2Active));
            } catch (Throwable error) {
                log("DUAL_MIX_ACTIVATION_FAILED reason=" + reason + " error=" + describeError(error));
                dualMixActive = false;
                mix1Active.set(false);
                mix2Active.set(false);
                AudioRecord r1 = record1;
                AudioRecord r2 = record2;
                record1 = null;
                record2 = null;
                stopReleaseRecord(r1);
                stopReleaseRecord(r2);
                Object p1 = policy1;
                Object p2 = policy2;
                policy1 = null;
                policy2 = null;
                unregisterPolicySafe(p1, "mix1_voice");
                unregisterPolicySafe(p2, "mix2_media");
                inputSource = SOURCE_NONE;
                failSafe("dual_mix_activation_failed_" + reason);
                return false;
            }
        }
        if (blockingPlayback) {
            return completePlaybackActivation(epoch, reason);
        }
        startThread("ia-playback-activate", () -> completePlaybackActivation(epoch, reason));
        return true;
    }

    private boolean completePlaybackActivation(long epoch, String reason) {
        log("ROUTE_SETTLE_BEGIN ms=" + ROUTE_SETTLE_MS + " reason=" + reason + " epoch=" + epoch);
        long deadline = System.currentTimeMillis() + ROUTE_SETTLE_MS;
        while (running.get() && System.currentTimeMillis() < deadline) {
            if (epoch != modeEpoch.get() || !CAPTURE_MODE_VOIP.equals(captureMode) || !dualMixActive) {
                log("ROUTE_SETTLE_ABORTED reason=" + reason + " epoch=" + epoch + " captureMode=" + captureMode);
                return false;
            }
            sleepInterruptible(50);
        }
        if (!running.get()) return false;
        if (epoch != modeEpoch.get() || !CAPTURE_MODE_VOIP.equals(captureMode) || !dualMixActive) {
            log("ROUTE_SETTLE_ABORTED reason=" + reason + " epoch=" + epoch + " captureMode=" + captureMode);
            return false;
        }
        playbackQueue.clear();
        AudioTrack fresh = createInitialPlaybackTrack();
        if (fresh == null) return false;
        synchronized (modeLock) {
            if (!running.get() || epoch != modeEpoch.get() || !CAPTURE_MODE_VOIP.equals(captureMode)
                    || !dualMixActive) {
                releasePlaybackTrack(fresh);
                return false;
            }
            playbackTrack = fresh;
            rebuildRequested.set(false);
            rebuildRequestReason = null;
            long now = System.currentTimeMillis();
            lastPlaybackWriteMs.set(now);
            playbackGraceUntilMs.set(now + STARTUP_GRACE_MS);
            playbackQueue.clear();
            playbackReady.set(true);
            log("PLAYBACK_TRACK_READY reason=" + reason + " epoch=" + epoch
                    + " trackRebuilds=" + trackRebuilds.get());
        }
        return true;
    }

    private void deactivateDualMix(String reason) {
        synchronized (modeLock) {
            if (!dualMixActive && record1 == null && record2 == null && policy1 == null
                    && policy2 == null && playbackTrack == null) {
                return;
            }
            dualMixActive = false;
            modeEpoch.incrementAndGet();
            playbackReady.set(false);
            rebuildRequested.set(false);
            rebuildRequestReason = null;
            playbackQueue.clear();
            AudioTrack track = playbackTrack;
            playbackTrack = null;
            releasePlaybackTrack(track);
            mix1Active.set(false);
            mix2Active.set(false);
            AudioRecord r1 = record1;
            AudioRecord r2 = record2;
            record1 = null;
            record2 = null;
            stopReleaseRecord(r1);
            stopReleaseRecord(r2);
            mix1ForwardQueue.clear();
            mix2ForwardQueue.clear();
            Object p1 = policy1;
            Object p2 = policy2;
            policy1 = null;
            policy2 = null;
            unregisterPolicySafe(p1, "mix1_voice");
            unregisterPolicySafe(p2, "mix2_media");
            if (!SOURCE_UNAVAILABLE.equals(inputSource)) inputSource = SOURCE_NONE;
            log("DUAL_MIX_DEACTIVATED reason=" + reason + " captureMode=" + captureMode);
        }
    }

    private AudioTrack createInitialPlaybackTrack() {
        for (int attempt = 1; attempt <= 3 && running.get(); attempt++) {
            try {
                AudioTrack track = createPlaybackTrack();
                track.play();
                if (track.getState() != AudioTrack.STATE_INITIALIZED
                        || track.getPlayState() != AudioTrack.PLAYSTATE_PLAYING) {
                    throw new IllegalStateException("state=" + track.getState() + " playState=" + track.getPlayState());
                }
                log("PLAYBACK_TRACK state=" + track.getState() + " playState=" + track.getPlayState()
                        + " bufferBytes=" + track.getBufferSizeInFrames() * BYTES_PER_FRAME);
                return track;
            } catch (Throwable error) {
                log("PLAYBACK_TRACK_INIT_FAILED attempt=" + attempt + " error=" + describeError(error));
                try { Thread.sleep(150L * attempt); } catch (InterruptedException ignored) { }
            }
        }
        if (running.get()) failSafe("playback_track_create_failed");
        return null;
    }

    private Object lastBuiltMix(boolean voice) {
        return voice ? lastMix1Mix : lastMix2Mix;
    }

    private Object buildMix(boolean voice) throws Exception {
        Class<?> mixingRuleClass = Class.forName("android.media.audiopolicy.AudioMixingRule");
        Class<?> mixingRuleBuilderClass = Class.forName("android.media.audiopolicy.AudioMixingRule$Builder");
        Object ruleBuilder = mixingRuleBuilderClass.getConstructor().newInstance();
        int mixRolePlayers = mixingRuleClass.getField("MIX_ROLE_PLAYERS").getInt(null);
        mixingRuleBuilderClass.getMethod("setTargetMixRole", int.class).invoke(ruleBuilder, mixRolePlayers);
        int ruleMatchAttributeUsage = mixingRuleClass.getField("RULE_MATCH_ATTRIBUTE_USAGE").getInt(null);
        int ruleMatchUid = mixingRuleClass.getField("RULE_MATCH_UID").getInt(null);
        Method addMixRule = mixingRuleBuilderClass.getMethod("addMixRule", int.class, Object.class);
        Method excludeMixRule = mixingRuleBuilderClass.getMethod("excludeMixRule", int.class, Object.class);
        Method voiceAllowed = null;
        try {
            voiceAllowed = mixingRuleBuilderClass.getMethod("voiceCommunicationCaptureAllowed", boolean.class);
        } catch (NoSuchMethodException ignored) {
        }
        if (voice) {
            addUsage(addMixRule, ruleBuilder, ruleMatchAttributeUsage, USAGE_VOICE_COMMUNICATION);
            excludeMixRule.invoke(ruleBuilder, ruleMatchUid, Integer.valueOf(Process.myUid()));
        } else {
            for (int usage : NON_VOICE_USAGES) {
                addUsage(addMixRule, ruleBuilder, ruleMatchAttributeUsage, usage);
            }
            excludeMixRule.invoke(ruleBuilder, ruleMatchUid, Integer.valueOf(Process.myUid()));
        }
        if (voiceAllowed != null) {
            voiceAllowed.invoke(ruleBuilder, Boolean.TRUE);
        }
        Object mixingRule = mixingRuleBuilderClass.getMethod("build").invoke(ruleBuilder);

        Class<?> audioMixClass = Class.forName("android.media.audiopolicy.AudioMix");
        Class<?> audioMixBuilderClass = Class.forName("android.media.audiopolicy.AudioMix$Builder");
        Constructor<?> mixBuilderCtor = audioMixBuilderClass.getConstructor(mixingRuleClass);
        Object mixBuilder = mixBuilderCtor.newInstance(mixingRule);
        AudioFormat format = new AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                .build();
        audioMixBuilderClass.getMethod("setFormat", AudioFormat.class).invoke(mixBuilder, format);
        int routeFlag = audioMixClass.getField(voice ? "ROUTE_FLAG_LOOP_BACK" : "ROUTE_FLAG_LOOP_BACK_RENDER").getInt(null);
        audioMixBuilderClass.getMethod("setRouteFlags", int.class).invoke(mixBuilder, routeFlag);
        Object mix = audioMixBuilderClass.getMethod("build").invoke(mixBuilder);
        if (voice) lastMix1Mix = mix; else lastMix2Mix = mix;
        log("MIX_BUILT role=" + (voice ? "mix1_voice_loop_back_exclude_uid" : "mix2_media_loop_back_render_exclude_uid")
                + " routeFlag=" + routeFlag + " usages=" + (voice ? "[" + USAGE_VOICE_COMMUNICATION + "]"
                : Arrays.toString(NON_VOICE_USAGES)));
        return mix;
    }

    private void addUsage(Method addMixRule, Object ruleBuilder, int rule, int usage) throws Exception {
        AudioAttributes attributes = new AudioAttributes.Builder().setUsage(usage).build();
        addMixRule.invoke(ruleBuilder, rule, attributes);
    }

    private Object registerPolicy(String name, Object mix) throws Exception {
        Class<?> audioPolicyClass = Class.forName("android.media.audiopolicy.AudioPolicy");
        Class<?> audioPolicyBuilderClass = Class.forName("android.media.audiopolicy.AudioPolicy$Builder");
        Constructor<?> ctor = audioPolicyBuilderClass.getConstructor(Context.class);
        Object builder = ctor.newInstance(shellContext);
        Class<?> audioMixClass = Class.forName("android.media.audiopolicy.AudioMix");
        audioPolicyBuilderClass.getMethod("addMix", audioMixClass).invoke(builder, mix);
        Object policy = audioPolicyBuilderClass.getMethod("build").invoke(builder);
        Method register = AudioManager.class.getDeclaredMethod("registerAudioPolicyStatic", audioPolicyClass);
        register.setAccessible(true);
        int result = (Integer) register.invoke(null, policy);
        log("POLICY_REGISTERED name=" + name + " result=" + result);
        if (result != 0) {
            throw new IllegalStateException("registerAudioPolicy() returned " + result + " for " + name);
        }
        return policy;
    }

    private void unregisterPolicySafe(Object policy, String name) {
        if (policy == null) return;
        boolean unregistered = false;
        try {
            Class<?> audioPolicyClass = Class.forName("android.media.audiopolicy.AudioPolicy");
            Method unregister = AudioManager.class.getDeclaredMethod("unregisterAudioPolicyAsyncStatic", audioPolicyClass);
            unregister.setAccessible(true);
            unregister.invoke(null, policy);
            log("POLICY_UNREGISTERED method=asyncStatic name=" + name);
            unregistered = true;
        } catch (Throwable error) {
            Throwable cause = error instanceof java.lang.reflect.InvocationTargetException && error.getCause() != null ? error.getCause() : error;
            log("POLICY_UNREGISTER_ASYNC_STATIC_FAILED " + cause.getClass().getSimpleName() + ":" + cause.getMessage());
        }
        if (!unregistered) {
            try {
                AudioManager manager = (AudioManager) shellContext.getSystemService(Context.AUDIO_SERVICE);
                Method unregister = AudioManager.class.getMethod("unregisterAudioPolicy", Class.forName("android.media.audiopolicy.AudioPolicy"));
                unregister.invoke(manager, policy);
                log("POLICY_UNREGISTERED method=instance name=" + name);
            } catch (Throwable error) {
                Throwable cause = error instanceof java.lang.reflect.InvocationTargetException && error.getCause() != null ? error.getCause() : error;
                log("POLICY_UNREGISTER_FALLBACK reason=" + cause.getClass().getSimpleName() + ":" + cause.getMessage());
            }
        }
    }

    private AudioRecord createSink(Object policy, Object mix, String name) throws Exception {
        Class<?> audioPolicyClass = Class.forName("android.media.audiopolicy.AudioPolicy");
        Class<?> audioMixClass = Class.forName("android.media.audiopolicy.AudioMix");
        Method createSink = audioPolicyClass.getMethod("createAudioRecordSink", audioMixClass);
        AudioRecord record = (AudioRecord) createSink.invoke(policy, mix);
        if (record == null) {
            throw new IllegalStateException("createAudioRecordSink returned null for " + name);
        }
        log("SINK_CREATED name=" + name + " state=" + record.getState() + " rate=" + record.getSampleRate()
                + " channels=" + record.getChannelCount() + " format=" + record.getAudioFormat()
                + " bufferBytes=" + record.getBufferSizeInFrames() * BYTES_PER_FRAME);
        if (record.getState() != AudioRecord.STATE_INITIALIZED) {
            throw new IllegalStateException("AudioRecord sink not initialized for " + name);
        }
        return record;
    }

    private AudioTrack createPlaybackTrack() throws Exception {
        AudioAttributes attributes = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build();
        AudioFormat format = new AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                .build();
        int minBuffer = AudioTrack.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT);
        int bufferBytes = Math.max(minBuffer * 2, CHUNK_BYTES * 4);
        AudioTrack track = new AudioTrack.Builder()
                .setAudioAttributes(attributes)
                .setAudioFormat(format)
                .setBufferSizeInBytes(bufferBytes)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .build();
        if (track.getState() != AudioTrack.STATE_INITIALIZED) {
            throw new IllegalStateException("Playback AudioTrack not initialized: " + track.getState());
        }
        log("PLAYBACK_TRACK_BUILT usage=USAGE_VOICE_COMMUNICATION contentType=CONTENT_TYPE_SPEECH minBuffer=" + minBuffer
                + " bufferBytes=" + bufferBytes + " performanceMode=PERFORMANCE_MODE_LOW_LATENCY");
        return track;
    }

    // ---------------------------------------------------------------------------------------------
    // Mode B: single cellular downlink record (VOICE_DOWNLINK, fallback VOICE_CALL)
    // ---------------------------------------------------------------------------------------------

    private boolean activateCellular(String reason) {
        synchronized (modeLock) {
            if (!CAPTURE_MODE_CELLULAR.equals(captureMode)) return false;
            if (cellularActive.get()) return true;
            cellularRebuildRequested.set(false);
            cellularRebuildReason = null;
            cellularRebuilds.set(0);
            cellularForwardQueue.clear();
            int[] sources = {MediaRecorder.AudioSource.VOICE_DOWNLINK, MediaRecorder.AudioSource.VOICE_CALL};
            Throwable lastError = null;
            for (int source : sources) {
                String sourceName = source == MediaRecorder.AudioSource.VOICE_DOWNLINK ? "VOICE_DOWNLINK" : "VOICE_CALL";
                try {
                    AudioRecord record = createCellularRecord(source);
                    cellularRecord = record;
                    cellularSourceInUse = source;
                    inputSource = sourceName;
                    long now = System.currentTimeMillis();
                    cellularReadMs.set(now);
                    cellularGraceUntilMs.set(now + STARTUP_GRACE_MS);
                    cellularActive.set(true);
                    log("CELLULAR_CAPTURE_STARTED source=" + inputSource + " sourceId=" + source
                            + " state=" + record.getState() + " reason=" + reason);
                    startThread("ia-cellular-read", this::cellularReadLoop);
                    return true;
                } catch (Throwable error) {
                    lastError = error;
                    log("CELLULAR_SOURCE_FAILED source=" + sourceName + " error=" + describeError(error));
                }
            }
            reportCellularUnavailable("hal_init_failed_" + describeError(lastError));
            return false;
        }
    }

    private AudioRecord createCellularRecord(int source) throws Exception {
        int minBuffer = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT);
        int bufferBytes = Math.max(minBuffer * 2, CHUNK_BYTES * 4);
        AudioFormat format = new AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                .build();
        AudioRecord record = new AudioRecord.Builder()
                .setAudioSource(source)
                .setAudioFormat(format)
                .setBufferSizeInBytes(bufferBytes)
                .build();
        if (record.getState() != AudioRecord.STATE_INITIALIZED) {
            int state = record.getState();
            try { record.release(); } catch (Throwable ignored) { }
            throw new IllegalStateException("state=" + state);
        }
        try {
            record.startRecording();
            if (record.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                throw new IllegalStateException("recordState=" + record.getRecordingState());
            }
        } catch (Throwable error) {
            try { record.stop(); } catch (Throwable ignored) { }
            try { record.release(); } catch (Throwable ignored) { }
            throw error;
        }
        log("CELLULAR_RECORD_CREATED sourceId=" + source + " rate=" + record.getSampleRate()
                + " channels=" + record.getChannelCount() + " bufferBytes=" + bufferBytes);
        return record;
    }

    private void releaseCellular(String reason) {
        synchronized (modeLock) {
            boolean wasActive = cellularActive.get() || cellularRecord != null;
            cellularActive.set(false);
            cellularRebuildRequested.set(false);
            cellularRebuildReason = null;
            AudioRecord record = cellularRecord;
            cellularRecord = null;
            stopReleaseRecord(record);
            cellularForwardQueue.clear();
            if (wasActive) log("CELLULAR_CAPTURE_RELEASED reason=" + reason);
            if (!dualMixActive && !SOURCE_UNAVAILABLE.equals(inputSource)) inputSource = SOURCE_NONE;
        }
    }

    private void reportCellularUnavailable(String reason) {
        synchronized (modeLock) {
            cellularActive.set(false);
            cellularRebuildRequested.set(false);
            AudioRecord record = cellularRecord;
            cellularRecord = null;
            stopReleaseRecord(record);
            cellularForwardQueue.clear();
            inputSource = SOURCE_UNAVAILABLE;
            log("CELLULAR_CAPTURE_UNAVAILABLE reason=" + reason + " captureMode=" + captureMode
                    + " inputSource=" + inputSource + " audioMode=" + audioMode
                    + " policyReleased=" + (policy1 == null && policy2 == null));
            System.out.flush();
        }
    }

    private void cellularReadLoop() {
        byte[] buffer = new byte[CHUNK_BYTES];
        while (running.get() && cellularActive.get()) {
            if (cellularRebuildRequested.get()) {
                String reason = cellularRebuildReason == null ? "requested" : cellularRebuildReason;
                if (!rebuildCellularRecord(cellularRecord, reason)) return;
                continue;
            }
            AudioRecord record = cellularRecord;
            if (record == null) {
                if (!rebuildCellularRecord(null, "record_null")) return;
                continue;
            }
            int read;
            try {
                read = record.read(buffer, 0, buffer.length, AudioRecord.READ_BLOCKING);
            } catch (Throwable error) {
                if (!running.get() || !cellularActive.get()) return;
                log("CELLULAR_READ_EXCEPTION error=" + describeError(error));
                if (!rebuildCellularRecord(record, "exception_" + describeError(error))) return;
                continue;
            }
            if (!running.get() || !cellularActive.get()) return;
            if (cellularRecord != record) continue;
            if (read == AudioRecord.ERROR_DEAD_OBJECT) {
                log("CELLULAR_RECORD_DEAD_OBJECT ERROR_DEAD_OBJECT source=" + inputSource);
                if (!rebuildCellularRecord(record, "ERROR_DEAD_OBJECT")) return;
                continue;
            }
            if (read < 0) {
                log("CELLULAR_READ_ERROR code=" + read + " source=" + inputSource);
                if (!rebuildCellularRecord(record, "read_error_" + read)) return;
                continue;
            }
            if (read == 0) continue;
            if (read < buffer.length) {
                Arrays.fill(buffer, read, buffer.length, (byte) 0);
            }
            byte[] chunk = buffer.clone();
            cellularReadMs.set(System.currentTimeMillis());
            cellularFrames.addAndGet(read / BYTES_PER_FRAME);
            trackCellularStats(chunk, read);
            offerDropOldest(cellularForwardQueue, chunk, cellularDropped);
        }
    }

    private void requestCellularRebuild(String reason) {
        if (!cellularRebuildRequested.compareAndSet(false, true)) return;
        cellularRebuildReason = reason;
        long now = System.currentTimeMillis();
        cellularReadMs.set(now);
        cellularGraceUntilMs.set(now + REBUILD_GRACE_MS);
        log("CELLULAR_RECORD_REBUILD_REQUESTED reason=" + reason + " rebuilds=" + cellularRebuilds.get());
        final AudioRecord stale = cellularRecord;
        if (stale != null) {
            startThread("ia-cellular-unblock", () -> {
                try { stale.stop(); } catch (Throwable ignored) { }
                try { stale.release(); } catch (Throwable ignored) { }
            });
        }
    }

    private boolean rebuildCellularRecord(AudioRecord failedRecord, String reason) {
        synchronized (modeLock) {
            if (!running.get() || !cellularActive.get() || !CAPTURE_MODE_CELLULAR.equals(captureMode)) {
                return false;
            }
            AudioRecord current = cellularRecord;
            if (current != null && current != failedRecord) {
                cellularRebuildRequested.set(false);
                return true;
            }
            if (cellularRebuilds.get() >= MAX_CELLULAR_REBUILDS) {
                reportCellularUnavailable("cellular_rebuild_exhausted_" + reason);
                return false;
            }
            long attempt = cellularRebuilds.incrementAndGet();
            log("CELLULAR_RECORD_REBUILD_START attempt=" + attempt + " reason=" + reason
                    + " rebuilds=" + cellularRebuilds.get());
            cellularRebuildRequested.set(false);
            AudioRecord stale = cellularRecord;
            cellularRecord = null;
            stopReleaseRecord(stale);
            cellularForwardQueue.clear();
            long now = System.currentTimeMillis();
            cellularReadMs.set(now);
            cellularGraceUntilMs.set(now + STARTUP_GRACE_MS);
            int[] sources = {MediaRecorder.AudioSource.VOICE_DOWNLINK, MediaRecorder.AudioSource.VOICE_CALL};
            Throwable lastError = null;
            for (int source : sources) {
                String sourceName = source == MediaRecorder.AudioSource.VOICE_DOWNLINK ? "VOICE_DOWNLINK" : "VOICE_CALL";
                try {
                    AudioRecord fresh = createCellularRecord(source);
                    if (!running.get() || !cellularActive.get() || !CAPTURE_MODE_CELLULAR.equals(captureMode)) {
                        stopReleaseRecord(fresh);
                        return false;
                    }
                    cellularRecord = fresh;
                    cellularSourceInUse = source;
                    inputSource = sourceName;
                    long readyAt = System.currentTimeMillis();
                    cellularReadMs.set(readyAt);
                    cellularGraceUntilMs.set(readyAt + STARTUP_GRACE_MS);
                    log("CELLULAR_RECORD_REBUILT attempt=" + attempt + " source=" + inputSource
                            + " rebuilds=" + cellularRebuilds.get());
                    return true;
                } catch (Throwable error) {
                    lastError = error;
                    log("CELLULAR_REBUILD_SOURCE_FAILED attempt=" + attempt + " source=" + sourceName
                            + " error=" + describeError(error));
                }
            }
            log("CELLULAR_RECORD_REBUILD_FAILED attempt=" + attempt + " error=" + describeError(lastError));
            reportCellularUnavailable("cellular_rebuild_hal_failed_" + reason);
            return false;
        }
    }

    private void trackCellularStats(byte[] chunk, int length) {
        int peak = 0;
        long nonzero = 0;
        for (int i = 0; i + 1 < length; i += 2) {
            int value = (short) ((chunk[i] & 0xff) | (chunk[i + 1] << 8));
            int abs = value < 0 ? -value : value;
            if (abs > peak) peak = abs;
            if (value != 0) nonzero++;
        }
        cellularNonzero.addAndGet(nonzero);
        cellularPeak.accumulateAndGet(peak, Math::max);
    }

    // ---------------------------------------------------------------------------------------------
    // Capture read loops and forwarding
    // ---------------------------------------------------------------------------------------------

    private void readLoop(AudioRecord record, String name, AtomicBoolean active) {
        byte[] buffer = new byte[CHUNK_BYTES];
        try {
            while (running.get() && active.get()) {
                int read = record.read(buffer, 0, buffer.length, AudioRecord.READ_BLOCKING);
                if (!running.get() || !active.get()) return;
                if (read < 0) {
                    failSafe(name + "_read_error_" + read);
                    return;
                }
                if (read == 0) continue;
                if (read < buffer.length) {
                    Arrays.fill(buffer, read, buffer.length, (byte) 0);
                }
                byte[] chunk = buffer.clone();
                if ("mix1".equals(name)) {
                    lastMix1ReadMs.set(System.currentTimeMillis());
                    mix1Frames.addAndGet(read / BYTES_PER_FRAME);
                    trackStats(chunk, read, true);
                    if (playbackReady.get() && dualMixActive) {
                        offerDropOldest(playbackQueue, chunk, playDropped);
                    }
                    offerDropOldest(mix1ForwardQueue, chunk, mix1Dropped);
                } else {
                    lastMix2ReadMs.set(System.currentTimeMillis());
                    mix2Frames.addAndGet(read / BYTES_PER_FRAME);
                    trackStats(chunk, read, false);
                    offerDropOldest(mix2ForwardQueue, chunk, mix2Dropped);
                }
            }
        } catch (Throwable error) {
            if (running.get() && active.get()) failSafe(name + "_read_exception_" + error);
        }
    }

    private void trackStats(byte[] chunk, int length, boolean voice) {
        int peak = 0;
        long nonzero = 0;
        for (int i = 0; i + 1 < length; i += 2) {
            int value = (short) ((chunk[i] & 0xff) | (chunk[i + 1] << 8));
            int abs = value < 0 ? -value : value;
            if (abs > peak) peak = abs;
            if (value != 0) nonzero++;
        }
        if (voice) {
            mix1Nonzero.addAndGet(nonzero);
            mix1Peak.accumulateAndGet(peak, Math::max);
        } else {
            mix2Nonzero.addAndGet(nonzero);
            mix2Peak.accumulateAndGet(peak, Math::max);
        }
    }

    private void offerDropOldest(ArrayBlockingQueue<byte[]> queue, byte[] chunk, AtomicLong dropped) {
        if (!queue.offer(chunk)) {
            queue.poll();
            dropped.incrementAndGet();
            queue.offer(chunk);
        }
    }

    private void playbackLoop() {
        while (running.get()) {
            byte[] chunk;
            try {
                chunk = playbackQueue.poll(100, TimeUnit.MILLISECONDS);
            } catch (InterruptedException ignored) {
                continue;
            }
            if (chunk == null) continue;
            if (!running.get()) return;
            if (!dualMixActive) continue;
            AudioTrack track = playbackTrack;
            if (track == null) {
                if (rebuildRequested.get() && dualMixActive) {
                    String pending = rebuildRequestReason == null ? "requested" : rebuildRequestReason;
                    if (!rebuildPlaybackTrack(null, pending)) return;
                }
                continue;
            }
            int offset = 0;
            String failure = null;
            while (offset < chunk.length && running.get()) {
                if (!dualMixActive) {
                    offset = chunk.length;
                    break;
                }
                if (rebuildRequested.get()) {
                    failure = rebuildRequestReason == null ? "requested" : rebuildRequestReason;
                    break;
                }
                int written;
                try {
                    if (track.getState() != AudioTrack.STATE_INITIALIZED) {
                        failure = "track_state_" + track.getState();
                        break;
                    }
                    written = track.write(chunk, offset, chunk.length - offset, AudioTrack.WRITE_BLOCKING);
                } catch (Throwable error) {
                    failure = "exception_" + describeError(error);
                    break;
                }
                if (written == AudioTrack.ERROR_DEAD_OBJECT) {
                    failure = "write_dead_object_" + written;
                    break;
                }
                if (written < 0) {
                    failure = "write_error_" + written;
                    break;
                }
                if (written == 0) {
                    failure = "write_zero";
                    break;
                }
                offset += written;
                lastPlaybackWriteMs.set(System.currentTimeMillis());
            }
            if (!running.get()) return;
            if (offset > 0) playBytes.addAndGet(offset);
            if (failure != null) {
                log("PLAYBACK_TRACK_FAILURE reason=" + failure + " offset=" + offset + " of=" + chunk.length);
                if (!rebuildPlaybackTrack(track, failure)) return;
            }
        }
    }

    private void requestPlaybackRebuild(String reason) {
        if (!rebuildRequested.compareAndSet(false, true)) return;
        rebuildRequestReason = reason;
        playbackReady.set(false);
        playbackQueue.clear();
        long now = System.currentTimeMillis();
        lastPlaybackWriteMs.set(now);
        playbackGraceUntilMs.set(now + REBUILD_GRACE_MS);
        log("PLAYBACK_TRACK_REBUILD_REQUESTED reason=" + reason);
        final AudioTrack stale = playbackTrack;
        if (stale != null) {
            // Unblock a write stuck on a dead IAudioTrack; the playback thread rebuilds it.
            startThread("ia-playback-unblock", () -> {
                try { stale.stop(); } catch (Throwable ignored) { }
                try { stale.release(); } catch (Throwable ignored) { }
            });
        }
    }

    private boolean rebuildPlaybackTrack(AudioTrack failedTrack, String reason) {
        synchronized (playbackLock) {
            if (!running.get()) return false;
            if (!dualMixActive) {
                playbackReady.set(false);
                rebuildRequested.set(false);
                rebuildRequestReason = null;
                playbackQueue.clear();
                if (failedTrack != null && playbackTrack == failedTrack) {
                    playbackTrack = null;
                    releasePlaybackTrack(failedTrack);
                }
                log("PLAYBACK_TRACK_REBUILD_SKIPPED mode=" + captureMode + " reason=" + reason);
                return true;
            }
            AudioTrack current = playbackTrack;
            if (current != null && current != failedTrack) {
                rebuildRequested.set(false);
                return true;
            }
            log("PLAYBACK_TRACK_REBUILD_START reason=" + reason + " previousRebuilds=" + trackRebuilds.get());
            playbackReady.set(false);
            playbackQueue.clear();
            releasePlaybackTrack(failedTrack);
            playbackTrack = null;
            while (running.get()) {
                if (!dualMixActive) {
                    rebuildRequested.set(false);
                    rebuildRequestReason = null;
                    log("PLAYBACK_TRACK_REBUILD_SKIPPED mode=" + captureMode + " reason=" + reason);
                    return true;
                }
                if (trackRebuilds.get() >= MAX_TRACK_REBUILDS) {
                    failSafe("playback_track_rebuild_exhausted_" + reason);
                    return false;
                }
                long attempt = trackRebuilds.incrementAndGet();
                long backoff = Math.min(600L, 120L * attempt);
                playbackGraceUntilMs.set(System.currentTimeMillis() + REBUILD_GRACE_MS + backoff);
                try { Thread.sleep(backoff); } catch (InterruptedException ignored) { }
                if (!running.get()) return false;
                try {
                    AudioTrack fresh = createPlaybackTrack();
                    fresh.play();
                    if (fresh.getState() != AudioTrack.STATE_INITIALIZED
                            || fresh.getPlayState() != AudioTrack.PLAYSTATE_PLAYING) {
                        throw new IllegalStateException("state=" + fresh.getState() + " playState=" + fresh.getPlayState());
                    }
                    if (!dualMixActive) {
                        releasePlaybackTrack(fresh);
                        rebuildRequested.set(false);
                        return true;
                    }
                    playbackTrack = fresh;
                    rebuildRequested.set(false);
                    rebuildRequestReason = null;
                    playbackQueue.clear();
                    playbackReady.set(true);
                    long now = System.currentTimeMillis();
                    lastPlaybackWriteMs.set(now);
                    playbackGraceUntilMs.set(now + REBUILD_GRACE_MS);
                    log("PLAYBACK_TRACK_REBUILT attempt=" + attempt + " trackRebuilds=" + trackRebuilds.get()
                            + " state=" + fresh.getState() + " playState=" + fresh.getPlayState()
                            + " bufferBytes=" + fresh.getBufferSizeInFrames() * BYTES_PER_FRAME);
                    return true;
                } catch (Throwable error) {
                    log("PLAYBACK_TRACK_REBUILD_FAILED attempt=" + attempt + " error=" + describeError(error));
                }
            }
            return false;
        }
    }

    private void releasePlaybackTrack(AudioTrack track) {
        if (track == null) return;
        try { track.pause(); } catch (Throwable ignored) { }
        try { track.stop(); } catch (Throwable ignored) { }
        try { track.flush(); } catch (Throwable ignored) { }
        try { track.release(); } catch (Throwable ignored) { }
        log("PLAYBACK_TRACK_RELEASED");
    }

    private void stopReleaseRecord(AudioRecord record) {
        if (record == null) return;
        try { record.stop(); } catch (Throwable ignored) { }
        try { record.release(); } catch (Throwable ignored) { }
    }

    private static String describeError(Throwable error) {
        if (error == null) return "none";
        return error.getClass().getSimpleName() + ":" + error.getMessage();
    }

    private void forwardLoop(OutputStream output) {
        byte[] mixed = new byte[CHUNK_BYTES];
        byte[] silence = new byte[CHUNK_BYTES];
        long nextSilenceTickMs = 0L;
        try {
            while (running.get()) {
                byte[] outChunk = null;
                String mode = captureMode;
                if (CAPTURE_MODE_VOIP.equals(mode) && dualMixActive) {
                    nextSilenceTickMs = 0L;
                    byte[] a = mix1ForwardQueue.poll(20, TimeUnit.MILLISECONDS);
                    if (a != null) {
                        byte[] b = mix2ForwardQueue.poll();
                        mixPcm(a, b == null ? silence : b, mixed);
                        outChunk = mixed;
                    }
                } else if (CAPTURE_MODE_CELLULAR.equals(mode) && cellularActive.get()) {
                    nextSilenceTickMs = 0L;
                    byte[] a = cellularForwardQueue.poll(20, TimeUnit.MILLISECONDS);
                    if (a != null) {
                        System.arraycopy(a, 0, mixed, 0, mixed.length);
                        outChunk = mixed;
                    }
                } else {
                    long now = System.currentTimeMillis();
                    if (nextSilenceTickMs == 0L) nextSilenceTickMs = now;
                    long waitMs = nextSilenceTickMs - now;
                    if (waitMs > 0) sleepInterruptible(waitMs);
                    nextSilenceTickMs = System.currentTimeMillis() + 20L;
                    System.arraycopy(silence, 0, mixed, 0, mixed.length);
                    outChunk = mixed;
                }
                if (outChunk == null) continue;
                if (!running.get()) return;
                output.write(outChunk);
                output.flush();
                lastForwardWriteMs.set(System.currentTimeMillis());
                socketBytes.addAndGet(outChunk.length);
            }
        } catch (Throwable error) {
            if (running.get()) failSafe("forward_socket_error_" + error);
        }
    }

    private static void mixPcm(byte[] a, byte[] b, byte[] out) {
        for (int i = 0; i + 1 < out.length; i += 2) {
            int va = (short) ((a[i] & 0xff) | (a[i + 1] << 8));
            int vb = (short) ((b[i] & 0xff) | (b[i + 1] << 8));
            int sum = va + vb;
            if (sum > 32767) sum = 32767;
            if (sum < -32768) sum = -32768;
            out[i] = (byte) (sum & 0xff);
            out[i + 1] = (byte) ((sum >> 8) & 0xff);
        }
    }

    private void watchdogLoop() {
        try {
            while (running.get()) {
                Thread.sleep(50);
                long now = System.currentTimeMillis();
                if (now < startupGraceUntilMs.get()) continue;
                long forwardAge = now - lastForwardWriteMs.get();
                if (forwardAge > WATCHDOG_STALL_MS) {
                    failSafe("watchdog_forward_write_stall_" + forwardAge + "ms");
                    return;
                }
                if (CAPTURE_MODE_VOIP.equals(captureMode) && dualMixActive) {
                    if (now >= dualMixGraceUntilMs.get()) {
                        long mix1Age = now - lastMix1ReadMs.get();
                        long mix2Age = now - lastMix2ReadMs.get();
                        if (mix1Age > WATCHDOG_STALL_MS) {
                            failSafe("watchdog_mix1_read_stall_" + mix1Age + "ms");
                            return;
                        }
                        if (mix2Age > WATCHDOG_STALL_MS) {
                            failSafe("watchdog_mix2_read_stall_" + mix2Age + "ms");
                            return;
                        }
                    }
                    if (rebuildRequested.get() && now >= playbackGraceUntilMs.get()) {
                        long playAge = now - lastPlaybackWriteMs.get();
                        failSafe("watchdog_playback_rebuild_stuck_" + playAge + "ms");
                        return;
                    }
                    if (playbackReady.get()) {
                        long playAge = now - lastPlaybackWriteMs.get();
                        if (playAge > WATCHDOG_STALL_MS && now >= playbackGraceUntilMs.get()) {
                            if (trackRebuilds.get() < MAX_TRACK_REBUILDS) {
                                requestPlaybackRebuild("watchdog_playback_write_stall_" + playAge + "ms");
                            } else {
                                failSafe("watchdog_playback_write_stall_" + playAge + "ms");
                                return;
                            }
                        }
                    }
                } else if (CAPTURE_MODE_CELLULAR.equals(captureMode) && cellularActive.get()) {
                    long cellAge = now - cellularReadMs.get();
                    if (cellAge > WATCHDOG_STALL_MS && now >= cellularGraceUntilMs.get()) {
                        if (cellularRebuildRequested.get()) {
                            if (cellAge > REBUILD_GRACE_MS) {
                                reportCellularUnavailable("watchdog_cellular_rebuild_stuck_" + cellAge + "ms");
                            }
                        } else if (cellularRebuilds.get() < MAX_CELLULAR_REBUILDS) {
                            requestCellularRebuild("watchdog_cellular_read_stall_" + cellAge + "ms");
                        } else {
                            reportCellularUnavailable("watchdog_cellular_read_stall_" + cellAge + "ms");
                        }
                    }
                }
            }
        } catch (Throwable error) {
            if (running.get()) failSafe("watchdog_exception_" + error);
        }
    }

    private void statsLoop() {
        long start = System.currentTimeMillis();
        boolean first = true;
        try {
            while (running.get()) {
                Thread.sleep(first ? STATS_FIRST_DELAY_MS : STATS_INTERVAL_MS);
                first = false;
                if (!running.get()) break;
                logStats("periodic", (System.currentTimeMillis() - start) / 1000L);
            }
        } catch (Throwable ignored) {
        }
    }

    private void logStats(String kind, long tSeconds) {
        AudioTrack track = playbackTrack;
        long bufferedFrames = 0;
        long playState = -1;
        long head = -1;
        try {
            if (track != null) {
                bufferedFrames = Math.max(0, playBytes.get() / BYTES_PER_FRAME - track.getPlaybackHeadPosition());
                playState = track.getPlayState();
                head = track.getPlaybackHeadPosition();
            }
        } catch (Throwable ignored) {
        }
        log("STATS kind=" + kind + " t=" + tSeconds + "s captureMode=" + captureMode
                + " inputSource=" + inputSource + " modeTransitions=" + modeTransitions.get()
                + " audioMode=" + audioMode
                + " m1Frames=" + mix1Frames.get() + " m1Peak=" + mix1Peak.get()
                + " m1Nonzero=" + mix1Nonzero.get() + " m2Frames=" + mix2Frames.get()
                + " m2Peak=" + mix2Peak.get() + " m2Nonzero=" + mix2Nonzero.get()
                + " cellularFrames=" + cellularFrames.get() + " cellularPeak=" + cellularPeak.get()
                + " cellularNonzero=" + cellularNonzero.get() + " cellularRebuilds=" + cellularRebuilds.get()
                + " cellularDropped=" + cellularDropped.get()
                + " playBytes=" + playBytes.get() + " socketBytes=" + socketBytes.get()
                + " dropMix1=" + mix1Dropped.get() + " dropMix2=" + mix2Dropped.get()
                + " dropPlay=" + playDropped.get()
                + " playState=" + playState
                + " head=" + head
                + " bufferedFrames=" + bufferedFrames
                + " bufferedMs=" + (bufferedFrames * 1000L / SAMPLE_RATE)
                + " queueDepth=" + playbackQueue.size()
                + " trackRebuilds=" + trackRebuilds.get());
    }

    private void logFinalStats(String reason) {
        log("STATS_FINAL reason=" + reason + " captureMode=" + captureMode
                + " inputSource=" + inputSource + " modeTransitions=" + modeTransitions.get()
                + " audioMode=" + audioMode
                + " m1Frames=" + mix1Frames.get() + " m1Peak=" + mix1Peak.get()
                + " m1Nonzero=" + mix1Nonzero.get() + " m2Frames=" + mix2Frames.get()
                + " m2Peak=" + mix2Peak.get() + " m2Nonzero=" + mix2Nonzero.get()
                + " cellularFrames=" + cellularFrames.get() + " cellularPeak=" + cellularPeak.get()
                + " cellularNonzero=" + cellularNonzero.get() + " cellularRebuilds=" + cellularRebuilds.get()
                + " playBytes=" + playBytes.get() + " socketBytes=" + socketBytes.get()
                + " dropMix1=" + mix1Dropped.get() + " dropMix2=" + mix2Dropped.get()
                + " dropPlay=" + playDropped.get() + " trackRebuilds=" + trackRebuilds.get());
        System.out.flush();
    }

    private void failSafe(String reason) {
        if (!shutdownStarted.compareAndSet(false, true)) return;
        shutdownReason = reason;
        running.set(false);
        log("FAILSAFE_TRIGGERED reason=" + reason);
        logFinalStats("failsafe:" + reason);
    }

    private void cleanupAndExit() {
        String reason = shutdownReason == null ? "stopped" : shutdownReason;
        logFinalStats("exit:" + reason);
        try {
            deactivateDualMix("cleanup");
        } catch (Throwable error) {
            log("CLEANUP_DUAL_MIX_ERROR " + describeError(error));
        }
        try {
            releaseCellular("cleanup");
        } catch (Throwable error) {
            log("CLEANUP_CELLULAR_ERROR " + describeError(error));
        }
        try { if (clientSocket != null) clientSocket.close(); } catch (Throwable ignored) { }
        try { if (serverSocket != null) serverSocket.close(); } catch (Throwable ignored) { }
        log("EXIT reason=" + reason);
        System.out.flush();
        Runtime.getRuntime().halt(0);
    }

    private static void startThread(String name, Runnable body) {
        Thread thread = new Thread(body, name);
        thread.setDaemon(true);
        thread.start();
    }

    private static void log(String message) {
        System.out.println("IA_CAPTURE " + message);
        System.out.flush();
    }

    private static Context createShellContext() throws Exception {
        Class<?> activityThreadClass = Class.forName("android.app.ActivityThread");
        Constructor<?> ctor = activityThreadClass.getDeclaredConstructor();
        ctor.setAccessible(true);
        Object activityThread = ctor.newInstance();
        Field current = activityThreadClass.getDeclaredField("sCurrentActivityThread");
        current.setAccessible(true);
        current.set(null, activityThread);
        Field systemThread = activityThreadClass.getDeclaredField("mSystemThread");
        systemThread.setAccessible(true);
        systemThread.setBoolean(activityThread, true);
        Method getSystemContext = activityThreadClass.getDeclaredMethod("getSystemContext");
        getSystemContext.setAccessible(true);
        Context systemContext = (Context) getSystemContext.invoke(activityThread);
        return new ShellContext(systemContext);
    }

    private static final class ShellContext extends ContextWrapper {
        ShellContext(Context base) {
            super(base);
        }

        @Override
        public String getOpPackageName() {
            return "com.android.shell";
        }

        @Override
        public String getPackageName() {
            return "com.android.shell";
        }

        @Override
        public Context getApplicationContext() {
            return this;
        }

        @Override
        public Context createPackageContext(String packageName, int flags) {
            return this;
        }
    }
}
