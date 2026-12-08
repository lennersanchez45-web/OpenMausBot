package com.lennersanchez.mausbotandroid;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

public final class MainActivity extends Activity implements RuntimeState.Listener {
    private WebView webView;
    private LinearLayout statusPanel;
    private ProgressBar progress;
    private TextView statusText;
    private TextView diagnosticText;
    private Button retryButton;
    private Button copyButton;
    private boolean panelLoaded;
    private String lastDiagnostic = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.rgb(16, 20, 24));

        webView = new WebView(this);
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        webView.setWebViewClient(new WebViewClient());
        webView.setWebChromeClient(new WebChromeClient());
        webView.setVisibility(View.INVISIBLE);
        root.addView(webView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        statusPanel = new LinearLayout(this);
        statusPanel.setOrientation(LinearLayout.VERTICAL);
        statusPanel.setGravity(Gravity.CENTER_HORIZONTAL);
        statusPanel.setPadding(40, 56, 40, 40);

        progress = new ProgressBar(this);
        statusPanel.addView(progress);

        statusText = new TextView(this);
        statusText.setText(R.string.starting);
        statusText.setTextColor(Color.WHITE);
        statusText.setTextSize(18);
        statusText.setGravity(Gravity.CENTER);
        statusText.setPadding(0, 24, 0, 16);
        statusPanel.addView(statusText);

        diagnosticText = new TextView(this);
        diagnosticText.setTextColor(Color.rgb(190, 205, 215));
        diagnosticText.setTextSize(12);
        diagnosticText.setTypeface(Typeface.MONOSPACE);
        diagnosticText.setTextIsSelectable(true);
        ScrollView diagnosticScroll = new ScrollView(this);
        diagnosticScroll.addView(diagnosticText);
        statusPanel.addView(diagnosticScroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        retryButton = new Button(this);
        retryButton.setText(R.string.retry);
        retryButton.setVisibility(View.GONE);
        retryButton.setOnClickListener(view -> startRuntime());
        statusPanel.addView(retryButton);

        copyButton = new Button(this);
        copyButton.setText(R.string.copy_diagnostic);
        copyButton.setVisibility(View.GONE);
        copyButton.setOnClickListener(view -> {
            ClipboardManager clipboard =
                    (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard != null) {
                clipboard.setPrimaryClip(
                        ClipData.newPlainText("MausBot diagnostic", lastDiagnostic));
                Toast.makeText(this, R.string.diagnostic_copied, Toast.LENGTH_SHORT).show();
            }
        });
        statusPanel.addView(copyButton);

        root.addView(statusPanel, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        setContentView(root);

        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }

        RuntimeState.addListener(this);
        startRuntime();
    }

    @Override
    protected void onResume() {
        super.onResume();
        RuntimeState.Phase phase = RuntimeState.snapshot().phase;
        if (phase == RuntimeState.Phase.IDLE || phase == RuntimeState.Phase.STOPPED) {
            startRuntime();
        }
    }

    private void startRuntime() {
        panelLoaded = false;
        try {
            RuntimeService.start(this);
        } catch (Exception error) {
            RuntimeState.set(RuntimeState.Phase.ERROR,
                    "No se pudo arrancar el servicio: " + error, null, "");
        }
    }

    @Override
    protected void onDestroy() {
        RuntimeState.removeListener(this);
        if (webView != null) {
            webView.destroy();
        }
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()
                && webView.getVisibility() == View.VISIBLE) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    public void onState(RuntimeState.Snapshot snapshot) {
        runOnUiThread(() -> {
            lastDiagnostic = snapshot.diagnostic();
            if (snapshot.phase == RuntimeState.Phase.READY) {
                statusPanel.setVisibility(View.GONE);
                webView.setVisibility(View.VISIBLE);
                if (!panelLoaded) {
                    panelLoaded = true;
                    webView.loadUrl(RuntimeService.PANEL_URL);
                }
                return;
            }
            statusPanel.setVisibility(View.VISIBLE);
            webView.setVisibility(View.INVISIBLE);
            boolean failed = snapshot.phase == RuntimeState.Phase.ERROR
                    || snapshot.phase == RuntimeState.Phase.STOPPED;
            progress.setVisibility(failed ? View.GONE : View.VISIBLE);
            statusText.setText(snapshot.detail.isEmpty()
                    ? getString(R.string.starting)
                    : snapshot.detail);
            diagnosticText.setText(lastDiagnostic);
            retryButton.setVisibility(failed ? View.VISIBLE : View.GONE);
            copyButton.setVisibility(
                    snapshot.logTail.isEmpty() && !failed ? View.GONE : View.VISIBLE);
        });
    }
}
