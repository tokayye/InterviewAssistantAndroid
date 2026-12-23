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
 * Fail-safe: if Mix 1 read or AudioTrack write stalls for more than 300 ms or errors, the server
 * releases AudioTrack/AudioRecords, attempts to unregister policies, and exits so AudioService
 * binderDied cleanup restores the original system route.
 */
public final class SoftPassthroughServer {
    private static final int SAMPLE_RATE = 48000;
    private static final int CHANNELS = 2;
    private static final int BYTES_PER_FRAME = CHANNELS * 2;
    private static final int CHUNK_BYTES = SAMPLE_RATE * BYTES_PER_FRAME / 50; // 20 ms = 3840 bytes
    private static final int QUEUE_CAPACITY = 16;
    private static final long WATCHDOG_STALL_MS = 300;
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
        for (String arg : args) {
            if (arg.startsWith("scid=")) scid = arg.substring(5);
        }
        if (scid == null || !scid.matches("[0-9a-f]{8}")) {
            throw new IllegalArgumentException("Missing or invalid scid argument");
        }
        int myUid = Process.myUid();
        if (myUid != 2000) {
            throw new IllegalStateException("Capture server must run as shell uid 2000, got " + myUid);
        }
        log("START uid=" + myUid + " scid=" + scid + " sdk=" + android.os.Build.VERSION.SDK_INT);
        shellContext = createShellContext();

        serverSocket = new LocalServerSocket("scrcpy_" + scid);
        log("LISTENING scrcpy_" + scid);
        LocalSocket accepted = serverSocket.accept();
        clientSocket = accepted;
        log("CLIENT_CONNECTED");

        Object policy1 = registerPolicy("mix1_voice", buildMix(true));
        Object policy2 = registerPolicy("mix2_media", buildMix(false));
        policies.add(policy1);
        policies.add(policy2);
        Object mix1 = lastBuiltMix(true);
        Object mix2 = lastBuiltMix(false);
        AudioRecord record1 = createSink(policy1, mix1, "mix1");
        AudioRecord record2 = createSink(policy2, mix2, "mix2");
        records.add(record1);
        records.add(record2);

        playbackTrack = createPlaybackTrack();
        playbackTrack.play();
        log("PLAYBACK_TRACK state=" + playbackTrack.getState() + " playState=" + playbackTrack.getPlayState()
                + " bufferBytes=" + playbackTrack.getBufferSizeInFrames() * BYTES_PER_FRAME);

        long now = System.currentTimeMillis();
        lastMix1ReadMs.set(now);
        lastMix2ReadMs.set(now);
        lastPlaybackWriteMs.set(now);
        lastForwardWriteMs.set(now);
        record1.startRecording();
        record2.startRecording();
        if (record1.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING
                || record2.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
            throw new IllegalStateException("AudioRecord did not enter RECORDING state");
        }
        log("RECORDERS_STARTED mix1State=" + record1.getRecordingState() + " mix2State=" + record2.getRecordingState());

        OutputStream output = accepted.getOutputStream();
        startThread("ia-mix1-read", () -> readLoop(record1, "mix1"));
        startThread("ia-mix2-read", () -> readLoop(record2, "mix2"));
        startThread("ia-playback", this::playbackLoop);
        startThread("ia-forward", () -> forwardLoop(output));
        startThread("ia-watchdog", this::watchdogLoop);
        startThread("ia-stats", this::statsLoop);
        log("READY soft_passthrough=true");
        while (running.get()) {
            Thread.sleep(50);
        }
        cleanupAndExit();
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
                    offerDropOldest(playbackQueue, chunk, playDropped);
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
        AudioTrack track = playbackTrack;
        try {
            while (running.get()) {
                byte[] chunk = playbackQueue.poll(100, java.util.concurrent.TimeUnit.MILLISECONDS);
                if (chunk == null) continue;
                if (!running.get()) return;
                int written = track.write(chunk, 0, chunk.length, AudioTrack.WRITE_BLOCKING);
                if (written < 0) {
                    failSafe("playback_write_error_" + written);
                    return;
                }
                if (written != chunk.length) {
                    failSafe("playback_short_write_" + written + "_of_" + chunk.length);
                    return;
                }
                lastPlaybackWriteMs.set(System.currentTimeMillis());
                playBytes.addAndGet(written);
            }
        } catch (Throwable error) {
            if (running.get()) failSafe("playback_exception_" + error);
        }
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
                if (playAge > WATCHDOG_STALL_MS) {
                    failSafe("watchdog_playback_write_stall_" + playAge + "ms");
                    return;
                }
                if (forwardAge > WATCHDOG_STALL_MS) {
                    failSafe("watchdog_forward_write_stall_" + forwardAge + "ms");
                    return;
                }
            }
        } catch (Throwable error) {
            if (running.get()) failSafe("watchdog_exception_" + error);
        }
    }

    private void statsLoop() {
        long start = System.currentTimeMillis();
        try {
            while (running.get()) {
                Thread.sleep(1000);
                long t = (System.currentTimeMillis() - start) / 1000;
                AudioTrack track = playbackTrack;
                long bufferedFrames = Math.max(0, playBytes.get() / BYTES_PER_FRAME - (track == null ? 0 : track.getPlaybackHeadPosition()));
                log("STATS t=" + t + "s m1Frames=" + mix1Frames.get() + " m1Peak=" + mix1Peak.get()
                        + " m1Nonzero=" + mix1Nonzero.get() + " m2Frames=" + mix2Frames.get()
                        + " m2Peak=" + mix2Peak.get() + " m2Nonzero=" + mix2Nonzero.get()
                        + " playBytes=" + playBytes.get() + " socketBytes=" + socketBytes.get()
                        + " dropMix1=" + mix1Dropped.get() + " dropMix2=" + mix2Dropped.get()
                        + " dropPlay=" + playDropped.get()
                        + " playState=" + (track == null ? -1 : track.getPlayState())
                        + " head=" + (track == null ? -1 : track.getPlaybackHeadPosition())
                        + " bufferedFrames=" + bufferedFrames
                        + " bufferedMs=" + (bufferedFrames * 1000L / SAMPLE_RATE)
                        + " queueDepth=" + playbackQueue.size());
                mix1Peak.set(0);
                mix2Peak.set(0);
            }
        } catch (Throwable ignored) {
        }
    }

    private void failSafe(String reason) {
        if (!shutdownStarted.compareAndSet(false, true)) return;
        shutdownReason = reason;
        running.set(false);
        log("FAILSAFE_TRIGGERED reason=" + reason);
    }

    private void cleanupAndExit() {
        String reason = shutdownReason == null ? "stopped" : shutdownReason;
        try {
            AudioTrack track = playbackTrack;
            if (track != null) {
                try { track.stop(); } catch (Throwable ignored) { }
                try { track.release(); } catch (Throwable ignored) { }
                log("PLAYBACK_TRACK_RELEASED");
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
