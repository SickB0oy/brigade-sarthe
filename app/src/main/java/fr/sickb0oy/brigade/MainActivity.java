package fr.sickb0oy.brigade;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.graphics.Color;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.WindowInsets;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

public class MainActivity extends Activity {
    private static final String RELEASES =
            "https://api.github.com/repos/SickB0oy/brigade-sarthe/releases/latest";
    private static final String ACTION_INSTALL = "fr.sickb0oy.brigade.INSTALL_STATUS";

    private WebView web;
    private volatile boolean busy;
    private File pendingApk;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.parseColor("#10161c"));

        web = new WebView(this);
        web.setBackgroundColor(Color.parseColor("#10161c"));
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setTextZoom(100);           // la police système ne casse pas la mise en page
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setMediaPlaybackRequiresUserGesture(false);
        web.addJavascriptInterface(new Bridge(), "BrigadeApp");
        root.addView(web, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // Android 15 affiche l'appli bord à bord : on garde le jeu hors des barres système.
        root.setOnApplyWindowInsetsListener((v, in) -> {
            int l, t, r, b;
            if (Build.VERSION.SDK_INT >= 30) {
                Insets i = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                l = i.left; t = i.top; r = i.right; b = i.bottom;
            } else {
                l = in.getSystemWindowInsetLeft(); t = in.getSystemWindowInsetTop();
                r = in.getSystemWindowInsetRight(); b = in.getSystemWindowInsetBottom();
            }
            v.setPadding(l, t, r, b);
            return in;
        });

        setContentView(root);

        if (state != null) web.restoreState(state);
        else {
            web.loadUrl("file:///android_asset/index.html");
            web.postDelayed(() -> checkUpdate(false), 1500);   // vérification discrète au lancement
        }
    }

    // ---------- pont JavaScript : le jeu peut afficher la version et lancer une vérification
    public class Bridge {
        @JavascriptInterface
        public String version() { return versionName(); }

        @JavascriptInterface
        public void checkUpdate() { runOnUiThread(() -> MainActivity.this.checkUpdate(true)); }
    }

    // ---------- versions
    private long versionCode() {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            return Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode;
        } catch (Exception e) { return 0; }
    }

    private String versionName() {
        try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
        catch (Exception e) { return "?"; }
    }

    // ---------- vérification sur GitHub
    private void checkUpdate(boolean manual) {
        if (busy) return;
        busy = true;
        if (manual) toast("Recherche de mise à jour…");
        new Thread(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(RELEASES).openConnection();
                c.setRequestProperty("Accept", "application/vnd.github+json");
                c.setRequestProperty("User-Agent", "BrigadeSarthe-Android");
                c.setConnectTimeout(10000);
                c.setReadTimeout(15000);
                if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
                JSONObject o = new JSONObject(readAll(c.getInputStream()));
                c.disconnect();

                String tag = o.getString("tag_name");                       // v1.N
                long code = Long.parseLong(tag.replaceAll(".*\\.", ""));      // N = versionCode
                String apk = null;
                JSONArray a = o.optJSONArray("assets");
                for (int i = 0; a != null && i < a.length(); i++) {
                    JSONObject x = a.getJSONObject(i);
                    if (x.optString("name").endsWith(".apk")) { apk = x.getString("browser_download_url"); break; }
                }
                final String url = apk, notes = o.optString("body", "").trim();
                runOnUiThread(() -> {
                    busy = false;
                    if (url != null && code > versionCode()) askUpdate(tag, notes, url);
                    else if (manual) toast("Vous avez la dernière version (" + versionName() + ").");
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    busy = false;
                    if (manual) toast("Vérification impossible : " + e.getMessage());
                });
            }
        }).start();
    }

    private void askUpdate(String tag, String notes, String url) {
        if (isFinishing()) return;
        String m = "Nouvelle version " + tag + " disponible (vous avez la v" + versionName() + ").";
        if (!notes.isEmpty()) m += "\n\n" + notes;
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("Mise à jour")
                .setMessage(m)
                .setPositiveButton("Mettre à jour", (d, w) -> download(url))
                .setNegativeButton("Plus tard", null)
                .show();
    }

    // ---------- téléchargement de l'APK
    private void download(String url) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = (int) (20 * getResources().getDisplayMetrics().density);
        box.setPadding(p, p, p, p / 2);
        TextView label = new TextView(this);
        label.setText("Téléchargement…");
        ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setIndeterminate(true);
        box.addView(label);
        box.addView(bar);
        AlertDialog dlg = new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("Mise à jour").setView(box).setCancelable(false).show();

        new Thread(() -> {
            File f = new File(getCacheDir(), "update.apk");
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setRequestProperty("User-Agent", "BrigadeSarthe-Android");
                c.setConnectTimeout(15000);
                c.setReadTimeout(30000);
                if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
                long total = c.getContentLengthLong(), done = 0;
                try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(f)) {
                    byte[] buf = new byte[16384];
                    int n, last = -1;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                        done += n;
                        if (total > 0) {
                            int pc = (int) (done * 100 / total);
                            if (pc != last) {
                                last = pc;
                                runOnUiThread(() -> { bar.setIndeterminate(false); bar.setProgress(pc); label.setText("Téléchargement… " + pc + " %"); });
                            }
                        }
                    }
                }
                c.disconnect();
                runOnUiThread(() -> { dlg.dismiss(); install(f); });
            } catch (Exception e) {
                runOnUiThread(() -> { dlg.dismiss(); toast("Téléchargement impossible : " + e.getMessage()); });
            }
        }).start();
    }

    // ---------- installation
    private void install(File f) {
        if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
            pendingApk = f;
            new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                    .setTitle("Autorisation requise")
                    .setMessage("Pour installer la mise à jour, autorisez Brigade Sarthe à installer des applications, puis revenez dans le jeu.")
                    .setPositiveButton("Ouvrir les réglages", (d, w) -> startActivity(new Intent(
                            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName()))))
                    .setNegativeButton("Annuler", (d, w) -> pendingApk = null)
                    .show();
            return;
        }
        try {
            PackageInstaller pi = getPackageManager().getPackageInstaller();
            PackageInstaller.SessionParams sp =
                    new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            sp.setAppPackageName(getPackageName());
            sp.setSize(f.length());
            int id = pi.createSession(sp);
            try (PackageInstaller.Session s = pi.openSession(id)) {
                try (InputStream in = new FileInputStream(f); OutputStream out = s.openWrite("update.apk", 0, f.length())) {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    s.fsync(out);
                }
                Intent back = new Intent(this, MainActivity.class).setAction(ACTION_INSTALL);
                int fl = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
                s.commit(PendingIntent.getActivity(this, id, back, fl).getIntentSender());
            }
        } catch (Exception e) {
            toast("Installation impossible : " + e.getMessage());
        }
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        if (!ACTION_INSTALL.equals(i.getAction())) return;
        int st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = Build.VERSION.SDK_INT >= 33
                    ? i.getParcelableExtra(Intent.EXTRA_INTENT, Intent.class)
                    : i.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm != null) startActivity(confirm);
        } else if (st == PackageInstaller.STATUS_FAILURE_ABORTED) {
            toast("Mise à jour annulée.");
        } else if (st != PackageInstaller.STATUS_SUCCESS) {
            String m = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
            toast("Échec de la mise à jour" + (m != null ? " : " + m : "."));
        }
    }

    // ---------- utilitaires
    private static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        in.close();
        return b.toString("UTF-8");
    }

    private void toast(String m) { Toast.makeText(this, m, Toast.LENGTH_LONG).show(); }

    // ---------- cycle de vie
    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        web.saveState(out);
    }

    @Override
    protected void onPause() { super.onPause(); web.onPause(); }

    @Override
    protected void onResume() {
        super.onResume();
        web.onResume();
        // retour des réglages « sources inconnues » : on reprend l'installation
        if (pendingApk != null && (Build.VERSION.SDK_INT < 26 || getPackageManager().canRequestPackageInstalls())) {
            File f = pendingApk;
            pendingApk = null;
            install(f);
        }
    }

    @Override
    public void onBackPressed() {
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setMessage("Quitter la partie ?")
                .setPositiveButton("Quitter", (d, w) -> finish())
                .setNegativeButton("Annuler", null)
                .show();
    }

    @Override
    protected void onDestroy() {
        web.destroy();
        super.onDestroy();
    }
}
