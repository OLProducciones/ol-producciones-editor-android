package com.olproducciones.editor;

import android.content.Context;
import android.graphics.*;
import android.view.MotionEvent;
import android.view.View;

public class WaveView extends View {
  public interface Tap { void onTap(int sample); }
  MainActivity a; Tap tap;
  final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
  float[] mn, mx, mn2, mx2; int cacheW = -1, cacheVs = -1, cacheVl = -1, cacheVer = -1;

  public WaveView(Context c, MainActivity a) {
    super(c); this.a = a;
    setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
  }

  int[] window() {
    int len = a.data.length;
    int vl = Math.max(Dsp.SR / 5, len / a.zoom); if (vl > len) vl = Math.max(1, len);
    int vs = Math.max(0, Math.min(a.cursor - vl / 2, len - vl));
    return new int[]{vs, vl};
  }

  @Override protected void onDraw(Canvas c) {
    int w = getWidth(), h = getHeight();
    int[] pal = a.pal(); c.drawColor(pal[0]);
    int[] win = window(); int vs = win[0], vl = win[1]; int[] d = a.data;
    if (cacheW != w || cacheVs != vs || cacheVl != vl || cacheVer != a.version) {
      mn = new float[w]; mx = new float[w]; mn2 = new float[w]; mx2 = new float[w];
      for (int x = 0; x < w; x++) {
        int s0 = vs + (int) ((long) x * vl / w), s1 = Math.min(d.length, vs + (int) ((long) (x + 1) * vl / w) + 1);
        int step = Math.max(1, (s1 - s0) / 48); int lo = 0, hi = 0, lo2 = 0, hi2 = 0;
        for (int i = s0; i < s1; i += step) { int l = Pcm.L(d[i]), r = Pcm.R(d[i]); if (l < lo) lo = l; if (l > hi) hi = l; if (r < lo2) lo2 = r; if (r > hi2) hi2 = r; }
        mn[x] = lo / 32768f; mx[x] = hi / 32768f; mn2[x] = lo2 / 32768f; mx2[x] = hi2 / 32768f;
      }
      cacheW = w; cacheVs = vs; cacheVl = vl; cacheVer = a.version;
    }
    float mid = h / 4f, mid2 = h * 3f / 4f, amp = h / 4f - 4;
    // seleccion
    if (a.hasSel()) {
      float x0 = (a.selLo() - vs) * (float) w / vl, x1 = (a.selHi() - vs) * (float) w / vl;
      p.setColor(0x663B82F6); c.drawRect(Math.max(0, x0), 0, Math.min(w, x1), h, p);
    }
    p.setColor(pal[4]); p.setStrokeWidth(1); c.drawLine(0, mid, w, mid, p); c.drawLine(0, mid2, w, mid2, p); c.drawLine(0, h / 2f, w, h / 2f, p);
    p.setColor(pal[1]); p.setStrokeWidth(1.5f);
    for (int x = 0; x < w; x++) c.drawLine(x, mid - mx[x] * amp, x, mid - mn[x] * amp + 1, p);
    p.setColor(pal[2]);
    for (int x = 0; x < w; x++) c.drawLine(x, mid2 - mx2[x] * amp, x, mid2 - mn2[x] * amp + 1, p);
    // cursor
    float cx = (a.cursor - vs) * (float) w / vl;
    p.setColor(pal[3]); p.setStrokeWidth(3); c.drawLine(cx, 0, cx, h, p);
    p.setTextSize(h * 0.11f); p.setColor(pal[5]);
    c.drawText(a.tshort(vs), 6, h - 6, p);
    String e = a.tshort(vs + vl); c.drawText(e, w - p.measureText(e) - 6, h - 6, p);
  }

  @Override public boolean onTouchEvent(MotionEvent ev) {
    if (ev.getAction() == MotionEvent.ACTION_DOWN || ev.getAction() == MotionEvent.ACTION_MOVE) {
      int[] win = window(); int s = win[0] + (int) (ev.getX() / Math.max(1, getWidth()) * win[1]);
      if (tap != null) tap.onTap(Math.max(0, Math.min(a.data.length, s)));
      return true;
    }
    return super.onTouchEvent(ev);
  }
}
