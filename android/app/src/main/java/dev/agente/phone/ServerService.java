package dev.agente.phone;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Mantiene vivo el servidor Node dentro de la app.
 *
 * Android no garantiza procesos eternos: el servicio en primer plano sube la
 * prioridad, el wake lock evita la suspensión con la pantalla apagada y el bucle
 * de abajo vuelve a arrancar el servidor con espera creciente si se cae.
 */
public class ServerService extends Service {
    public static final String ACTION_START = "dev.agente.phone.START";
    public static final String ACTION_STOP = "dev.agente.phone.STOP";

    private static final String CHANNEL = "server";
    private static final int NOTIFICATION_ID = 1;
    private static final int MAX_BACKOFF_MS = 60_000;

    private volatile boolean stopping = false;
    private volatile Process process;
    private Thread worker;
    private PowerManager.WakeLock wakeLock;

    public static void start(Context context) {
        Intent intent = new Intent(context, ServerService.class).setAction(ACTION_START);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent);
        else context.startService(intent);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopEverything();
            return START_NOT_STICKY;
        }
        startForeground(NOTIFICATION_ID, notification("Iniciando el servidor…"));
        if (worker == null || !worker.isAlive()) {
            stopping = false;
            acquireWakeLock();
            worker = new Thread(this::runLoop, "omb-server");
            worker.start();
        }
        return START_STICKY;
    }

    private void runLoop() {
        int backoff = 2_000;
        while (!stopping) {
            long started = System.currentTimeMillis();
            try {
                Runtime.stage(this);
                log("arrancando el servidor en el puerto " + Runtime.PORT);
                ProcessBuilder builder = new ProcessBuilder(
                        Runtime.node(this).getAbsolutePath(),
                        Runtime.server(this).getAbsolutePath(),
                        "serve",
                        "--port", String.valueOf(Runtime.PORT),
                        "--data-dir", Runtime.dataDir(this).getAbsolutePath(),
                        "--no-pair"
                );
                builder.environment().put("HOME", Runtime.home(this).getAbsolutePath());
                builder.environment().put("TMPDIR", getCacheDir().getAbsolutePath());
                // El binario de Node viene compilado buscando sus .so en una ruta de
                // Termux que aquí no existe; esta variable se consulta antes.
                builder.environment().put("LD_LIBRARY_PATH", Runtime.nodeLibDir(this).getAbsolutePath());
                builder.environment().put("NODE_OPTIONS", "--max-old-space-size=768");
                builder.redirectErrorStream(true);
                process = builder.start();
                pump(process);
                int code = process.waitFor();
                process = null;
                if (stopping) break;
                long ran = System.currentTimeMillis() - started;
                if (ran >= 120_000) backoff = 2_000;
                log("el servidor salió con código " + code + " tras " + (ran / 1000) + " s; reintento en " + (backoff / 1000) + " s");
            } catch (IOException error) {
                log("no pude arrancar el servidor: " + error.getMessage());
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                break;
            }
            try {
                Thread.sleep(backoff);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                break;
            }
            backoff = Math.min(backoff * 2, MAX_BACKOFF_MS);
        }
        log("servidor detenido");
    }

    /** Copia la salida del servidor al log de la app y a logcat. */
    private void pump(Process running) throws IOException {
        File log = Runtime.logFile(this);
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(running.getInputStream(), StandardCharsets.UTF_8));
             OutputStream out = new FileOutputStream(log, true)) {
            String line;
            while ((line = reader.readLine()) != null) {
                String stamped = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date()) + " " + line + "\n";
                out.write(stamped.getBytes(StandardCharsets.UTF_8));
                android.util.Log.i("omb-server", line);
            }
        }
    }

    private void log(String message) {
        android.util.Log.i("omb-server", message);
        try (OutputStream out = new FileOutputStream(Runtime.logFile(this), true)) {
            String stamped = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date()) + " " + message + "\n";
            out.write(stamped.getBytes(StandardCharsets.UTF_8));
        } catch (IOException ignored) {
            // el log es una ayuda, no un requisito para servir
        }
    }

    private void acquireWakeLock() {
        PowerManager manager = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (manager == null) return;
        wakeLock = manager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "agente:servidor");
        wakeLock.setReferenceCounted(false);
        wakeLock.acquire();
    }

    private void stopEverything() {
        stopping = true;
        if (process != null) process.destroy();
        if (worker != null) worker.interrupt();
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager == null) return;
        NotificationChannel channel = new NotificationChannel(CHANNEL, "Servidor", NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("Estado del servidor de agentes");
        channel.setShowBadge(false);
        manager.createNotificationChannel(channel);
    }

    private Notification notification(String text) {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent openIntent = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE);
        Intent stop = new Intent(this, ServerService.class).setAction(ACTION_STOP);
        PendingIntent stopIntent = PendingIntent.getService(this, 1, stop, PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL)
                : new Notification.Builder(this);
        return builder
                .setContentTitle("Agente")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.stat_sys_upload_done)
                .setOngoing(true)
                .setContentIntent(openIntent)
                .addAction(new Notification.Action.Builder(null, "Detener", stopIntent).build())
                .build();
    }

    @Override
    public void onDestroy() {
        stopping = true;
        if (process != null) process.destroy();
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
