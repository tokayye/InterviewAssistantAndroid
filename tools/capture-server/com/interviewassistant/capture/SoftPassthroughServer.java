package com.interviewassistant.capture;

import android.content.Context;
import android.content.ContextWrapper;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioTrack;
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
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Shell-uid (2000) capture server with two AudioPolicy mixes and in-process soft passthrough.
 *
 * Mix 1: USAGE_VOICE_COMMUNICATION only, excluding this server uid, pure ROUTE_FLAG_LOOP_BACK.
 *        Matched call audio is not rendered by the system; this process plays the captured PCM
 *        back through an AudioTrack using USAGE_VOICE_COMMUNICATION + CONTENT_TYPE_SPEECH.
 * Mix 2: non-voice playback usages (including MEDIA / GAME / UNKNOWN), excluding this server uid,
 *        ROUTE_FLAG_LOOP_BACK_RENDER so normal on-device playback stays audible and is captured.
 *
 * Both PCM streams are mixed and streamed as 48 kHz stereo PCM16 to the app over the abstract
 * socket scrcpy_<scid>, matching the existing raw PCM relay protocol.
 *
 * Fail-safe: if Mix 1 read or forwarding stalls for more than 300 ms, or the playback AudioTrack
 * cannot be rebuilt within the bounded retry budget, the server releases AudioTrack/AudioRecords,
 * attempts to unregister policies, and exits so AudioService binderDied cleanup restores the
 * original system route. A dead playback AudioTrack is rebuilt automatically (up to 5 attempts).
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
    private static final int MAX_TRACK_REBUILDS = 5;
    private static final long STATS_FIRST_DELAY_MS = 500;
    private static final long STATS_INTERVAL_MS = 1000;
    private static final int USAGE_VOICE_COMMUNICATION = AudioAttributes.USAGE_VOICE_COMMUNICATION;
    private static final int[] NON_VOICE_USAGES = {4, 11, 12, 13, 16, 14, 1, 5, 10, 6, 0, 3};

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
    private final AtomicBoolean rebuildRequested = new AtomicBoolean(false);
    private final AtomicBoolean playbackReady = new AtomicBoolean(false);
    private final Object playbackLock = new Object();
    private volatile String rebuildRequestReason;
    private final ArrayBlockingQueue<byte[]> mix1ForwardQueue = new ArrayBlockingQueue<>(QUEUE_CAPACITY);
    private final ArrayBlockingQueue<byte[]> mix2ForwardQueue = new ArrayBlockingQueue<>(QUEUE_CAPACITY);
    private final ArrayBlockingQueue<byte[]> playbackQueue = new ArrayBlockingQueue<>(QUEUE_CAPACITY);
    private final List<Object> policies = new ArrayList<>();
    private final List<AudioRecord> records = new ArrayList<>();
    private volatile AudioTrack playbackTrack;
    private volatile LocalServerSocket serverSocket;
    private volatile LocalSocket clientSocket;
    private Context shellContext;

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

        serverSocket = new LocalServerSocket("scrcpy_" + scid);
        log("LISTENING scrcpy_" + scid);
        LocalSocket accepted = serverSocket.accept();
        clientSocket = accepted;
        log("CLIENT_CONNECTED");

        // Register and start Mix2 (non-voice) first, then Mix1 (voice). Both AudioRecords
        // must be recording before any playback track exists so the AudioPolicy/AudioFlinger
        // route reconfiguration cannot kill a freshly created low-latency AudioTrack.
        Object policy2 = registerPolicy("mix2_media", buildMix(false));
        Object policy1 = registerPolicy("mix1_voice", buildMix(true));
        policies.add(policy2);
        policies.add(policy1);
        Object mix2 = lastBuiltMix(false);
        Object mix1 = lastBuiltMix(true);
        AudioRecord record2 = createSink(policy2, mix2, "mix2");
        AudioRecord record1 = createSink(policy1, mix1, "mix1");
        records.add(record2);
        records.add(record1);

        long now = System.currentTimeMillis();
        lastMix1ReadMs.set(now);
        lastMix2ReadMs.set(now);
        lastPlaybackWriteMs.set(now);
        lastForwardWriteMs.set(now);
        startupGraceUntilMs.set(now + STARTUP_GRACE_MS);
        playbackGraceUntilMs.set(now + STARTUP_GRACE_MS);
        record2.startRecording();
        record1.startRecording();
        if (record1.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING
                || record2.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
            throw new IllegalStateException("AudioRecord did not enter RECORDING state");
        }
        log("RECORDERS_STARTED mix1State=" + record1.getRecordingState() + " mix2State=" + record2.getRecordingState());

        OutputStream output = accepted.getOutputStream();
        startThread("ia-mix1-read", () -> readLoop(record1, "mix1"));
        startThread("ia-mix2-read", () -> readLoop(record2, "mix2"));
        startThread("ia-forward", () -> forwardLoop(output));
        startThread("ia-watchdog", this::watchdogLoop);
        startThread("ia-stats", this::statsLoop);

        log("ROUTE_SETTLE_BEGIN ms=" + ROUTE_SETTLE_MS);
        sleepWhileRunning(ROUTE_SETTLE_MS);
        if (!running.get()) {
            cleanupAndExit();
            return;
        }
        playbackQueue.clear();
        playbackTrack = createInitialPlaybackTrack();
        if (playbackTrack == null) {
            cleanupAndExit();
            return;
        }
        long playbackReadyAt = System.currentTimeMillis();
        lastPlaybackWriteMs.set(playbackReadyAt);
        playbackGraceUntilMs.set(playbackReadyAt + STARTUP_GRACE_MS);
        playbackQueue.clear();
        playbackReady.set(true);
        startThread("ia-playback", this::playbackLoop);
        log("READY soft_passthrough=true playbackTrackRebuilds=" + trackRebuilds.get());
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

    private volatile String shutdownReason;

    private Object lastMix1Mix;
    private Object lastMix2Mix;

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

    private void readLoop(AudioRecord record, String name) {
        byte[] buffer = new byte[CHUNK_BYTES];
        try {
            while (running.get()) {
                int read = record.read(buffer, 0, buffer.length, AudioRecord.READ_BLOCKING);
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
                    if (playbackReady.get()) {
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
            if (running.get()) failSafe(name + "_read_exception_" + error);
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
                chunk = playbackQueue.poll(100, java.util.concurrent.TimeUnit.MILLISECONDS);
            } catch (InterruptedException ignored) {
                continue;
            }
            if (chunk == null) continue;
            if (!running.get()) return;
            AudioTrack track = playbackTrack;
            if (track == null) {
                if (rebuildRequested.get()) {
                    String pending = rebuildRequestReason == null ? "requested" : rebuildRequestReason;
                    if (!rebuildPlaybackTrack(null, pending)) return;
                }
                continue;
            }
            int offset = 0;
            String failure = null;
            while (offset < chunk.length && running.get()) {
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
                    playbackTrack = fresh;
                    rebuildRequested.set(false);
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

    private static String describeError(Throwable error) {
        return error.getClass().getSimpleName() + ":" + error.getMessage();
    }

    private void forwardLoop(OutputStream output) {
        byte[] mixed = new byte[CHUNK_BYTES];
        byte[] silence = new byte[CHUNK_BYTES];
        try {
            while (running.get()) {
                byte[] a = mix1ForwardQueue.take();
                byte[] b = mix2ForwardQueue.poll();
                if (b == null) b = silence;
                if (!running.get()) return;
                mixPcm(a, b, mixed);
                output.write(mixed);
                output.flush();
                lastForwardWriteMs.set(System.currentTimeMillis());
                socketBytes.addAndGet(mixed.length);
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
                long mix1Age = now - lastMix1ReadMs.get();
                long mix2Age = now - lastMix2ReadMs.get();
                long playAge = now - lastPlaybackWriteMs.get();
                long forwardAge = now - lastForwardWriteMs.get();
                if (mix1Age > WATCHDOG_STALL_MS) {
                    failSafe("watchdog_mix1_read_stall_" + mix1Age + "ms");
                    return;
                }
                if (mix2Age > WATCHDOG_STALL_MS) {
                    failSafe("watchdog_mix2_read_stall_" + mix2Age + "ms");
                    return;
                }
                if (forwardAge > WATCHDOG_STALL_MS) {
                    failSafe("watchdog_forward_write_stall_" + forwardAge + "ms");
                    return;
                }
                if (playAge > WATCHDOG_STALL_MS) {
                    if (now < playbackGraceUntilMs.get()) continue;
                    if (rebuildRequested.get()) {
                        failSafe("watchdog_playback_rebuild_stuck_" + playAge + "ms");
                        return;
                    }
                    if (trackRebuilds.get() < MAX_TRACK_REBUILDS) {
                        requestPlaybackRebuild("watchdog_playback_write_stall_" + playAge + "ms");
                        continue;
                    }
                    failSafe("watchdog_playback_write_stall_" + playAge + "ms");
                    return;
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
        log("STATS kind=" + kind + " t=" + tSeconds + "s m1Frames=" + mix1Frames.get() + " m1Peak=" + mix1Peak.get()
                + " m1Nonzero=" + mix1Nonzero.get() + " m2Frames=" + mix2Frames.get()
                + " m2Peak=" + mix2Peak.get() + " m2Nonzero=" + mix2Nonzero.get()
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
        log("STATS_FINAL reason=" + reason + " m1Frames=" + mix1Frames.get() + " m1Peak=" + mix1Peak.get()
                + " m1Nonzero=" + mix1Nonzero.get() + " m2Frames=" + mix2Frames.get()
                + " m2Peak=" + mix2Peak.get() + " m2Nonzero=" + mix2Nonzero.get()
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
            AudioTrack track = playbackTrack;
            playbackTrack = null;
            if (track != null) {
                releasePlaybackTrack(track);
            }
        } catch (Throwable ignored) { }
        for (AudioRecord record : records) {
            try { record.stop(); } catch (Throwable ignored) { }
            try { record.release(); } catch (Throwable ignored) { }
        }
        for (Object policy : policies) {
            boolean unregistered = false;
            try {
                Class<?> audioPolicyClass = Class.forName("android.media.audiopolicy.AudioPolicy");
                Method unregister = AudioManager.class.getDeclaredMethod("unregisterAudioPolicyAsyncStatic", audioPolicyClass);
                unregister.setAccessible(true);
                unregister.invoke(null, policy);
                log("POLICY_UNREGISTERED method=asyncStatic");
                unregistered = true;
            } catch (Throwable error) {
                Throwable cause = error instanceof java.lang.reflect.InvocationTargetException && error.getCause() != null ? error.getCause() : error;
                log("POLICY_UNREGISTER_ASYNC_STATIC_FAILED " + cause.getClass().getSimpleName() + ":" + cause.getMessage());
            }
            if (!unregistered) {
                try {
                    AudioManager audioManager = (AudioManager) shellContext.getSystemService(Context.AUDIO_SERVICE);
                    Method unregister = AudioManager.class.getMethod("unregisterAudioPolicy", Class.forName("android.media.audiopolicy.AudioPolicy"));
                    unregister.invoke(audioManager, policy);
                    log("POLICY_UNREGISTERED method=instance");
                } catch (Throwable error) {
                    Throwable cause = error instanceof java.lang.reflect.InvocationTargetException && error.getCause() != null ? error.getCause() : error;
                    log("POLICY_UNREGISTER_FALLBACK reason=" + cause.getClass().getSimpleName() + ":" + cause.getMessage());
                }
            }
        }
        if (!policies.isEmpty()) {
            try { Thread.sleep(80); } catch (InterruptedException ignored) { }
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
