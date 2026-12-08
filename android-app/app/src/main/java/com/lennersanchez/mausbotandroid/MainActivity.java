package com.lennersanchez.mausbotandroid;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.graphics.Color;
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
import android.widget.TextView;

public final class MainActivity extends Activity implements RuntimeState.Listener {
    private WebView webView;
    private LinearLayout statusPanel;
    private TextView statusText;
    private Button retryButton;
    private boolean panelLoaded;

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
        statusPanel.setGravity(Gravity.CENTER);
        statusPanel.setPadding(48, 48, 48, 48);

        ProgressBar progress = new ProgressBar(this);
        statusPanel.addView(progress);

        statusText = new TextView(this);
        statusText.setText(R.string.starting);
        statusText.setTextColor(Color.WHITE);
        statusText.setTextSize(17);
        statusText.setGravity(Gravity.CENTER);
        statusPanel.addView(statusText);

        retryButton = new Button(this);
        retryButton.setText(R.string.retry);
        retryButton.setVisibility(View.GONE);
        retryButton.setOnClickListener(view -> {
            panelLoaded = false;
            RuntimeService.start(this);
        });
        statusPanel.addView(retryButton);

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
        RuntimeService.start(this);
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
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    public void onState(RuntimeState.Phase phase, String detail) {
        runOnUiThread(() -> {
            if (phase == RuntimeState.Phase.READY) {
                statusPanel.setVisibility(View.GONE);
                webView.setVisibility(View.VISIBLE);
                if (!panelLoaded) {
                    panelLoaded = true;
                    webView.loadUrl(RuntimeService.PANEL_URL);
                }
                return;
            }
            statusPanel.setVisibility(View.VISIBLE);
            statusText.setText(detail == null || detail.isEmpty()
                    ? getString(R.string.starting)
                    : detail);
            retryButton.setVisibility(
                    phase == RuntimeState.Phase.ERROR ? View.VISIBLE : View.GONE);
        });
    }
}
