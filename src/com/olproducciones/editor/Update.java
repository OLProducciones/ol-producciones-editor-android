package com.olproducciones.editor;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import org.json.JSONArray;
import org.json.JSONObject;

/** Busca la ultima version publicada en GitHub y ofrece instalarla con un toque. */
class Update {
  static final String API = "https://api.github.com/repos/OLProducciones/ol-producciones-editor-android/releases/latest";
  static final File apkFile(Activity a) { return new File(a.getExternalFilesDir(null), "update.apk"); }

  interface Cb {
    /** Hay version nueva: ver y enlace directo del APK. */
    void newer(String ver, String apkUrl);
    /** No hay nada que instalar: "latest" = ya estas al dia, "error" = no se pudo comprobar. */
    void none(String why);
  }

  /** Compara versiones "x.y[.z]" por segmentos: 2.10 es mayor que 2.9. */
  static int cmp(String a, String b) {
    String[] x = a.split("[^0-9]+"), y = b.split("[^0-9]+");
    for (int i = 0; i < Math.max(x.length, y.length); i++) {
      int p = i < x.length && x[i].length() > 0 ? Integer.parseInt(x[i]) : 0;
      int q = i < y.length && y[i].length() > 0 ? Integer.parseInt(y[i]) : 0;
      if (p != q) return p < q ? -1 : 1;
    }
    return 0;
  }

  static void check(final String cur, final Cb cb) {
    final Handler h = new Handler(Looper.getMainLooper());
    new Thread(new Runnable() { public void run() {
      HttpURLConnection c = null;
      try {
        c = (HttpURLConnection) new URL(API).openConnection();
        c.setRequestProperty("User-Agent", "ol-producciones-editor");
        c.setConnectTimeout(8000); c.setReadTimeout(9000);
        if (c.getResponseCode() != 200) { done(h, cb, null, null, "error"); return; }
        JSONObject j = new JSONObject(read(c.getInputStream(), 1 << 20));
        String tag = j.optString("tag_name", "");
        final String ver = tag.startsWith("v") ? tag.substring(1) : tag;
        if (ver.length() == 0 || cmp(ver, cur) <= 0) { done(h, cb, null, null, "latest"); return; }
        String url = null;
        JSONArray as = j.optJSONArray("assets");
        if (as != null) for (int i = 0; i < as.length(); i++) {
          JSONObject a = as.optJSONObject(i); if (a == null) continue;
          if (a.optString("name", "").endsWith(".apk")) { url = a.optString("browser_download_url", null); break; }
        }
        if (url == null || url.length() == 0) { done(h, cb, null, null, "error"); return; }
        done(h, cb, ver, url, null);
      } catch (Exception e) { done(h, cb, null, null, "error"); }
      finally { if (c != null) c.disconnect(); }
    } }).start();
  }

  static void done(Handler h, final Cb cb, final String ver, final String url, final String why) {
    h.post(new Runnable() { public void run() {
      if (why == null) cb.newer(ver, url); else cb.none(why);
    } });
  }

  interface Dl { void ok(); void fail(); }

  static void download(final Activity a, final String url, final Dl dl) {
    final Handler h = new Handler(Looper.getMainLooper());
    new Thread(new Runnable() { public void run() {
      boolean ok = false;
      try {
        String u = url;
        for (int hops = 0; hops < 5; hops++) {
          HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
          c.setInstanceFollowRedirects(false);
          c.setRequestProperty("User-Agent", "ol-producciones-editor");
          c.setConnectTimeout(15000); c.setReadTimeout(60000);
          int code = c.getResponseCode();
          if (code >= 300 && code < 400) {
            String loc = c.getHeaderField("Location"); c.disconnect();
            if (loc == null) break;
            u = loc; continue;
          }
          if (code != 200) { c.disconnect(); break; }
          InputStream in = c.getInputStream();
          FileOutputStream o = new FileOutputStream(apkFile(a));
          byte[] b = new byte[65536]; int n;
          while ((n = in.read(b)) > 0) o.write(b, 0, n);
          o.close(); in.close(); c.disconnect();
          ok = true; break;
        }
      } catch (Exception e) { ok = false; }
      final boolean res = ok;
      h.post(new Runnable() { public void run() { if (res) dl.ok(); else dl.fail(); } });
    } }).start();
  }

  /** Abre el instalador del paquete con el APK descargado. */
  static void install(Activity a) {
    Uri uri = Uri.parse("content://" + a.getPackageName() + ".apkprovider/update.apk");
    Intent i = new Intent(Intent.ACTION_VIEW);
    i.setDataAndType(uri, "application/vnd.android.package-archive");
    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
    a.startActivity(i);
  }

  static String read(InputStream in, int max) throws IOException {
    ByteArrayOutputStream o = new ByteArrayOutputStream();
    byte[] b = new byte[8192]; int n, total = 0;
    while ((n = in.read(b)) > 0) { o.write(b, 0, n); if ((total += n) > max) break; }
    in.close();
    return new String(o.toByteArray(), "UTF-8");
  }
}
