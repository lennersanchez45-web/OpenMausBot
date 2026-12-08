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
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

public final class RuntimeService extends Service {
    static final String PANEL_URL = "http://127.0.0.1:8799/";
    private static final String TAG = "MausBotRuntime";
    private static final String CHANNEL_ID = "runtime";
    private static final int NOTIFICATION_ID = 8799;
    private static final int MAX_RESTARTS = 5;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile Process process;
    private volatile Thread worker;
    private PowerManager.WakeLock wakeLock;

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
        RuntimeState.set(RuntimeState.Phase.STOPPED, "Servicio detenido");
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
        while (running.get()) {
            try {
                RuntimeState.set(RuntimeState.Phase.BOOTSTRAPPING,
                        "Preparando el entorno interno…");
                File runtime = bootstrap.ensureRuntime();
                File node = nodeExecutable();
                if (!node.isFile()) {
                    throw new IOException(
                            "Node runtime missing: package jniLibs/arm64-v8a/libnode.so "
                                    + "(Android ARM64, Node >= 24) before building the APK.");
                }
                RuntimeState.set(RuntimeState.Phase.STARTING, "Arrancando el panel…");
                process = startNode(bootstrap, runtime, node);
                pumpOutput(process, bootstrap.logFile());
                boolean ready = waitForHealth(process);
                if (ready) {
                    RuntimeState.set(RuntimeState.Phase.READY, PANEL_URL);
                    updateNotification("Panel listo en este teléfono");
                    restarts = 0;
                }
                int exitCode = process.waitFor();
                if (!running.get()) {
                    break;
                }
                restarts++;
                String message = "El proceso interno terminó (código " + exitCode + ")";
                Log.w(TAG, message);
                if (restarts > MAX_RESTARTS) {
                    RuntimeState.set(RuntimeState.Phase.ERROR,
                            message + ". Revisá los registros y tocá Reintentar.");
                    break;
                }
                RuntimeState.set(RuntimeState.Phase.STARTING,
                        message + ". Reintentando (" + restarts + "/" + MAX_RESTARTS + ")…");
                Thread.sleep(Math.min(30_000L, 2_000L * restarts));
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception error) {
                Log.e(TAG, "Runtime failed", error);
                RuntimeState.set(RuntimeState.Phase.ERROR,
                        error.getMessage() == null ? error.toString() : error.getMessage());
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
        stopSelf();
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
        Map<String, String> env = builder.environment();
        String nativeDir = getApplicationInfo().nativeLibraryDir;
        env.put("HOME", home.getAbsolutePath());
        env.put("TMPDIR", getCacheDir().getAbsolutePath());
        env.put("PATH", new File(runtime, "bin").getAbsolutePath() + ":" + nativeDir + ":/system/bin");
        env.put("LD_LIBRARY_PATH", nativeDir);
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
        return builder.start();
    }

    private void pumpOutput(Process current, File logFile) {
        Thread pump = new Thread(() -> {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                    current.getInputStream(), StandardCharsets.UTF_8));
                 FileWriter log = new FileWriter(logFile, true)) {
                String line;
                while ((line = reader.readLine()) != null) {
                    Log.i(TAG, line);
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
        long deadline = System.currentTimeMillis() + 120_000L;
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
