package dev.agente.phone;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.View;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * La única pantalla: el panel del agente, servido por el servidor que corre en
 * este mismo teléfono. Arranca el servicio, espera a que responda y empareja el
 * WebView la primera vez para que la sesión quede guardada.
 */
public class MainActivity extends Activity {
    private static final Pattern PAIR_LINK = Pattern.compile("http://127\\.0\\.0\\.1:" + Runtime.PORT + "/pair#code=[A-Za-z0-9-]+");

    private WebView webView;
    private LinearLayout statusPanel;
    private TextView statusText;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        webView = new WebView(this);
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setUserAgentString(settings.getUserAgentString() + " AgenteAndroid/0.1");
        webView.setWebViewClient(new WebViewClient());
        webView.setVisibility(View.GONE);

        statusPanel = new LinearLayout(this);
        statusPanel.setOrientation(LinearLayout.VERTICAL);
        statusPanel.setPadding(48, 160, 48, 48);
        statusText = new TextView(this);
        statusText.setText("Iniciando el agente…");
        statusText.setTextSize(16);
        Button retry = new Button(this);
        retry.setText("Reintentar");
        retry.setOnClickListener(view -> {
            statusText.setText("Iniciando el agente…");
            ServerService.start(this);
            waitForServer();
        });
        Button battery = new Button(this);
        battery.setText("Permitir ejecución en segundo plano");
        battery.setOnClickListener(view -> askBatteryExemption());
        statusPanel.addView(statusText);
        statusPanel.addView(retry);
        statusPanel.addView(battery);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.addView(statusPanel, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT));
        root.addView(webView, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT));
        setContentView(root);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }

        ServerService.start(this);
        waitForServer();
    }

    /** Sondea /api/health hasta que el servidor responde, y entonces muestra el panel. */
    private void waitForServer() {
        new Thread(() -> {
            boolean ready = false;
            for (int attempt = 0; attempt < 120 && !ready; attempt++) {
                ready = healthy();
                if (!ready) {
                    try {
                        Thread.sleep(1000);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
            }
            final boolean up = ready;
            runOnUiThread(() -> {
                if (up) {
                    statusPanel.setVisibility(View.GONE);
                    webView.setVisibility(View.VISIBLE);
                    openPanel();
                } else {
                    statusText.setText("El servidor no respondió. Revisá el registro en la app o tocá Reintentar.");
                }
            });
        }, "omb-health").start();
    }

    private boolean healthy() {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL("http://127.0.0.1:" + Runtime.PORT + "/api/health").openConnection();
            connection.setConnectTimeout(1500);
            connection.setReadTimeout(1500);
            return connection.getResponseCode() == 200;
        } catch (IOException error) {
            return false;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private void openPanel() {
        SharedPreferences preferences = getSharedPreferences("agente", Context.MODE_PRIVATE);
        String base = "http://127.0.0.1:" + Runtime.PORT + "/";
        if (!preferences.getBoolean("paired", false)) {
            String link = pair();
            if (link != null) {
                preferences.edit().putBoolean("paired", true).apply();
                webView.loadUrl(link);
                return;
            }
        }
        webView.loadUrl(base);
    }

    /** Pide un código de emparejamiento al propio servidor y devuelve el enlace que lo canjea. */
    private String pair() {
        try {
            ProcessBuilder builder = new ProcessBuilder(
                    Runtime.node(this).getAbsolutePath(),
                    Runtime.server(this).getAbsolutePath(),
                    "pair",
                    "--port", String.valueOf(Runtime.PORT),
                    "--phone", "android",
                    "--label", "Este teléfono"
            );
            builder.environment().put("HOME", Runtime.home(this).getAbsolutePath());
            builder.environment().put("LD_LIBRARY_PATH", Runtime.nodeLibDir(this).getAbsolutePath());
            builder.redirectErrorStream(true);
            Process pairing = builder.start();
            StringBuilder output = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(pairing.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    output.append(line).append('\n');
                    Matcher matcher = PAIR_LINK.matcher(line);
                    if (matcher.find()) return matcher.group();
                }
            }
            pairing.waitFor();
            android.util.Log.w("omb-pair", "sin enlace de emparejamiento:\n" + output);
            return null;
        } catch (IOException | InterruptedException error) {
            android.util.Log.w("omb-pair", "no pude emparejar", error);
            return null;
        }
    }

    private void askBatteryExemption() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return;
        PowerManager manager = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (manager != null && manager.isIgnoringBatteryOptimizations(getPackageName())) {
            statusText.setText("Ya está exento de la optimización de batería.");
            return;
        }
        Intent intent = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName()));
        startActivity(intent);
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) webView.goBack();
        else super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        if (webView != null) {
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }
}
