package com.deniz.capy;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.view.View;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONObject;
import org.vosk.Model;
import org.vosk.Recognizer;
import org.vosk.android.RecognitionListener;
import org.vosk.android.SpeechService;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import android.speech.tts.TextToSpeech;

/**
 * Capy – Geraete-Oberflaeche (Launcher) + Offline-Sprachsteuerung "Hey Capy" (Vosk).
 */
public class MainActivity extends Activity implements RecognitionListener {

    private static final String MODEL_URL =
            "https://alphacephei.com/vosk/models/vosk-model-small-de-0.15.zip";
    private static final String MODEL_DIR = "vosk-model-small-de-0.15";

    private WebView web;
    private boolean pageReady = false, micGranted = false, voiceStarted = false;
    private boolean listening = false;
    private SpeechService speechService;
    private TextToSpeech tts;
    private boolean ttsReady = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        // Sprachausgabe (Capy redet). Braucht eine TTS-Stimme auf dem Geraet.
        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS) {
                int r = tts.setLanguage(Locale.GERMAN);
                ttsReady = (r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED);
            }
        });

        micGranted = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        if (!micGranted) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1);
        }

        web = new WebView(this);
        WebSettings ws = web.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setMediaPlaybackRequiresUserGesture(false);
        ws.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);

        web.setWebChromeClient(new WebChromeClient() {
            @Override public void onPermissionRequest(final PermissionRequest r) {
                runOnUiThread(() -> r.grant(r.getResources()));
            }
        });
        web.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView v, String url) {
                pageReady = true;
                maybeStartVoice();
            }
            @Override public void onReceivedError(WebView v, android.webkit.WebResourceRequest req,
                                                  android.webkit.WebResourceError err) {
                // Pi nicht erreichbar -> gebuendelte Oberflaeche aus der App laden
                if (req.isForMainFrame()) v.loadUrl("file:///android_asset/index.html");
            }
        });

        // Bruecke: die Capy-Seite kann die Erkennung an/aus schalten
        web.addJavascriptInterface(new Bridge(), "CapyNative");

        setContentView(web);
        // Oberflaeche vom Pi laden (so brauchen Design-Aenderungen keine neue APK);
        // faellt bei Problemen auf die in der App gebuendelte Version zurueck.
        web.loadUrl("http://192.168.178.28/");
        hideSystemBars();
    }

    // ---- Sprachsteuerung ----
    private void maybeStartVoice() {
        if (pageReady && micGranted && !voiceStarted) {
            voiceStarted = true;
            new Thread(this::initVoice).start();
        }
    }

    private void initVoice() {
        try {
            File modelDir = new File(getFilesDir(), MODEL_DIR);
            if (!new File(modelDir, "conf").exists()) {
                js("capSay && capSay('Lade Sprachpaket… 🎙️', 60000)");
                downloadAndUnzip(MODEL_URL, getFilesDir());
            }
            Model model = new Model(modelDir.getAbsolutePath());
            // Feste Befehls-Grammatik -> deutlich bessere Trefferquote als freie Erkennung.
            String grammar = "[\"licht an\", \"licht aus\", \"mach licht an\", \"mach licht aus\", "
                    + "\"alles an\", \"alles aus\", \"mach alles an\", \"mach alles aus\", "
                    + "\"heller\", \"dunkler\", \"rot\", \"blau\", \"grün\", \"gelb\", \"warm\", \"weiß\", "
                    + "\"wetter\", \"wecker\", \"tag\", \"musik\", \"[unk]\"]";
            Recognizer rec;
            try { rec = new Recognizer(model, 16000.0f, grammar); }
            catch (Exception ge) { rec = new Recognizer(model, 16000.0f); }
            speechService = new SpeechService(rec, 16000.0f);
            runOnUiThread(this::startListening);
        } catch (Exception e) {
            js("capSay && capSay('Sprachpaket-Fehler 😕')");
        }
    }

    private void startListening() {
        if (speechService == null) return;
        try {
            speechService.startListening(this);
            listening = true;
            js("capyVoiceState && capyVoiceState(true)");
            js("capSay && capSay('Bereit – sag „Hey Capy\\u201c 🎙️')");
        } catch (Exception e) { /* ignore */ }
    }

    private void stopListening() {
        if (speechService != null) speechService.stop();
        listening = false;
        js("capyVoiceState && capyVoiceState(false)");
    }

    // Vosk-Callbacks
    @Override public void onResult(String hypothesis) { handle(hypothesis, "text"); }
    @Override public void onFinalResult(String hypothesis) { handle(hypothesis, "text"); }
    @Override public void onPartialResult(String hypothesis) { handle(hypothesis, "partial"); }
    @Override public void onError(Exception e) { }
    @Override public void onTimeout() { }

    private void handle(String hypothesis, String key) {
        if (hypothesis == null) return;
        try {
            String txt = new JSONObject(hypothesis).optString(key, "").trim();
            if (txt.isEmpty()) return;
            // nur das Weckwort per Partial, Befehle per Ergebnis
            if (key.equals("partial") && !txt.contains("capy") && !txt.contains("kapi")
                    && !txt.contains("happy") && !txt.contains("gaby")) return;
            final String safe = txt.replace("\\", "").replace("'", "");
            js("capyVoice && capyVoice('" + safe + "')");
        } catch (Exception ignored) { }
    }

    private void js(String code) {
        runOnUiThread(() -> { if (web != null) web.evaluateJavascript(code, null); });
    }

    // Modell herunterladen + entpacken
    private void downloadAndUnzip(String urlStr, File targetDir) throws Exception {
        URL url = new URL(urlStr);
        HttpURLConnection c = (HttpURLConnection) url.openConnection();
        c.setInstanceFollowRedirects(true);
        c.setConnectTimeout(20000);
        c.setReadTimeout(30000);
        c.connect();
        try (ZipInputStream zis = new ZipInputStream(c.getInputStream())) {
            ZipEntry e;
            byte[] buf = new byte[8192];
            while ((e = zis.getNextEntry()) != null) {
                File out = new File(targetDir, e.getName());
                if (e.isDirectory()) {
                    out.mkdirs();
                } else {
                    File parent = out.getParentFile();
                    if (parent != null) parent.mkdirs();
                    try (OutputStream os = new FileOutputStream(out)) {
                        int n;
                        while ((n = zis.read(buf)) != -1) os.write(buf, 0, n);
                    }
                }
                zis.closeEntry();
            }
        } finally {
            c.disconnect();
        }
    }

    // JS -> Android Bruecke
    private class Bridge {
        @JavascriptInterface public void toggle() {
            runOnUiThread(() -> { if (listening) stopListening(); else startListening(); });
        }
        @JavascriptInterface public boolean isListening() { return listening; }
        @JavascriptInterface public void speak(String text) {
            if (!ttsReady || text == null) return;
            final String clean = text.replaceAll("[^\\p{L}\\p{N} ,.:!?\\-]", " ").trim();
            if (clean.isEmpty()) return;
            runOnUiThread(() -> tts.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "capy"));
        }
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        super.onRequestPermissionsResult(req, perms, res);
        if (res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED) {
            micGranted = true;
            maybeStartVoice();
        }
    }

    private void hideSystemBars() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    @Override public void onWindowFocusChanged(boolean f) {
        super.onWindowFocusChanged(f);
        if (f) hideSystemBars();
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        if (speechService != null) { speechService.stop(); speechService.shutdown(); }
        if (tts != null) { tts.stop(); tts.shutdown(); }
    }

    @Override public void onBackPressed() { /* Launcher: ignorieren */ }
}
