package com.lennersanchez.mausbotandroid;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public final class RuntimeService extends Service {
    static final String PANEL_URL = "http://127.0.0.1:8799/";
    private static final String TAG = "MausBotRuntime";
    private static final String CHANNEL_ID = "runtime";
    private static final int NOTIFICATION_ID = 8799;
    private static final int MAX_RESTARTS = 3;
    private static final int MAX_LOG_LINES = 120;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile Process process;
    private volatile Thread worker;
    private PowerManager.WakeLock wakeLock;
    private final Deque<String> logTail = new ArrayDeque<>();
    private volatile Integer lastExitCode;

    static void start(Context context) {
        Intent intent = new Intent(context, RuntimeService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent);
        } else {
            context.startService(intent);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
        Notification notification = buildNotification("Encendiendo el entorno interno…");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
        PowerManager power = (PowerManager) getSystemService(POWER_SERVICE);
        if (power != null) {
            wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, TAG + ":runtime");
            wakeLock.setReferenceCounted(false);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (running.compareAndSet(false, true)) {
            worker = new Thread(this::supervise, "mausbot-runtime-supervisor");
            worker.start();
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running.set(false);
        Process current = process;
        if (current != null) {
            current.destroy();
        }
        Thread currentWorker = worker;
        if (currentWorker != null) {
            currentWorker.interrupt();
        }
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
        }
        if (RuntimeState.snapshot().phase != RuntimeState.Phase.ERROR) {
            publish(RuntimeState.Phase.STOPPED, "Servicio detenido");
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void supervise() {
        if (wakeLock != null && !wakeLock.isHeld()) {
            wakeLock.acquire();
        }
        BootstrapManager bootstrap = new BootstrapManager(this);
        int restarts = 0;
        boolean failed = false;
        while (running.get()) {
            try {
                publish(RuntimeState.Phase.BOOTSTRAPPING,
                        "Preparando el entorno interno…");
                File runtime = bootstrap.ensureRuntime();
                appendLog("runtime listo: " + runtime.getAbsolutePath());
                File node = nodeExecutable();
                if (!node.isFile()) {
                    throw new IOException(
                            "Node runtime missing: " + node.getAbsolutePath()
                                    + " (nativeLibraryDir=" + getApplicationInfo().nativeLibraryDir + ")");
                }
                publish(RuntimeState.Phase.STARTING, "Probando Node interno…");
                preflightNode(bootstrap, node);
                publish(RuntimeState.Phase.STARTING, "Arrancando el panel…");
                process = startNode(bootstrap, runtime, node);
                pumpOutput(process, bootstrap.logFile());
                boolean ready = waitForHealth(process);
                if (ready) {
                    publish(RuntimeState.Phase.READY, PANEL_URL);
                    updateNotification("Panel listo en este teléfono");
                    restarts = 0;
                } else if (process.isAlive()) {
                    appendLog("healthcheck timeout: el panel no respondió en 90 s; deteniendo Node");
                    process.destroy();
                    if (!process.waitFor(5, TimeUnit.SECONDS)) {
                        process.destroyForcibly();
                    }
                }
                int exitCode = process.waitFor();
                lastExitCode = exitCode;
                appendLog("Node terminó con exit code " + exitCode);
                if (!running.get()) {
                    break;
                }
                restarts++;
                String message = ready
                        ? "El panel se cerró (código " + exitCode + ")"
                        : "Node no levantó el panel (código " + exitCode + ")";
                Log.w(TAG, message);
                if (restarts > MAX_RESTARTS) {
                    failed = true;
                    publish(RuntimeState.Phase.ERROR,
                            message + ". Tocá Reintentar o copiá el diagnóstico.");
                    updateNotification("Error al arrancar: revisá la app");
                    break;
                }
                publish(RuntimeState.Phase.STARTING,
                        message + ". Reintentando (" + restarts + "/" + MAX_RESTARTS + ")…");
                Thread.sleep(Math.min(15_000L, 2_000L * restarts));
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception error) {
                Log.e(TAG, "Runtime failed", error);
                appendLog("error de arranque: " + error);
                restarts++;
                if (running.get() && restarts <= MAX_RESTARTS) {
                    publish(RuntimeState.Phase.STARTING,
                            "Error de arranque: " + messageOf(error)
                                    + ". Reintentando (" + restarts + "/" + MAX_RESTARTS + ")…");
                    try {
                        Thread.sleep(Math.min(15_000L, 2_000L * restarts));
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                    continue;
                }
                failed = true;
                publish(RuntimeState.Phase.ERROR,
                        "Error de arranque: " + messageOf(error)
                                + ". Tocá Reintentar o copiá el diagnóstico.");
                updateNotification("Error al arrancar: revisá la app");
                break;
            } finally {
                Process current = process;
                if (current != null && current.isAlive() && !running.get()) {
                    current.destroy();
                }
                process = null;
            }
        }
        running.set(false);
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
        }
        if (!failed) {
            stopSelf();
        }
    }

    private void preflightNode(BootstrapManager bootstrap, File node) throws Exception {
        ProcessBuilder builder = new ProcessBuilder(node.getAbsolutePath(), "--version");
        builder.redirectErrorStream(true);
        applyEnvironment(builder, bootstrap, bootstrap.runtimeDir());
        Process probe = builder.start();
        StringBuilder output = new StringBuilder();
        Thread reader = new Thread(() -> {
            try (BufferedReader in = new BufferedReader(new InputStreamReader(
                    probe.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = in.readLine()) != null) {
                    synchronized (output) {
                        output.append(line).append('\n');
                    }
                    appendLog("node --version: " + line);
                }
            } catch (IOException ignored) {
            }
        }, "mausbot-node-preflight");
        reader.setDaemon(true);
        reader.start();
        if (!probe.waitFor(15, TimeUnit.SECONDS)) {
            probe.destroyForcibly();
            throw new IOException("Node interno no respondió a --version en 15 s");
        }
        reader.join(2_000L);
        lastExitCode = probe.exitValue();
        if (probe.exitValue() != 0) {
            throw new IOException("Node interno falló --version (código "
                    + probe.exitValue() + "): " + output.toString().trim());
        }
    }

    private static String messageOf(Exception error) {
        return error.getMessage() == null ? error.toString() : error.getMessage();
    }

    private void publish(RuntimeState.Phase phase, String detail) {
        RuntimeState.set(phase, detail, lastExitCode, logTailText());
    }

    private synchronized void appendLog(String line) {
        if (line == null) {
            return;
        }
        for (String part : line.split("\\R")) {
            logTail.addLast(part);
            while (logTail.size() > MAX_LOG_LINES) {
                logTail.removeFirst();
            }
        }
        RuntimeState.Snapshot current = RuntimeState.snapshot();
        if (current.phase != RuntimeState.Phase.READY) {
            RuntimeState.set(current.phase, current.detail, lastExitCode, logTailText());
        }
    }

    private synchronized String logTailText() {
        return String.join("\n", logTail);
    }

    private File nodeExecutable() {
        return new File(getApplicationInfo().nativeLibraryDir, "libnode.so");
    }

    private Process startNode(BootstrapManager bootstrap, File runtime, File node)
            throws IOException {
        File home = bootstrap.homeDir();
        File data = bootstrap.dataDir();
        File logs = bootstrap.logFile().getParentFile();
        mkdirs(home);
        mkdirs(data);
        if (logs != null) {
            mkdirs(logs);
        }

        File binDir = new File(runtime, "bin");
        mkdirs(binDir);
        File nodeLink = new File(binDir, "node");
        try {
            if (!nodeLink.exists()) {
                java.nio.file.Files.createSymbolicLink(
                        nodeLink.toPath(), node.toPath());
            }
        } catch (IOException | UnsupportedOperationException ignored) {
            // Subprocesses that spawn bare "node" will fail; the server
            // itself runs via the absolute libnode.so path either way.
        }

        ProcessBuilder builder = new ProcessBuilder(
                node.getAbsolutePath(),
                new File(runtime, bootstrap.entryPoint()).getAbsolutePath(),
                "serve", "--local",
                "--port", "8799",
                "--data-dir", data.getAbsolutePath());
        builder.directory(runtime);
        builder.redirectErrorStream(true);
        applyEnvironment(builder, bootstrap, runtime);
        return builder.start();
    }

    private void applyEnvironment(ProcessBuilder builder, BootstrapManager bootstrap,
                                  File runtime) throws IOException {
        File home = bootstrap.homeDir();
        File data = bootstrap.dataDir();
        File prefix = new File(getFilesDir(), "usr");
        File tmp = new File(getFilesDir(), "tmp");
        mkdirs(home);
        mkdirs(data);
        mkdirs(tmp);
        mkdirs(new File(prefix, "bin"));
        mkdirs(new File(prefix, "lib"));
        mkdirs(new File(prefix, "etc"));
        mkdirs(new File(prefix, "share"));
        mkdirs(new File(prefix, "tmp"));
        String nativeDir = getApplicationInfo().nativeLibraryDir;
        Map<String, String> env = builder.environment();
        env.put("HOME", home.getAbsolutePath());
        env.put("PREFIX", prefix.getAbsolutePath());
        env.put("TMPDIR", tmp.getAbsolutePath());
        env.put("XDG_CACHE_HOME", new File(home, ".cache").getAbsolutePath());
        env.put("XDG_CONFIG_HOME", new File(home, ".config").getAbsolutePath());
        env.put("XDG_DATA_HOME", new File(home, ".local/share").getAbsolutePath());
        env.put("PATH", new File(runtime, "bin").getAbsolutePath() + ":"
                + new File(prefix, "bin").getAbsolutePath() + ":" + nativeDir + ":/system/bin");
        env.put("LD_LIBRARY_PATH", nativeDir);
        env.put("LANG", "C.UTF-8");
        env.put("OMB_DATA_DIR", data.getAbsolutePath());
        env.put("OMB_HOST", "127.0.0.1");
        env.put("OMB_PORT", "8799");
        env.put("OMB_WEBHOOK_PORT", "8800");
        env.put("OMB_STATIC_DIR", new File(runtime, "ui").getAbsolutePath());
        env.put("OMB_SKILLS_DIR", new File(runtime, "skills").getAbsolutePath());
        env.put("OMB_PROFILE", "termux");
        env.put("OMB_RUNTIME", "android-apk");
        env.put("OMB_DISABLE_ELECTRON", "1");
        env.put("OMB_DISABLE_BROWSER", "1");
        env.put("OMB_DISABLE_CUA", "1");
        env.put("OMB_DISABLE_DUCKDB", "1");
        env.put("OMB_DISABLE_ENTERPRISE", "1");
    }

    private void pumpOutput(Process current, File logFile) {
        Thread pump = new Thread(() -> {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                    current.getInputStream(), StandardCharsets.UTF_8));
                 FileWriter log = new FileWriter(logFile, true)) {
                String line;
                while ((line = reader.readLine()) != null) {
                    Log.i(TAG, line);
                    appendLog(line);
                    log.write(line);
                    log.write('\n');
                    log.flush();
                }
            } catch (IOException error) {
                Log.w(TAG, "Log pump stopped", error);
            }
        }, "mausbot-runtime-log");
        pump.setDaemon(true);
        pump.start();
    }

    private boolean waitForHealth(Process current) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 90_000L;
        while (running.get() && current.isAlive()
                && System.currentTimeMillis() < deadline) {
            if (healthCheck()) {
                return true;
            }
            Thread.sleep(1_000L);
        }
        return healthCheck();
    }

    private boolean healthCheck() {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(PANEL_URL).openConnection();
            connection.setConnectTimeout(1_500);
            connection.setReadTimeout(1_500);
            connection.setInstanceFollowRedirects(false);
            int code = connection.getResponseCode();
            return code >= 200 && code < 500;
        } catch (IOException ignored) {
            return false;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static void mkdirs(File dir) throws IOException {
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("Cannot create directory " + dir);
        }
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager != null && manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(new NotificationChannel(
                    CHANNEL_ID, "Entorno interno", NotificationManager.IMPORTANCE_LOW));
        }
    }

    private Notification buildNotification(String text) {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pending = PendingIntent.getActivity(
                this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        return builder
                .setContentTitle("MausBot Android")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentIntent(pending)
                .setOngoing(true)
                .build();
    }

    private void updateNotification(String text) {
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager != null) {
            manager.notify(NOTIFICATION_ID, buildNotification(text));
        }
    }
}
