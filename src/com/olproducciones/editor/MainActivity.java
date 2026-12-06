package com.olproducciones.editor;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.media.*;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.os.*;
import android.speech.tts.*;
import android.text.InputType;
import android.view.*;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.*;
import java.io.*;
import java.util.*;

public class MainActivity extends Activity {
  static final int SR = Dsp.SR;
  static final int R_OPEN = 1, R_INSERT = 2, R_MIX = 3, R_WAV = 4, R_M4A = 5, R_MP3 = 6, R_VTRIM = 7, R_VTRIM_OUT = 8, R_VADD = 9, R_VADD_OUT = 10, R_PERM = 11, R_STEREO = 12, R_PLAY = 13, R_MUSIC = 14, R_PLIST = 15, R_VPHOTO = 16, R_VAUDIO = 17, R_VOUT = 18, R_TREE = 19, R_VEXT = 20, R_JOIN = 21, R_FMT = 22;

  int[] data = new int[0];
  int cursor = 0, selA = -1, selB = -1, zoom = 1, version = 0;
  int[] clip = null;
  static class Snap { int[] d; int cur; Snap(int[] d, int c) { this.d = d; cur = c; } }
  ArrayDeque<Snap> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();
  String fileName = "Proyecto nuevo";

  TextView status, info, timeLabel; SeekBar seek; WaveView wave; Button playBtn, pauseBtn, editBtn, recBtn; ScrollView scroll; LinearLayout bodyView; Runnable openEdit; Button editHeader;
  final Handler h = new Handler(Looper.getMainLooper());

  // reproduccion
  volatile boolean playing; volatile int livePos; volatile int lastPos; Thread playThread; AudioTrack track;
  int[] playSrc; int playFrom, playTo; boolean playIsMain;
  // grabacion
  volatile boolean recording; Thread recThread; Media.ShortList recBuf; volatile int recPeak;
  // video pendiente
  Uri pendingVideo; double pendingStart, pendingEnd;
  int pendingKbps = 128, pendingFmt = 0;
  // ajustes
  SharedPreferences prefs; int themeIdx = 0; boolean sounds = true; boolean welcome = true; ToneGenerator tg; LinearLayout rootView; Button themeBtn, soundBtn, welcomeBtn, voxBtn;
  static final int A_BACK10 = 0x7f0f0001, A_FWD10 = 0x7f0f0002, A_BACK01 = 0x7f0f0003, A_FWD01 = 0x7f0f0004;
  int[] pal() {
    switch (themeIdx) {
      case 1: return new int[]{0xFFF3F4F6, 0xFFB45309, 0xFF047857, 0xFF000000, 0xFFC7CBD1, 0xFF4B5563};
      case 2: return new int[]{0xFF000000, 0xFFFFFF00, 0xFF00FFFF, 0xFFFFFFFF, 0xFF666666, 0xFFFFFFFF};
      default: return new int[]{0xFF111827, 0xFFFFC83D, 0xFF34D399, 0xFFFFFFFF, 0xFF374151, 0xFF9CA3AF};
    }
  }
  int bgColor() { return themeIdx == 1 ? 0xFFFFFFFF : (themeIdx == 2 ? 0xFF000000 : 0xFF1B1F2A); }
  int fgColor() { return themeIdx == 1 ? 0xFF111111 : (themeIdx == 2 ? 0xFFFFFF00 : 0xFFF1F1F1); }
  void applyTheme(View v) {
    if (v == rootView) { v.setBackgroundColor(bgColor()); scroll.setBackgroundColor(bgColor()); }
    if (v instanceof TextView && !(v instanceof Button) && !(v instanceof EditText)) ((TextView) v).setTextColor(fgColor());
    if (v instanceof ViewGroup) { ViewGroup g = (ViewGroup) v; for (int i = 0; i < g.getChildCount(); i++) applyTheme(g.getChildAt(i)); }
    if (v == rootView) wave.invalidate();
  }
  void beep(int tone) {
    if (!sounds) return;
    try { if (tg == null) tg = new ToneGenerator(AudioManager.STREAM_MUSIC, 70); tg.startTone(tone, 140); } catch (Exception e) {}
  }
  String[] themeNames = {"oscuro", "claro", "alto contraste"};
  void updSettingsLabels() {
    String t = "Tema de colores: " + themeNames[themeIdx] + ". Toca para cambiar";
    themeBtn.setText(t); themeBtn.setContentDescription(t);
    String s = "Sonidos de confirmación: " + (sounds ? "activados" : "desactivados") + ". Toca para cambiar";
    soundBtn.setText(s); soundBtn.setContentDescription(s);
    String w = "Mensaje de bienvenida hablado: " + (welcome ? "activado" : "desactivado") + ". Toca para cambiar";
    welcomeBtn.setText(w); welcomeBtn.setContentDescription(w);
    String vx = "Voz de la app que dice Procesado al terminar: " + (voxOn ? "activada" : "desactivada") + ". Toca para cambiar";
    if (voxBtn != null) { voxBtn.setText(vx); voxBtn.setContentDescription(vx); }
  }

  // ---------- util ----------
  int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }
  boolean hasSel() { return selA >= 0 && selB >= 0 && selA != selB; }
  int selLo() { return Math.min(selA, selB); }
  int selHi() { return Math.max(selA, selB); }
  String tshort(int s) {
    double sec = s / (double) SR; int m = (int) (sec / 60); double r = sec - m * 60;
    return m > 0 ? String.format(Locale.US, "%d:%04.1f", m, r) : String.format(Locale.US, "%.1f s", r);
  }
  String tl(long s) {
    double sec = s / (double) SR; int m = (int) (sec / 60); double r = sec - m * 60;
    String rs = String.format(Locale.US, "%.1f", r).replace('.', ',');
    return m > 0 ? m + (m == 1 ? " minuto " : " minutos ") + rs + " segundos" : rs + " segundos";
  }
  String lastSaid = "";
  /** Mensaje de estado: region "viva" estandar, la entienden todos los lectores de pantalla (no solo TalkBack). */
  void say(String s) {
    String t = s.equals(lastSaid) ? s + "\u200B" : s; lastSaid = t;
    status.setText(t);
    status.sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED);
    if (s.startsWith("Procesado")) procDone(s);
  }
  // ---------- aviso fiable de "Procesado" ----------
  TextToSpeech vox; volatile boolean voxReady; boolean voxOn = true;
  void initVox() {
    try { vox = new TextToSpeech(getApplicationContext(), new TextToSpeech.OnInitListener() { public void onInit(int st) {
      if (st == TextToSpeech.SUCCESS) { try { int r = vox.setLanguage(new Locale("es")); voxReady = r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED;
        vox.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()); } catch (Exception e) { voxReady = false; } } } }); } catch (Exception e) {}
  }
  /** Anuncia el fin de un proceso de tres formas: texto de estado, anuncio de accesibilidad (despues de cerrar la ventana de progreso) y voz propia corta. */
  void procDone(final String msg) {
    final String m = msg.replace("\u200B", "");
    h.postDelayed(new Runnable() { public void run() {
      try { View v = getWindow().getDecorView(); v.announceForAccessibility(m.length() > 160 ? "Procesado." : m); } catch (Exception e) {}
      if (voxOn && voxReady) { try { vox.speak("Procesado", TextToSpeech.QUEUE_ADD, null, "procesado"); } catch (Exception e) {} }
    } }, 600);
  }
  void toast(String s) { say(s); }
  double silThr = -50, silMin = 0.5, silKeep = 0.2; volatile long procTok; volatile boolean paused;
  AudioManager am; AudioFocusRequest focusReq; boolean notifAsked;
  AudioManager.OnAudioFocusChangeListener focusL = new AudioManager.OnAudioFocusChangeListener() {
    public void onAudioFocusChange(int c) {
      if (c == AudioManager.AUDIOFOCUS_LOSS || c == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
        h.post(new Runnable() { public void run() { if (playing) { stopPlay(); say("Reproducción en pausa: otra aplicación usa el audio"); refresh(); } } });
      }
    }
  };
  void takeFocus() {
    try {
      if (am == null) am = (AudioManager) getSystemService(AUDIO_SERVICE);
      focusReq = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
          .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
          .setOnAudioFocusChangeListener(focusL).build();
      am.requestAudioFocus(focusReq);
    } catch (Exception e) {}
  }
  void dropFocus() { try { if (am != null && focusReq != null) am.abandonAudioFocusRequest(focusReq); } catch (Exception e) {} focusReq = null; }
  void keepOn(boolean on) {
    try {
      if (on) {
        takeFocus();
        if (Build.VERSION.SDK_INT >= 33 && !notifAsked && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
          notifAsked = true; requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 77);
        }
        startForegroundService(new Intent(this, PlayService.class));
      } else { dropFocus(); if (!mpPlaying()) stopService(new Intent(this, PlayService.class)); }
    } catch (Exception e) {}
    if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
  }

  // ---------- UI ----------
  Button btn(String label, final Runnable r) {
    Button b = new Button(this); b.setText(label); b.setContentDescription(label); b.setAllCaps(false);
    b.setTextSize(17); b.setMinHeight(dp(56)); b.setMinimumHeight(dp(56));
    b.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { r.run(); } });
    return b;
  }
  Button bigBtn(String label, int color, final Runnable r) {
    Button b = btn(label, r); b.setTextSize(22); b.setTypeface(null, android.graphics.Typeface.BOLD);
    b.setMinHeight(dp(84)); b.setMinimumHeight(dp(84)); b.setBackgroundColor(color); b.setTextColor(0xFFFFFFFF); return b;
  }
  /** Boton grande con texto visible y descripcion para lectores de pantalla que empieza con ese texto. */
  Button quick(String label, String desc, int color, Runnable r) {
    Button b = bigBtn(label, color, r); b.setTextSize(19); b.setContentDescription(label + ". " + desc); return b;
  }
  TextView heading(String s) {
    TextView t = new TextView(this); t.setText(s); t.setTextSize(20); t.setTypeface(null, android.graphics.Typeface.BOLD);
    t.setPadding(dp(8), dp(14), dp(8), dp(4));
    if (Build.VERSION.SDK_INT >= 28) t.setAccessibilityHeading(true);
    return t;
  }
  LinearLayout row(View... vs) {
    LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.HORIZONTAL);
    for (View v : vs) { LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1); lp.setMargins(dp(3), dp(3), dp(3), dp(3)); l.addView(v, lp); }
    return l;
  }
  /** Seccion que se abre y se cierra con un boton. */
  Button lastHeader;
  Runnable section(LinearLayout parent, final String title, boolean open, View... rows) {
    final LinearLayout body = new LinearLayout(this); body.setOrientation(LinearLayout.VERTICAL);
    for (View v : rows) body.addView(v);
    final Button hd = new Button(this); hd.setAllCaps(false); hd.setTextSize(19); hd.setMinHeight(dp(56));
    hd.setTypeface(null, android.graphics.Typeface.BOLD); hd.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
    if (Build.VERSION.SDK_INT >= 28) hd.setAccessibilityHeading(true);
    final boolean[] st = {open};
    final Runnable upd = new Runnable() { public void run() {
      hd.setText((st[0] ? "▼ " : "▶ ") + title);
      if (Build.VERSION.SDK_INT >= 30) hd.setStateDescription(st[0] ? "abierto" : "cerrado");
      hd.setContentDescription(title + (st[0] ? ", abierto. Toca para cerrar." : ", cerrado. Toca para abrir."));
      body.setVisibility(st[0] ? View.VISIBLE : View.GONE);
    } };
    hd.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { st[0] = !st[0]; upd.run(); if (Build.VERSION.SDK_INT >= 30) hd.setStateDescription(st[0] ? "abierto" : "cerrado"); say(title + (st[0] ? " abierto" : " cerrado")); } });
    upd.run();
    parent.addView(hd); parent.addView(body); lastHeader = hd;
    return new Runnable() { public void run() { st[0] = true; upd.run(); } };
  }

  @Override protected void onCreate(Bundle b) {
    super.onCreate(b);
    setTitle("ol producciones editor de audio para Android");
    prefs = getSharedPreferences("ol", 0); voxOn = prefs.getBoolean("vox", true); initVox(); themeIdx = prefs.getInt("theme", 0); sounds = prefs.getBoolean("sounds", true); welcome = prefs.getBoolean("welcome", true);
    LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setPadding(dp(8), dp(8), dp(8), dp(8));

    TextView title = new TextView(this); title.setText("ol producciones editor de audio para Android"); title.setTextSize(22); title.setTypeface(null, android.graphics.Typeface.BOLD);
    if (Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
    root.addView(title);
    status = new TextView(this); status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE); status.setContentDescription(null); status.setTextSize(16); status.setText("Listo. Abre un archivo o toca Grabar."); status.setPadding(0, dp(2), 0, dp(2));
    root.addView(status);
    wave = new WaveView(this, this);
    wave.tap = new WaveView.Tap() { public void onTap(int s) { boolean was = playing && playIsMain; if (was) stopPlay(); cursor = s; refresh(); if (was) playFromCursor(); } };
    root.addView(wave, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(120)));
    seek = new SeekBar(this); seek.setMax(1000); seek.setContentDescription("Posición en el audio");
    seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
      public void onProgressChanged(SeekBar s, int p, boolean user) {
        if (!user) return;
        boolean was = playing && playIsMain; if (was) stopPlay();
        cursor = (int) ((long) data.length * p / 1000); refresh(false); if (was) playFromCursor();
      }
      public void onStartTrackingTouch(SeekBar s) {}
      public void onStopTrackingTouch(SeekBar s) {}
    });
    seek.setAccessibilityDelegate(new View.AccessibilityDelegate() {
      @Override public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(host, info);
        info.addAction(new AccessibilityNodeInfo.AccessibilityAction(A_BACK10, "Atrás 10 segundos"));
        info.addAction(new AccessibilityNodeInfo.AccessibilityAction(A_FWD10, "Adelante 10 segundos"));
        info.addAction(new AccessibilityNodeInfo.AccessibilityAction(A_BACK01, "Atrás una décima de segundo"));
        info.addAction(new AccessibilityNodeInfo.AccessibilityAction(A_FWD01, "Adelante una décima de segundo"));
      }
      @Override public boolean performAccessibilityAction(View host, int action, Bundle args) {
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) { goTo(cursor + SR); return true; }
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) { goTo(cursor - SR); return true; }
        if (action == A_FWD10) { goTo(cursor + 10 * SR); return true; }
        if (action == A_BACK10) { goTo(cursor - 10 * SR); return true; }
        if (action == A_FWD01) { goTo(cursor + SR / 10); return true; }
        if (action == A_BACK01) { goTo(cursor - SR / 10); return true; }
        return super.performAccessibilityAction(host, action, args);
      }
    });
    root.addView(seek);
    info = new TextView(this); info.setTextSize(16); info.setPadding(0, 0, 0, dp(4)); root.addView(info);

    recBtn = bigBtn("Grabar audio con el micrófono", 0xFFC62828, new Runnable() { public void run() { toggleRec(); } });
    playBtn = bigBtn("Reproducir el audio desde la posición actual", 0xFF2E7D32, new Runnable() { public void run() { doPlay(); } });
    pauseBtn = bigBtn("Pausar la reproducción", 0xFFEF6C00, new Runnable() { public void run() { doPause(); } });
    editBtn = bigBtn("Ir a las herramientas de edición", 0xFF1565C0, new Runnable() { public void run() { goEdit(); } });
    root.addView(row(recBtn, playBtn));
    root.addView(row(pauseBtn, editBtn));
    root.addView(row(bigBtn("Guardar el audio en MP3 o WAV en una carpeta…", 0xFF00838F, new Runnable() { public void run() { dlgSave(); } })));
    root.addView(row(bigBtn("Mezclador: poner música de fondo a la voz", 0xFF6A1B9A, new Runnable() { public void run() { dlgMixer(); } })));
    root.addView(heading("Herramientas rápidas"));
    root.addView(row(quick("Cortar silencio al principio del audio", "Quita el silencio del principio del archivo", 0xFF455A64, new Runnable() { public void run() { opCutLead(); } }),
        quick("Cortar silencio al final del audio", "Quita el silencio del final del archivo", 0xFF455A64, new Runnable() { public void run() { opCutTrail(); } })));
    root.addView(row(quick("Acortar silencios largos del audio", "Acorta los silencios largos de la selección, o de todo el audio si no hay selección", 0xFF00695C, new Runnable() { public void run() { dlgTruncate(); } }),
        quick("Silenciar ruidos de fondo entre palabras", "Silencia el ruido de fondo entre las palabras", 0xFF00695C, new Runnable() { public void run() { dlgEffectByName("Puerta de ruido profesional"); } })));
    root.addView(row(quick("Quitar ruido de fondo, reducción profesional", "Quita el ruido de fondo y deja silencio entre las palabras, en un solo paso", 0xFF00695C, new Runnable() { public void run() { dlgEffectByName("Reducción de ruido profesional"); } })));
    root.addView(row(quick("Dejar solo la voz, quitar la música", "Deja solo la voz en el proyecto", 0xFF4527A0, new Runnable() { public void run() { dlgSeparate(1); } }),
        quick("Dejar solo la música, quitar la voz", "Quita la voz y deja la música en el proyecto", 0xFF4527A0, new Runnable() { public void run() { dlgSeparate(2); } })));
    root.addView(row(quick("Ecualizar graves y agudos del audio", "Ecualizador paramétrico de 5 bandas", 0xFF0277BD, new Runnable() { public void run() { dlgEffectByName("Ecualizador paramétrico"); } }),
        quick("Comprimir el audio para igualar el volumen", "Compresor profesional", 0xFF0277BD, new Runnable() { public void run() { dlgEffectByName("Compresor profesional"); } })));
    root.addView(row(quick("Reproductor con lista de audios", "Lista de reproducción con varios audios, anterior, siguiente, velocidad y repetir", 0xFF2E7D32, new Runnable() { public void run() { dlgPlayer(); } })));
    root.addView(row(quick("Repetir el trozo seleccionado varias veces", "Repite el trozo seleccionado varias veces, como una sílaba o la palabra DJ", 0xFFE65100, new Runnable() { public void run() {
          if (!needData()) return; if (!hasSel()) { say("Primero selecciona el trozo que quieres repetir: marca inicio y fin, o usa Seleccionar rango."); return; } dlgEffectByName("Repetir"); } }),
        quick("Cambiar la voz: ardilla, grave, robot", "Cambia el tono de la voz: ardilla, duende, voz grave, monstruo, robot", 0xFFF9A825, new Runnable() { public void run() { dlgEffectByName("Ardilla"); } })));
    root.addView(row(quick("Voz de teléfono o radio", "Voz de teléfono, radio AM, walkie-talkie o megáfono", 0xFF37474F, new Runnable() { public void run() { dlgEffectByName("Voz de teléfono"); } })));
    root.addView(row(unirBtn()));
    root.addView(row(quick("Convertir audio y foto en video", "Convierte un audio y una foto en un video", 0xFFB71C1C, new Runnable() { public void run() { dlgA2V(); } }),
        quick("Sacar el audio de un video", "Saca el audio de un video y lo guarda en MP3 o WAV", 0xFF5D4037, new Runnable() { public void run() { dlgV2A(); } })));
    root.addView(row(quick("Crear video con fotos y audio", "Hace un video con tus fotos y un audio, en alta definición", 0xFFB71C1C, new Runnable() { public void run() { dlgVideoMaker(); } })));
    root.addView(row(quick("Remasterizar el audio: más brillo y presencia", "Brillo y presencia: ecualizador, compresor, excitador y limitador", 0xFFAD1457, new Runnable() { public void run() { dlgEffectByName("Remasterizar"); } }),
        quick("Mezclar dos audios con bajada automática", "Mezclador: voz con música, con bajada automática", 0xFF6A1B9A, new Runnable() { public void run() { dlgMixer(); } })));
    root.addView(row(btn("Abrir un archivo de audio para escucharlo", new Runnable() { public void run() { pick(R_PLAY, "audio/*"); } }),
        btn("Detener la reproducción y volver al inicio", new Runnable() { public void run() { doStop(); } })));
    root.addView(row(btn("Escuchar solo el trozo seleccionado", new Runnable() { public void run() { playSelection(); } }),
        btn("Decir en qué posición del audio estoy", new Runnable() { public void run() { say(whereText()); } })));

    scroll = new ScrollView(this); scroll.setFillViewport(true);
    LinearLayout body = new LinearLayout(this); body.setOrientation(LinearLayout.VERTICAL); bodyView = body;
    root.addView(body, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

    section(body, "Ir a otro lugar", true,
        row(btn("Retroceder 10 segundos", mv(-10 * SR)), btn("Avanzar 10 segundos", mv(10 * SR))),
        row(btn("Retroceder 1 segundo", mv(-SR)), btn("Avanzar 1 segundo", mv(SR))),
        row(btn("Retroceder una décima de segundo", mv(-SR / 10)), btn("Avanzar una décima de segundo", mv(SR / 10))),
        row(btn("Ir al inicio del audio", new Runnable() { public void run() { goTo(0); } }), btn("Ir al final del audio", new Runnable() { public void run() { goTo(data.length); } })),
        row(btn("Ir a un minuto y segundo exactos…", new Runnable() { public void run() { dlgGoTo(); } }),
            btn("Acercar la vista de la onda", new Runnable() { public void run() { setZoom(zoom * 2); } }), btn("Alejar la vista de la onda", new Runnable() { public void run() { setZoom(zoom / 2); } })));
    section(body, "Selección", true,
        row(btn("Marcar aquí el inicio de la selección", new Runnable() { public void run() { selA = cursor; selMsg("Inicio marcado en " + tl(cursor)); } }),
            btn("Marcar aquí el fin de la selección", new Runnable() { public void run() { selB = cursor; selMsg("Fin marcado en " + tl(cursor)); } })),
        row(btn("Seleccionar todo el audio", new Runnable() { public void run() { selA = 0; selB = data.length; selMsg("Todo seleccionado"); } }),
            btn("Seleccionar un rango por tiempo…", new Runnable() { public void run() { dlgRange(); } })),
        row(btn("Quitar la selección", new Runnable() { public void run() { selA = selB = -1; selMsg("Selección quitada"); } })));
    openEdit = section(body, "Editar", true,
        row(btn("Cortar audio seleccionado", new Runnable() { public void run() { opCut(); } }), btn("Copiar audio seleccionado", new Runnable() { public void run() { opCopy(); } })),
        row(btn("Pegar audio en la posición actual", new Runnable() { public void run() { opPaste(); } }), btn("Borrar audio seleccionado", new Runnable() { public void run() { opDelete(); } })),
        row(btn("Recortar: dejar solo el audio seleccionado", new Runnable() { public void run() { opTrim(); } })),
        row(btn("Poner en silencio el audio seleccionado", new Runnable() { public void run() { opSilence(); } }), btn("Insertar 1 segundo de silencio aquí", new Runnable() { public void run() { opInsertSilence(); } })),
        row(btn("Deshacer el último cambio", new Runnable() { public void run() { opUndo(); } }), btn("Rehacer el cambio deshecho", new Runnable() { public void run() { opRedo(); } })));
    editHeader = lastHeader;
    section(body, "Silencios", false,
        row(btn("Cortar silencio al principio del audio", new Runnable() { public void run() { opCutLead(); } })),
        row(btn("Cortar silencio al final del audio", new Runnable() { public void run() { opCutTrail(); } })),
        row(btn("Acortar silencios largos del audio…", new Runnable() { public void run() { dlgTruncate(); } })));
    section(body, "Pistas: voz y resto", false,
        row(btn("Crear pista: separar voz y resto…", new Runnable() { public void run() { dlgSeparate(); } })),
        row(btn("Quitar la voz de una canción (karaoke)…", new Runnable() { public void run() { dlgSeparate(); } })),
        row(btn("Cambiar a la otra pista", new Runnable() { public void run() { opSwapTrack(); } })));
    section(body, "Volumen", false,
        row(btn("Subir el volumen del audio", gain(1.4142)), btn("Bajar el volumen del audio", gain(0.7071))),
        row(btn("Normalizar: subir al volumen máximo sin distorsión", new Runnable() { public void run() { opNormalize(); } })),
        row(btn("Subir el volumen poco a poco al inicio", new Runnable() { public void run() { opFade(true); } }), btn("Bajar el volumen poco a poco al final", new Runnable() { public void run() { opFade(false); } })),
        row(btn("Invertir el audio: que suene al revés", new Runnable() { public void run() { opReverse(); } })));
    section(body, "Estéreo", false,
        row(btn("Convertir un archivo a estéreo…", new Runnable() { public void run() { pick(R_STEREO, "*/*"); } })),
        row(btn("Mono a estéreo, ensanchar…", new Runnable() { public void run() { dlgEffectByName("Mono a estéreo"); } })),
        row(btn("Ancho estéreo…", new Runnable() { public void run() { dlgEffectByName("Ancho estéreo"); } }), btn("Balance izquierda y derecha…", new Runnable() { public void run() { dlgEffectByName("Balance"); } })),
        row(btn("Intercambiar izquierda y derecha", new Runnable() { public void run() { opSwap(); } }), btn("Convertir a mono", new Runnable() { public void run() { opMono(); } })),
        row(btn("¿Este audio es mono o estéreo?", new Runnable() { public void run() { opAnalyze(); } })));
    LinearLayout fxRows = new LinearLayout(this); fxRows.setOrientation(LinearLayout.VERTICAL);
    final Dsp.Fx[] fxs = Dsp.all();
    for (int i = 0; i < fxs.length; i++) { final Dsp.Fx f = fxs[i]; Button fb = btn(f.name, new Runnable() { public void run() { dlgEffect(f); } }); fxRows.addView(fb); }
    section(body, "Efectos de sonido", false, fxRows);
    section(body, "Archivo", false,
        row(btn("Empezar un proyecto nuevo", new Runnable() { public void run() { opNew(); } }), btn("Abrir un audio o video para editar…", new Runnable() { public void run() { pick(R_OPEN, "*/*"); } })),
        row(btn("Insertar un archivo de audio en esta posición…", new Runnable() { public void run() { pick(R_INSERT, "*/*"); } }), btn("Mezclar un archivo de audio en esta posición…", new Runnable() { public void run() { pick(R_MIX, "*/*"); } })),
        row(btn("Guardar el audio: elegir nombre, formato y carpeta…", new Runnable() { public void run() { dlgSave(); } })),
        row(btn("Guardar el audio como WAV", new Runnable() { public void run() { saveAs(R_WAV, "audio/x-wav", ".wav"); } }), btn("Guardar el audio como MP3", new Runnable() { public void run() { dlgMp3(); } })),
        row(btn("Guardar el audio como M4A (AAC)", new Runnable() { public void run() { saveAs(R_M4A, "audio/mp4", ".m4a"); } })));
    section(body, "Texto a voz", false,
        row(btn("Convertir un texto escrito en audio con voz…", new Runnable() { public void run() { dlgTts(); } })));
    section(body, "Video", false,
        row(btn("Sacar el audio de un video como MP3…", new Runnable() { public void run() { pick(R_OPEN, "video/*"); } })),
        row(btn("Recortar un video: elegir inicio y fin…", new Runnable() { public void run() { pick(R_VTRIM, "video/*"); } })),
        row(btn("Reemplazar el audio de un video con este audio…", new Runnable() { public void run() { pick(R_VADD, "video/*"); } })));
    themeBtn = btn("tema", new Runnable() { public void run() { themeIdx = (themeIdx + 1) % 3; prefs.edit().putInt("theme", themeIdx).apply(); applyTheme(rootView); updSettingsLabels(); say("Tema " + themeNames[themeIdx] + "."); } });
    soundBtn = btn("sonidos", new Runnable() { public void run() { sounds = !sounds; prefs.edit().putBoolean("sounds", sounds).apply(); updSettingsLabels(); say(sounds ? "Sonidos de confirmación activados." : "Sonidos de confirmación desactivados."); beep(ToneGenerator.TONE_PROP_ACK); } });
    welcomeBtn = btn("bienvenida", new Runnable() { public void run() { welcome = !welcome; prefs.edit().putBoolean("welcome", welcome).apply(); updSettingsLabels(); say(welcome ? "Mensaje de bienvenida activado." : "Mensaje de bienvenida desactivado."); } });
    voxBtn = btn("voz", new Runnable() { public void run() { voxOn = !voxOn; prefs.edit().putBoolean("vox", voxOn).apply(); updSettingsLabels(); say(voxOn ? "La app dirá Procesado con su propia voz al terminar. Si tu lector ya lo dice, puedes desactivarla." : "La voz propia de Procesado está desactivada."); if (voxOn && voxReady) vox.speak("Procesado", TextToSpeech.QUEUE_FLUSH, null, "t"); } });
    updSettingsLabels();
    section(body, "Ajustes y ayuda", false, row(themeBtn), row(soundBtn), row(welcomeBtn), row(voxBtn),
        row(btn("Ayuda: cómo usar el editor con TalkBack", new Runnable() { public void run() { dlgHelp(); } })),
        row(btn("Buscar actualización", new Runnable() { public void run() { checkUpdate(true); } })));
    TextView about = new TextView(this); about.setText("ol producciones editor de audio para Android, versión " + APP_VER + ", creado por Osvaldo Luis Ortiz Martínez, de ol producciones. Audio estéreo a 44100 Hz."); about.setPadding(dp(8), dp(12), dp(8), dp(24));
    body.addView(about);
    TextView licH = new TextView(this); licH.setText("Términos de licencia"); licH.setTextSize(20); licH.setTypeface(null, android.graphics.Typeface.BOLD);
    if (Build.VERSION.SDK_INT >= 28) licH.setAccessibilityHeading(true);
    licH.setPadding(dp(8), dp(4), dp(8), dp(4)); body.addView(licH);
    TextView lic = new TextView(this); lic.setText(licencia()); lic.setTextSize(15); lic.setPadding(dp(8), 0, dp(8), dp(24)); body.addView(lic);

    rootView = root; scroll.addView(root); setContentView(scroll); applyTheme(root);
    scroll.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() { public WindowInsets onApplyWindowInsets(View v, WindowInsets in) {
      v.setPadding(in.getSystemWindowInsetLeft(), in.getSystemWindowInsetTop(), in.getSystemWindowInsetRight(), in.getSystemWindowInsetBottom()); return in; } });
    h.post(poll);
    refresh();
    if (welcome && b == null) {
      h.postDelayed(new Runnable() { public void run() { say("Bienvenidos a ol producciones. Un editor creado por Osvaldo Luis Ortiz Martínez, de ol producciones."); } }, 1500);
    }
    UpdateReceiver.schedule(this);
    onUpdateIntent(getIntent());
    if (b == null) h.postDelayed(new Runnable() { public void run() { checkUpdate(false); } }, 6000);
  }

  /** Texto de la licencia, leído del propio APK (assets/LICENCIA.txt), el mismo que se publica en GitHub. */
  String licencia() {
    try {
      java.io.InputStream in = getAssets().open("LICENCIA.txt");
      java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream(); byte[] b = new byte[4096]; int n;
      while ((n = in.read(b)) > 0) o.write(b, 0, n); in.close();
      return new String(o.toByteArray(), "UTF-8");
    } catch (Exception e) { return "Los términos de licencia están en el archivo LICENCIA.txt dentro de la aplicación."; }
  }

  // ---------- actualización desde GitHub ----------
  static final String APP_VER = "3.2";
  boolean updBusy;
  /** Revisa si hay una versión nueva en GitHub. Automática al abrir (callada si no hay nada) o manual con el botón. */
  void checkUpdate(final boolean manual) {
    if (updBusy) return; updBusy = true;
    if (manual) say("Buscando actualización…");
    Update.check(APP_VER, new Update.Cb() {
      public void newer(final String ver, final String url) {
        updBusy = false;
        offerUpdate(ver, url);
      }
      public void none(String why) {
        updBusy = false;
        if (manual) say("latest".equals(why) ? "Ya tienes la última versión: " + APP_VER + "." : "No se pudo comprobar la actualización. Revisa tu conexión a internet.");
      }
    });
  }
  void offerUpdate(String ver, final String url) {
    say("Hay una nueva versión: " + ver + ". Toca Actualizar para instalarla.");
    new AlertDialog.Builder(this).setTitle("Actualización disponible")
        .setMessage("Hay una nueva versión " + ver + " de ol producciones editor de audio para Android. Tienes la " + APP_VER + ". ¿Descargar e instalar ahora?")
        .setPositiveButton("Actualizar", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) { downloadUpdate(url); } })
        .setNegativeButton("Ahora no", null).show();
  }

  @Override protected void onNewIntent(Intent i) {
    super.onNewIntent(i);
    onUpdateIntent(i);
  }

  /** Si la app se abrió desde la notificación de actualización, ofrece instalarla enseguida. */
  void onUpdateIntent(Intent i) {
    if (i == null) return;
    String url = i.getStringExtra("upd_url");
    if (url != null) { i.removeExtra("upd_url"); offerUpdate(i.getStringExtra("upd_ver"), url); }
  }

  void downloadUpdate(String url) {
    say("Descargando la actualización…");
    Update.download(this, url, new Update.Dl() {
      public void ok() { say("Actualización descargada. Abriendo el instalador; confirma la instalación cuando aparezca."); try { Update.install(MainActivity.this); } catch (Exception e) { say("No se pudo abrir el instalador."); } }
      public void fail() { say("No se pudo descargar la actualización. Inténtalo de nuevo."); }
    });
  }

  Runnable mv(final int d) { return new Runnable() { public void run() { goTo(cursor + d); } }; }
  Runnable gain(final double g) { return new Runnable() { public void run() { opGain(g); } }; }

  void goTo(int s) {
    boolean was = playing && playIsMain; if (was) stopPlay();
    cursor = Math.max(0, Math.min(data.length, s)); refresh();
    say("Posición: " + tl(cursor));
    if (was) playFromCursor();
  }
  void setZoom(int z) { zoom = Math.max(1, Math.min(64, z)); version++; refresh(); say(zoom == 1 ? "Vista completa" : "Vista acercada " + zoom + " veces"); }
  void selMsg(String m) {
    beep(ToneGenerator.TONE_PROP_BEEP);
    if (hasSel()) m += ". Selección de " + tl(selLo()) + " a " + tl(selHi()) + ", dura " + tl(selHi() - selLo());
    refresh(); say(m);
  }
  String whereText() {
    String s = "Posición " + tl(cursor) + " de " + tl(data.length) + ".";
    if (hasSel()) s += " Selección de " + tl(selLo()) + " a " + tl(selHi()) + ".";
    else s += " Sin selección.";
    return s;
  }

  void refresh() { refresh(true); }
  void refresh(boolean seekToo) {
    String s = fileName + "\nPosición " + tl(cursor) + " de " + tl(data.length);
    if (hasSel()) s += "\nSelección: " + tl(selLo()) + " a " + tl(selHi());
    if (recording) s += "\nGrabando… nivel " + peakDb(recPeak);
    info.setText(s);
    if (seekToo) seek.setProgress(data.length == 0 ? 0 : (int) ((long) cursor * 1000 / data.length));
    seek.setContentDescription("Posición en el audio");
    if (Build.VERSION.SDK_INT >= 30) seek.setStateDescription(tl(cursor) + " de " + tl(data.length));
    recBtn.setText(recording ? "Detener la grabación" : "Grabar audio con el micrófono");
    recBtn.setContentDescription(recBtn.getText());
    wave.invalidate();
  }
  String peakDb(int p) { if (p <= 0) return "silencio"; return String.format(Locale.US, "%.0f dB", 20 * Math.log10(p / 32768.0)); }

  final Runnable poll = new Runnable() { public void run() {
    if (playing && playIsMain) { cursor = Math.min(data.length, livePos); refresh(); }
    else if (recording) refresh(false);
    h.postDelayed(this, 150);
  } };

  // ---------- reproduccion ----------
  void doPlay() {
    if (recording) { say("Primero detén la grabación."); return; }
    if (playing && playIsMain) { say("Ya está reproduciendo."); return; }
    stopPlay(); playFromCursor();
  }
  void doPause() {
    if (playing && playIsMain) { stopPlay(); refresh(); say("Pausa en " + tl(cursor) + ". Toca Reproducir para seguir."); }
    else say("No se está reproduciendo nada.");
  }
  void doStop() { stopPlay(); cursor = 0; refresh(); say("Detenido. Volví al inicio."); }
  void goEdit() {
    if (openEdit != null) openEdit.run();
    scroll.post(new Runnable() { public void run() {
      scroll.smoothScrollTo(0, Math.max(0, bodyView.getTop() + editHeader.getTop()));
      editHeader.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null);
    } });
    say("Editar: aquí están cortar, copiar, pegar, borrar, deshacer y más. Marca una selección con inicio y fin en la sección Selección.");
  }
  void playFromCursor() {
    if (data.length == 0) { say("No hay audio. Abre un archivo o graba."); return; }
    int from = cursor >= data.length ? 0 : cursor;
    int to = (hasSel() && from >= selLo() && from < selHi()) ? selHi() : data.length;
    startPlay(data, from, to, true);
    say("Reproduciendo desde " + tl(from));
  }
  void playSelection() {
    if (!hasSel()) { say("No hay selección. Marca inicio y fin primero."); return; }
    stopPlay(); cursor = selLo(); startPlay(data, selLo(), selHi(), true); say("Reproduciendo la selección");
  }
  void startPlay(final int[] src, final int from, final int to, final boolean main) {
    stopPlay(); if (mpPlaying()) plPause();
    if (from >= to) return;
    paused = false; playing = true; playIsMain = main; livePos = from; lastPos = from; playSrc = src; playFrom = from; playTo = to;
    keepOn(true);
    playThread = new Thread(new Runnable() { public void run() {
      AudioTrack t = null;
      try {
        int min = AudioTrack.getMinBufferSize(SR, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT);
        t = new AudioTrack(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build(),
            new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(SR).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build(),
            Math.max(min, SR) * 2, AudioTrack.MODE_STREAM, AudioManager.AUDIO_SESSION_ID_GENERATE);
        track = t; t.play();
        int pos = from; short[] buf = new short[4096 * 2];
        while (playing && pos < to) {
          int n = Math.min(4096, to - pos);
          for (int i = 0; i < n; i++) { int v = src[pos + i]; buf[2 * i] = (short) (v >> 16); buf[2 * i + 1] = (short) v; }
          int w = t.write(buf, 0, n * 2); if (w <= 0) break; pos += w / 2;
          livePos = from + Math.min(t.getPlaybackHeadPosition(), pos - from);
        }
        if (pos >= to) {
          while (playing && t.getPlaybackHeadPosition() < to - from) { livePos = from + t.getPlaybackHeadPosition(); Thread.sleep(20); }
        }
        lastPos = playing ? to : Math.min(to, from + t.getPlaybackHeadPosition());
      } catch (Exception e) { lastPos = livePos; }
      finally { try { if (t != null) { t.stop(); t.release(); } } catch (Exception e) {} }
      final boolean natural = playing; playing = false;
      h.post(new Runnable() { public void run() { if (!playing) keepOn(false); if (main && natural) { cursor = Math.min(data.length, lastPos); say("Fin de la reproducción"); } refresh(); } });
    } });
    playThread.start();
  }
  boolean pausePlay() { if (!playing || track == null) return false; try { track.pause(); paused = true; return true; } catch (Exception e) { return false; } }
  boolean resumePlay() { if (!playing || track == null) return false; try { track.play(); paused = false; return true; } catch (Exception e) { return false; } }
  void stopPlay() {
    paused = false;
    if (!playing && playThread == null) return;
    boolean main = playIsMain; playing = false;
    try { AudioTrack t = track; if (t != null) { t.pause(); t.flush(); } } catch (Exception e) {}
    try { if (playThread != null) playThread.join(800); } catch (Exception e) {}
    playThread = null;
    if (main) cursor = Math.max(0, Math.min(data.length, lastPos > 0 || livePos == 0 ? Math.max(lastPos, livePos) : livePos));
    keepOn(false);
  }

  // ---------- grabacion ----------
  void toggleRec() {
    if (recording) { stopRec(); return; }
    if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
      say("Necesito permiso para usar el micrófono. Acéptalo en la ventana que aparece.");
      requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, R_PERM); return;
    }
    startRec();
  }
  @Override public void onRequestPermissionsResult(int rc, String[] p, int[] r) {
    if (rc == R_PERM) { if (r.length > 0 && r[0] == PackageManager.PERMISSION_GRANTED) startRec(); else say("Sin permiso de micrófono no puedo grabar."); }
  }
  void startRec() {
    stopPlay(); recBuf = new Media.ShortList(); recPeak = 0; recording = true; getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    recThread = new Thread(new Runnable() { public void run() {
      AudioRecord r = null;
      try {
        int min = AudioRecord.getMinBufferSize(SR, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        r = new AudioRecord(MediaRecorder.AudioSource.MIC, SR, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min, SR) * 2);
        r.startRecording(); short[] b = new short[4096];
        while (recording) {
          int n = r.read(b, 0, b.length); if (n <= 0) continue;
          int pk = 0; for (int i = 0; i < n; i++) pk = Math.max(pk, Math.abs((int) b[i]));
          recPeak = pk; synchronized (recBuf) { recBuf.add(b, n); }
        }
      } catch (Exception e) { final String m = e.getMessage(); h.post(new Runnable() { public void run() { say("Error al grabar: " + m); } }); }
      finally { try { if (r != null) { r.stop(); r.release(); } } catch (Exception e) {} }
    } });
    recThread.start(); say("Grabando. Toca de nuevo para detener."); refresh();
  }
  void stopRec() {
    recording = false;
    try { if (recThread != null) recThread.join(1500); } catch (Exception e) {}
    keepOn(false);
    short[] rm; synchronized (recBuf) { rm = recBuf.toArray(); }
    int[] r = new int[rm.length]; for (int i = 0; i < rm.length; i++) r[i] = Pcm.pack(rm[i], rm[i]);
    if (r.length > 0) { push(); insertAt(cursor, r); cursor += r.length; say("Grabación lista: " + tl(r.length) + ", insertada en el proyecto."); }
    else say("No se grabó nada.");
    refresh();
  }

  // ---------- edicion ----------
  void push() { undo.push(new Snap(data, cursor)); while (undo.size() > 12) undo.removeLast(); redo.clear(); }
  void setData(int[] d) { data = d; version++; }
  void insertAt(int pos, int[] ins) {
    int[] r = new int[data.length + ins.length];
    System.arraycopy(data, 0, r, 0, pos); System.arraycopy(ins, 0, r, pos, ins.length); System.arraycopy(data, pos, r, pos + ins.length, data.length - pos);
    setData(r);
  }
  int lo() { return hasSel() ? selLo() : 0; }
  int hi() { return hasSel() ? selHi() : data.length; }
  boolean needSel(String what) { if (!hasSel()) { beep(ToneGenerator.TONE_PROP_NACK); say("Para " + what + " primero marca una selección: inicio y fin."); return false; } return true; }
  boolean needData() { if (data.length == 0) { say("No hay audio todavía."); return false; } return true; }
  String scopeText() { return hasSel() ? "la selección" : "todo el audio"; }

  void opCut() {
    if (!needSel("cortar")) return; stopPlay();
    int a = selLo(), b = selHi(); clip = Arrays.copyOfRange(data, a, b); push();
    int[] r = new int[data.length - (b - a)]; System.arraycopy(data, 0, r, 0, a); System.arraycopy(data, b, r, a, data.length - b);
    setData(r); cursor = a; selA = selB = -1; refresh(); say("Cortado: " + tl(clip.length) + ". Quedó en la memoria para pegar.");
  }
  void opCopy() {
    if (!needSel("copiar")) return; clip = Arrays.copyOfRange(data, selLo(), selHi()); say("Copiado: " + tl(clip.length) + ".");
  }
  void opPaste() {
    if (clip == null) { say("No hay nada copiado. Primero corta o copia una selección."); return; }
    stopPlay(); push(); insertAt(cursor, clip); int at = cursor; cursor += clip.length; selA = selB = -1; refresh();
    say("Pegado " + tl(clip.length) + " en " + tl(at) + ".");
  }
  void opDelete() {
    if (!needSel("borrar")) return; stopPlay(); int a = selLo(), b = selHi(); push();
    int[] r = new int[data.length - (b - a)]; System.arraycopy(data, 0, r, 0, a); System.arraycopy(data, b, r, a, data.length - b);
    setData(r); cursor = a; selA = selB = -1; refresh(); say("Borrado " + tl(b - a) + ".");
  }
  void opTrim() {
    if (!needSel("recortar")) return; stopPlay(); push(); setData(Arrays.copyOfRange(data, selLo(), selHi())); cursor = 0; selA = selB = -1; refresh();
    say("Recortado. El audio ahora dura " + tl(data.length) + ".");
  }
  void opSilence() {
    if (!needSel("silenciar")) return; stopPlay(); push(); int[] r = data.clone(); Arrays.fill(r, selLo(), selHi(), 0); setData(r); refresh(); say("Selección silenciada.");
  }
  void opInsertSilence() { stopPlay(); push(); insertAt(cursor, new int[SR]); refresh(); say("Insertado 1 segundo de silencio en " + tl(cursor) + "."); }
  void opUndo() {
    if (undo.isEmpty()) { say("No hay nada que deshacer."); return; } stopPlay();
    redo.push(new Snap(data, cursor)); Snap s = undo.pop(); setData(s.d); cursor = Math.min(s.cur, data.length); selA = selB = -1; refresh(); say("Deshecho.");
  }
  void opRedo() {
    if (redo.isEmpty()) { say("No hay nada que rehacer."); return; } stopPlay();
    undo.push(new Snap(data, cursor)); Snap s = redo.pop(); setData(s.d); cursor = Math.min(s.cur, data.length); selA = selB = -1; refresh(); say("Rehecho.");
  }
  void opGain(double g) {
    if (!needData()) return; stopPlay(); push(); int[] r = data.clone();
    for (int i = lo(); i < hi(); i++) r[i] = Pcm.pack(Pcm.clip16(Pcm.L(r[i]) * g), Pcm.clip16(Pcm.R(r[i]) * g));
    setData(r); refresh(); say((g > 1 ? "Volumen subido 3 decibeles en " : "Volumen bajado 3 decibeles en ") + scopeText() + ".");
  }
  void opNormalize() {
    if (!needData()) return; int pk = 1; for (int i = lo(); i < hi(); i++) pk = Math.max(pk, Math.max(Math.abs(Pcm.L(data[i])), Math.abs(Pcm.R(data[i]))));
    stopPlay(); push(); double g = 0.95 * 32767 / pk; int[] r = data.clone();
    for (int i = lo(); i < hi(); i++) r[i] = Pcm.pack(Pcm.clip16(Pcm.L(r[i]) * g), Pcm.clip16(Pcm.R(r[i]) * g));
    setData(r); refresh(); say("Normalizado " + scopeText() + ".");
  }
  void opFade(boolean in) {
    if (!needData()) return; stopPlay(); push(); int[] r = data.clone(); int a = lo(), b = hi(), n = Math.max(1, b - a);
    for (int i = a; i < b; i++) { double f = (double) (i - a) / n; if (!in) f = 1 - f; r[i] = Pcm.pack(Pcm.clip16(Pcm.L(r[i]) * f), Pcm.clip16(Pcm.R(r[i]) * f)); }
    setData(r); refresh(); say((in ? "Entrada gradual aplicada a " : "Salida gradual aplicada a ") + scopeText() + ".");
  }
  void opReverse() {
    if (!needData()) return; stopPlay(); push(); int[] r = data.clone(); int a = lo(), b = hi();
    for (int i = 0; i < b - a; i++) r[a + i] = data[b - 1 - i];
    setData(r); refresh(); say("Invertido " + scopeText() + ".");
  }
  void opSwap() {
    if (!needData()) return; stopPlay(); push(); int[] r = data.clone();
    for (int i = lo(); i < hi(); i++) r[i] = Pcm.pack(Pcm.R(r[i]), Pcm.L(r[i]));
    setData(r); refresh(); say("Canales izquierdo y derecho intercambiados en " + scopeText() + ".");
  }
  void opMono() {
    if (!needData()) return; stopPlay(); push(); int[] r = data.clone();
    for (int i = lo(); i < hi(); i++) { int m = (Pcm.L(r[i]) + Pcm.R(r[i])) / 2; r[i] = Pcm.pack(m, m); }
    setData(r); refresh(); say("Convertido a mono en " + scopeText() + ".");
  }
  void opNew() {
    stopPlay(); push(); setData(new int[0]); cursor = 0; selA = selB = -1; fileName = "Proyecto nuevo"; refresh(); say("Proyecto nuevo y vacío. Puedes deshacer.");
  }

  // ---------- dialogos ----------
  double parseTime(String s) {
    s = s.trim().replace(',', '.'); if (s.isEmpty()) return -1;
    try {
      if (s.contains(":")) { String[] p = s.split(":"); double t = 0; for (String x : p) t = t * 60 + Double.parseDouble(x); return t; }
      return Double.parseDouble(s);
    } catch (Exception e) { return -1; }
  }
  EditText field(String hint, String val) {
    EditText e = new EditText(this); e.setHint(hint); e.setContentDescription(hint); e.setText(val); e.setTextSize(18);
    e.setInputType(InputType.TYPE_CLASS_TEXT); return e;
  }
  void dlgGoTo() {
    LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); l.setPadding(dp(16), dp(8), dp(16), 0);
    final EditText e = field("Tiempo en segundos, o minutos:segundos", ""); l.addView(e);
    new AlertDialog.Builder(this).setTitle("Ir a un tiempo").setView(l)
        .setPositiveButton("Ir", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) {
          double t = parseTime(e.getText().toString()); if (t < 0) say("No entendí ese tiempo."); else goTo((int) (t * SR)); } })
        .setNegativeButton("Cancelar", null).show();
  }
  void dlgRange() {
    LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); l.setPadding(dp(16), dp(8), dp(16), 0);
    final EditText a = field("Desde (segundos o minutos:segundos)", ""), b = field("Hasta (segundos o minutos:segundos)", ""); l.addView(a); l.addView(b);
    new AlertDialog.Builder(this).setTitle("Seleccionar rango").setView(l)
        .setPositiveButton("Seleccionar", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) {
          double x = parseTime(a.getText().toString()), y = parseTime(b.getText().toString());
          if (x < 0 || y < 0 || y <= x) { say("Los tiempos no son válidos. «Hasta» debe ser mayor que «Desde»."); return; }
          selA = Math.min(data.length, (int) (x * SR)); selB = Math.min(data.length, (int) (y * SR)); cursor = selA; selMsg("Rango seleccionado"); } })
        .setNegativeButton("Cancelar", null).show();
  }
  void dlgMp3() {
    if (!needData()) return;
    final String[] o = {"96 kbps, ligero", "128 kbps, normal", "192 kbps, alta calidad", "256 kbps, muy alta", "320 kbps, máxima calidad"}; final int[] k = {96, 128, 192, 256, 320};
    new AlertDialog.Builder(this).setTitle("Calidad del MP3").setItems(o, new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) {
      pendingKbps = k[w]; saveAs(R_MP3, "audio/mpeg", ".mp3"); } }).show();
  }

  void dlgEffectByName(String prefix) {
    for (Dsp.Fx f : Dsp.all()) if (f.name.startsWith(prefix)) { dlgEffect(f); return; }
  }
  void opAnalyze() {
    if (!needData()) return; int diff = 0; long n = data.length;
    for (int i = 0; i < data.length; i++) if (Math.abs(Pcm.L(data[i]) - Pcm.R(data[i])) > 64) diff++;
    if (diff == 0) say("Este audio es mono: los dos lados son iguales. Puedes ensancharlo con Mono a estéreo.");
    else say("Este audio es estéreo: los dos lados se diferencian en el " + Math.max(1, Math.round(100.0 * diff / n)) + " por ciento del tiempo.");
  }
  void dlgHelp() {
    String t = "Con TalkBack: desliza a la derecha para pasar de un botón al siguiente. Los títulos de sección (Ir a otro lugar, Selección, Editar, Silencios, Pistas, Volumen, Estéreo, Efectos, Archivo, Texto a voz, Video, Ajustes) son encabezados: usa la navegación por encabezados de TalkBack para saltar entre ellos. Toca dos veces un título para abrir o cerrar la sección.\n\n"
        + "Botones grandes de arriba: Grabar audio con el micrófono, Reproducir el audio, Pausar la reproducción e Ir a las herramientas de edición. Reproductor abre un audio y lo reproduce. Detener vuelve al inicio.\n\n"
        + "Mezclador: toca el botón morado Mezclador. Elige una música, ajusta el volumen de la voz y de la música, y deja activada la bajada automática: la música baja sola cuando hablas y sube cuando terminas. Escucha la vista previa y toca Aplicar mezcla al proyecto.\n\n"
        + "Barra de posición: desliza arriba o abajo para mover 1 segundo. En acciones personalizadas de TalkBack hay atrás y adelante 10 segundos y 0,1 segundos.\n\n"
        + "Para cortar: ve al inicio, toca Marcar inicio aquí, ve al final, toca Marcar fin aquí, y toca Cortar. Cada acción dice en voz alta qué hizo. Deshacer vuelve atrás hasta 12 pasos.\n\n"
        + "Silencios: Cortar silencio del principio y del final quitan el silencio de las puntas del archivo (dejan 0,05 s). Truncar silencio acorta los silencios largos de en medio: eliges el umbral, el silencio mínimo y cuánto se deja; Analizar te dice cuántos hay antes de aplicar. Todo se puede deshacer.\n\n"
        + "Unir canciones: añade varias canciones, ponlas en orden, elige el fundido y toca Unir canciones en un solo audio. Dice Procesado y abre Guardar con MP3 a 320 kbps elegido.\n\n"
        + "Convertir: Audio a video hace un video con una foto fija y un audio. Video a audio saca el sonido de un video, lo deja en el proyecto y te deja guardarlo en MP3, WAV o M4A.\n\n"
        + "Guardar: toca el botón azul verdoso Guardar audio. Elige el nombre, el formato (MP3, WAV o M4A) y toca Elegir carpeta una sola vez; la app recuerda la carpeta. Luego toca Guardar.\n\n"
        + "Reducción de ruido profesional: toca Reducción de ruido profesional, elige Normal o Fuerte y aplica. Mide el ruido de tu audio, lo quita y deja silencio entre las palabras. Con ajuste manual: en Efectos de sonido, selecciona un tramo de solo ruido, toca Aprender ruido de la selección y aplica. La puerta de ruido profesional silencia el ruido entre palabras. Pistas: separa lo que está al centro del estéreo de lo que está a los lados, para dejar solo la voz o quitarla (karaoke); no es inteligencia artificial y no queda perfecto.\n\n"
        + "Tono y volumen profesional: en Efectos de sonido están el Compresor profesional, el Ecualizador paramétrico de 5 bandas y Remasterizar (brillo y presencia), con ajustes ya preparados como Voz de radio, Brillo y Remasterizar. Empieza por un ajuste preparado, escucha la vista previa y cambia poco a poco.\n\n"
        + "Efectos: elige un efecto, ajusta cada parámetro con la barra o los botones Menos y Más, toca Escuchar vista previa (con Pausar, Detener y Terminar) y luego Aplicar efecto. Mientras se aplica, un botón Cancelar proceso descarta el resultado.\n\n"
        + "Lectores de pantalla: la app usa los controles estándar de Android, con nombres, encabezados y estados, y los mensajes se anuncian como región activa; debería funcionar con TalkBack y con otros lectores de Android.\n\n"
        + "Los sonidos de confirmación suenan al marcar inicio y fin, y avisan cuando falta una selección. Se pueden apagar en Ajustes.";
    new AlertDialog.Builder(this).setTitle("Ayuda").setMessage(t).setPositiveButton("Cerrar", null).show();
  }

  /** Ventana de un efecto: parametros con barras y botones menos/mas, vista previa y aplicar. */
  void dlgEffect(final Dsp.Fx fx) {
    if (!needData()) return;
    final double[] v = fx.defaults(); final int np = fx.ps.length;
    final Dialog dlg = new Dialog(this, android.R.style.Theme_DeviceDefault_NoActionBar);
    ScrollView sv = new ScrollView(this); final LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); l.setPadding(dp(12), dp(12), dp(12), dp(12)); sv.addView(l);
    TextView t = new TextView(this); t.setText(fx.name); t.setTextSize(22); t.setTypeface(null, android.graphics.Typeface.BOLD); if (Build.VERSION.SDK_INT >= 28) t.setAccessibilityHeading(true); l.addView(t);
    TextView hp = new TextView(this); hp.setText(fx.help + " Se aplica a " + scopeText() + "."); hp.setTextSize(16); l.addView(hp);
    final SeekBar[] sbs = new SeekBar[np]; final TextView[] lbs = new TextView[np];
    final Runnable[] updAll = new Runnable[1];
    for (int i = 0; i < np; i++) {
      final int idx = i; final Dsp.P p = fx.ps[i]; final int steps = (int) Math.round((p.max - p.min) / p.step);
      final TextView lb = new TextView(this); lb.setTextSize(17); lb.setPadding(0, dp(12), 0, 0); l.addView(lb); lbs[i] = lb;
      final SeekBar sb = new SeekBar(this); sb.setMax(steps); sbs[i] = sb; l.addView(sb);
      Button minus = btn("Menos", null), plus = btn("Más", null);
      minus.setContentDescription("Menos " + p.name); plus.setContentDescription("Más " + p.name);
      final Runnable upd = new Runnable() { public void run() {
        String vs = fmtVal(v[idx], p); lb.setText(p.name + ": " + vs);
        sb.setContentDescription(p.name); if (Build.VERSION.SDK_INT >= 30) sb.setStateDescription(vs);
      } };
      sb.setProgress((int) Math.round((v[i] - p.min) / p.step)); upd.run();
      sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
        public void onProgressChanged(SeekBar s, int pr, boolean u) { v[idx] = p.min + pr * p.step; upd.run(); }
        public void onStartTrackingTouch(SeekBar s) {} public void onStopTrackingTouch(SeekBar s) {} });
      minus.setOnClickListener(new View.OnClickListener() { public void onClick(View x) { sb.setProgress(Math.max(0, sb.getProgress() - 1)); sb.announceForAccessibility(fmtVal(v[idx], p)); } });
      plus.setOnClickListener(new View.OnClickListener() { public void onClick(View x) { sb.setProgress(Math.min(steps, sb.getProgress() + 1)); sb.announceForAccessibility(fmtVal(v[idx], p)); } });
      l.addView(row(minus, plus));
    }
    updAll[0] = new Runnable() { public void run() {
      for (int i = 0; i < np; i++) { Dsp.P p = fx.ps[i]; sbs[i].setProgress((int) Math.round((v[i] - p.min) / p.step)); lbs[i].setText(p.name + ": " + fmtVal(v[i], p)); }
    } };
    if (fx.presets.length > 0) {
      TextView ph = new TextView(this); ph.setText("Ajustes ya preparados"); ph.setTextSize(18); ph.setTypeface(null, android.graphics.Typeface.BOLD); ph.setPadding(0, dp(16), 0, 0);
      if (Build.VERSION.SDK_INT >= 28) ph.setAccessibilityHeading(true); l.addView(ph);
      for (int i = 0; i < fx.presets.length; i++) {
        final double[] pr = fx.presets[i];
        l.addView(btn(fx.presetNames[i], new Runnable() { public void run() {
          System.arraycopy(pr, 0, v, 0, np); updAll[0].run(); say("Ajuste cargado."); } }));
      }
    }
    final TextView st = new TextView(this); st.setTextSize(16); st.setPadding(0, dp(12), 0, 0); st.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE); l.addView(st);
    if (fx.name.startsWith("Reducción de ruido")) {
      l.addView(btn("Aprender ruido de la selección", new Runnable() { public void run() {
        if (!hasSel() || selHi() - selLo() < SR / 2) { st.setText("Primero selecciona un tramo de solo ruido, de al menos medio segundo. Cierra esta ventana, marca inicio y fin, y vuelve."); say(st.getText().toString()); return; }
        final float[][] seg = splitCh(data, selLo(), selHi()); st.setText("Aprendiendo ruido…");
        new Thread(new Runnable() { public void run() { final boolean ok = Spectral.learn(seg[0], seg[1]);
          h.post(new Runnable() { public void run() { String m = ok ? "Perfil de ruido aprendido de " + tl(seg[0].length) + ". Ya puedes escuchar la vista previa o aplicar." : "Tramo demasiado corto."; st.setText(m); say(m); } }); } }).start(); } }));
      l.addView(btn("Olvidar el perfil de ruido", new Runnable() { public void run() { Spectral.profile = null; st.setText("Perfil olvidado. Se usarán las partes más silenciosas."); say("Perfil de ruido olvidado"); } }));
      TextView ps = new TextView(this); ps.setTextSize(15); ps.setText(Spectral.profile != null ? "Hay un perfil de ruido aprendido." : "No hay perfil aprendido: se detectará solo."); l.addView(ps);
    }
    l.addView(btn("Escuchar la vista previa del efecto", new Runnable() { public void run() { previewFx(fx, v, st); } }));
    final Button[] pb = new Button[1];
    pb[0] = btn("Pausar la vista previa del efecto", new Runnable() { public void run() {
      if (!playing || playIsMain) { say("No hay vista previa sonando."); return; }
      if (paused) { if (resumePlay()) { pb[0].setText("Pausar la vista previa del efecto"); st.setText("Reproduciendo vista previa."); say("Vista previa continúa"); } }
      else if (pausePlay()) { pb[0].setText("Continuar vista previa"); st.setText("Vista previa en pausa."); say("Vista previa en pausa"); } } });
    l.addView(pb[0]);
    l.addView(btn("Detener la vista previa del efecto", new Runnable() { public void run() { procTok++; stopPlay(); pb[0].setText("Pausar la vista previa del efecto"); st.setText("Vista previa detenida."); say("Vista previa detenida"); } }));
    l.addView(btn("Restablecer valores originales", new Runnable() { public void run() { System.arraycopy(fx.defaults(), 0, v, 0, np); updAll[0].run(); say("Valores originales restablecidos."); } }));
    l.addView(btn("Aplicar el efecto al audio", new Runnable() { public void run() { stopPlay(); dlg.dismiss(); applyFx(fx, v.clone()); } }));
    l.addView(btn("Cerrar sin aplicar el efecto", new Runnable() { public void run() { procTok++; stopPlay(); dlg.dismiss(); say("Efecto cerrado sin aplicar. El audio no cambió."); } }));
    dlg.setContentView(sv); dlg.setOnDismissListener(new DialogInterface.OnDismissListener() { public void onDismiss(DialogInterface d) { if (playing && !playIsMain) stopPlay(); } });
    dlg.show();
  }
  String fmtVal(double x, Dsp.P p) {
    String s = p.step >= 1 ? String.valueOf(Math.round(x)) : String.format(Locale.US, p.step >= 0.1 ? "%.1f" : "%.2f", x);
    return s.replace('.', ',') + p.unit;
  }
  float[][] splitCh(int[] src, int a, int b) {
    float[] l = new float[b - a], r = new float[b - a];
    for (int i = 0; i < l.length; i++) { l[i] = Pcm.L(src[a + i]) / 32768f; r[i] = Pcm.R(src[a + i]) / 32768f; }
    return new float[][]{l, r};
  }
  float[][] runFx(Dsp.Fx fx, float[][] in, double[] v) {
    if (fx.stereo) return fx.run2(in[0], in[1], v);
    Dsp.CH.set(0); float[] l = fx.run(in[0], v); Dsp.CH.set(1); float[] r = fx.run(in[1], v); Dsp.CH.set(0);
    return new float[][]{l, r};
  }
  int packF(float l, float r) { return Pcm.pack(Pcm.clip16(l * 32767f), Pcm.clip16(r * 32767f)); }

  void previewFx(final Dsp.Fx fx, final double[] vals, final TextView st) {
    stopPlay(); final int a = lo(), b = Math.min(hi(), lo() + 8 * SR); final double[] v = vals.clone();
    st.setText("Preparando vista previa… Puedes tocar Detener vista previa para cancelar."); final long tok = ++procTok; final int[] srcv = data;
    new Thread(new Runnable() { public void run() {
      try {
        float[][] y = runFx(fx, splitCh(srcv, a, b), v); final int[] o = new int[y[0].length];
        for (int i = 0; i < o.length; i++) o[i] = packF(y[0][i], y[1][i]);
        h.post(new Runnable() { public void run() { if (tok != procTok) return; st.setText("Procesado. Reproduciendo vista previa de " + tl(o.length) + "."); procDone("Procesado. Reproduciendo vista previa"); startPlay(o, 0, o.length, false); } });
      } catch (final Throwable e) { h.post(new Runnable() { public void run() { st.setText("Error: " + e); } }); }
    } }).start();
  }
  void applyFx(final Dsp.Fx fx, final double[] v) {
    final int a = lo(), b = hi(); final int[] src = data; say("Aplicando " + fx.name + "…");
    final long tok = ++procTok; final Dialog pd = procDlg("Aplicando " + fx.name + "…");
    new Thread(new Runnable() { public void run() {
      try {
        float[][] y = runFx(fx, splitCh(src, a, b), v); int ylen = y[0].length; final int[] r;
        if (fx.mixTail) {
          r = new int[Math.max(src.length, a + ylen)]; System.arraycopy(src, 0, r, 0, src.length);
          for (int i = 0; i < ylen; i++) {
            if (i >= b - a) r[a + i] = Pcm.pack(Pcm.clip16(Pcm.L(r[a + i]) + y[0][i] * 32767f), Pcm.clip16(Pcm.R(r[a + i]) + y[1][i] * 32767f));
            else r[a + i] = packF(y[0][i], y[1][i]);
          }
        } else {
          r = new int[src.length - (b - a) + ylen]; System.arraycopy(src, 0, r, 0, a);
          for (int i = 0; i < ylen; i++) r[a + i] = packF(y[0][i], y[1][i]);
          System.arraycopy(src, b, r, a + ylen, src.length - b);
        }
        final int yl = ylen;
        h.post(new Runnable() { public void run() {
          if (tok != procTok) return;
          try { pd.dismiss(); } catch (Exception e) {}
          if (data != src) { say("El audio cambió mientras se procesaba. No se aplicó."); return; }
          push(); setData(r); selA = a; selB = a + yl; cursor = a; refresh();
          beep(ToneGenerator.TONE_PROP_ACK); say("Procesado. " + fx.name + " aplicado. Ahora dura " + tl(data.length) + ". Puedes deshacer."); } });
      } catch (final Throwable e) { h.post(new Runnable() { public void run() { try { pd.dismiss(); } catch (Exception x) {} if (tok == procTok) say("No se pudo aplicar el efecto: " + e); } }); }
    } }).start();
  }

  // ---------- silencios ----------
  /** Ventana de progreso con boton Cancelar proceso. Cancelar descarta el resultado. */
  Dialog procDlg(String msg) {
    final Dialog d = new Dialog(this, android.R.style.Theme_DeviceDefault_Dialog);
    LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); l.setPadding(dp(16), dp(16), dp(16), dp(16));
    TextView t = new TextView(this); t.setText(msg); t.setTextSize(20); t.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE); l.addView(t);
    TextView t2 = new TextView(this); t2.setText("Procesando. Puedes cancelar: el audio no cambiará."); t2.setTextSize(16); l.addView(t2);
    l.addView(btn("Cancelar el proceso, el audio no cambia", new Runnable() { public void run() { procTok++; d.dismiss(); say("Proceso cancelado. El audio no cambió."); } }));
    d.setContentView(l); d.setTitle("Procesando");
    d.setOnCancelListener(new DialogInterface.OnCancelListener() { public void onCancel(DialogInterface x) { procTok++; say("Proceso cancelado. El audio no cambió."); } });
    d.show(); return d;
  }
  void applySilence(int[] r, int newCursor, String msg) {
    push(); setData(r); selA = selB = -1; cursor = Math.max(0, Math.min(r.length, newCursor)); refresh();
    beep(ToneGenerator.TONE_PROP_ACK); say(msg + " Ahora dura " + tl(data.length) + ". Puedes deshacer.");
  }
  void opCutLead() {
    if (!needData()) return; stopPlay();
    int cut = Silence.leadingCut(data, 0, data.length, silThr, SR / 20);
    if (cut < 0) { say("Todo el audio está por debajo del umbral de silencio (" + (int) silThr + " dB). No corté nada."); return; }
    if (cut < SR / 100) { say("No hay silencio al principio del archivo (umbral " + (int) silThr + " dB)."); return; }
    applySilence(java.util.Arrays.copyOfRange(data, cut, data.length), cursor - cut, "Silencio del principio cortado: " + tl(cut) + ".");
  }
  void opCutTrail() {
    if (!needData()) return; stopPlay();
    int cut = Silence.trailingCut(data, 0, data.length, silThr, SR / 20);
    if (cut < 0) { say("Todo el audio está por debajo del umbral de silencio (" + (int) silThr + " dB). No corté nada."); return; }
    if (cut < SR / 100) { say("No hay silencio al final del archivo (umbral " + (int) silThr + " dB)."); return; }
    applySilence(java.util.Arrays.copyOfRange(data, 0, data.length - cut), cursor, "Silencio del final cortado: " + tl(cut) + ".");
  }
  /** Barra con texto, valor hablado y botones Menos y Mas. */
  void addSlider(LinearLayout l, String name, double min, double max, double step, String unit, double init, double[] store) { addSlider(l, name, min, max, step, unit, init, store, null); }
  void addSlider(LinearLayout l, final String name, final double min, final double max, final double step, final String unit, double init, final double[] store, final Runnable onChange) {
    final int steps = (int) Math.round((max - min) / step);
    final TextView lb = new TextView(this); lb.setTextSize(17); lb.setPadding(0, dp(12), 0, 0); l.addView(lb);
    final SeekBar sb = new SeekBar(this); sb.setMax(steps); sb.setContentDescription(name); l.addView(sb);
    final Runnable upd = new Runnable() { public void run() {
      String vs = (step >= 1 ? String.valueOf(Math.round(store[0])) : String.format(Locale.US, "%.1f", store[0]).replace('.', ',')) + unit;
      lb.setText(name + ": " + vs); if (Build.VERSION.SDK_INT >= 30) sb.setStateDescription(vs); } };
    store[0] = init; sb.setProgress((int) Math.round((init - min) / step)); upd.run();
    sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
      public void onProgressChanged(SeekBar x, int pr, boolean u) { store[0] = min + pr * step; upd.run(); if (onChange != null) onChange.run(); }
      public void onStartTrackingTouch(SeekBar x) {} public void onStopTrackingTouch(SeekBar x) {} });
    Button minus = btn("Menos", new Runnable() { public void run() { sb.setProgress(Math.max(0, sb.getProgress() - 1)); sb.announceForAccessibility(lb.getText()); } });
    Button plus = btn("Más", new Runnable() { public void run() { sb.setProgress(Math.min(steps, sb.getProgress() + 1)); sb.announceForAccessibility(lb.getText()); } });
    minus.setContentDescription("Menos " + name); plus.setContentDescription("Más " + name);
    l.addView(row(minus, plus));
  }
  void dlgTruncate() {
    if (!needData()) return; stopPlay();
    final Dialog dlg = new Dialog(this, android.R.style.Theme_DeviceDefault_NoActionBar);
    ScrollView sv = new ScrollView(this); final LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); l.setPadding(dp(12), dp(12), dp(12), dp(12)); sv.addView(l);
    TextView t = new TextView(this); t.setText("Truncar silencio"); t.setTextSize(22); t.setTypeface(null, android.graphics.Typeface.BOLD); if (Build.VERSION.SDK_INT >= 28) t.setAccessibilityHeading(true); l.addView(t);
    TextView hp = new TextView(this); hp.setTextSize(16);
    hp.setText("Acorta los silencios largos. Todo lo que suene más bajo que el umbral cuenta como silencio. Se aplica a " + scopeText() + ". El umbral también lo usan los botones de cortar silencio del principio y del final."); l.addView(hp);
    final double[] thr = new double[1], mn = new double[1], kp = new double[1];
    addSlider(l, "Umbral de silencio", -70, -20, 1, " dB", silThr, thr);
    addSlider(l, "Silencio mínimo para acortar", 0.2, 5, 0.1, " s", silMin, mn);
    addSlider(l, "Silencio que se deja", 0, 1, 0.1, " s", silKeep, kp);
    final TextView st = new TextView(this); st.setTextSize(16); st.setPadding(0, dp(12), 0, 0); st.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE); l.addView(st);
    final int a = lo(), b = hi(); final int[] src = data;
    l.addView(btn("Analizar: cuántos silencios hay", new Runnable() { public void run() {
      silThr = thr[0]; silMin = mn[0]; silKeep = kp[0]; st.setText("Analizando…"); final long tok = ++procTok;
      new Thread(new Runnable() { public void run() {
        final int[] stats = new int[2]; final int[] r = Silence.truncate(src, a, b, silThr, (int) (silMin * SR), (int) (silKeep * SR), stats);
        h.post(new Runnable() { public void run() { if (tok != procTok) return;
          String m = stats[0] == 0 ? "No hay silencios de " + fmtSec(silMin) + " o más con ese umbral." : "Hay " + stats[0] + " silencios largos. Se quitarían " + tl(stats[1]) + ". El audio quedaría en " + tl(r.length) + ".";
          st.setText(m); st.announceForAccessibility(m); } });
      } }).start(); } }));
    l.addView(btn("Aplicar: acortar los silencios largos", new Runnable() { public void run() {
      silThr = thr[0]; silMin = mn[0]; silKeep = kp[0]; final long tok = ++procTok; final Dialog pd = procDlg("Truncando silencios…");
      new Thread(new Runnable() { public void run() {
        final int[] stats = new int[2];
        try {
          final int[] r = Silence.truncate(src, a, b, silThr, (int) (silMin * SR), (int) (silKeep * SR), stats);
          h.post(new Runnable() { public void run() { if (tok != procTok) return; try { pd.dismiss(); } catch (Exception e) {}
            if (data != src) { say("El audio cambió mientras se procesaba. No se aplicó."); return; }
            if (stats[0] == 0) { st.setText("No hay silencios largos con ese umbral. No cambié nada."); say("No hay silencios largos con ese umbral. No cambié nada."); return; }
            dlg.dismiss(); applySilence(r, Math.min(cursor, a), "Procesado. Silencios truncados: " + stats[0] + ", se quitaron " + tl(stats[1]) + "."); } });
        } catch (final Throwable e) { h.post(new Runnable() { public void run() { try { pd.dismiss(); } catch (Exception x) {} if (tok == procTok) say("No se pudo truncar: " + e); } }); }
      } }).start(); } }));
    l.addView(btn("Cerrar esta ventana sin cambiar el audio", new Runnable() { public void run() { procTok++; dlg.dismiss(); } }));
    dlg.setContentView(sv); dlg.show();
  }
  // ---------- creador de video (fotos + audio) ----------
  final ArrayList<Uri> vidPhotos = new ArrayList<>(); final ArrayList<String> vidNames = new ArrayList<>();
  int[] vidAudio; String vidAudioName = ""; boolean vidUseProject = true, vidAuto = true, vidFade = true; double[] vidSecs = {5}, vidFadeS = {0.7}; int vidQ = 0;
  Dialog vidDlg; LinearLayout vidBox; TextView vidSum, vidAudioLbl; Button vidQBtn;
  static final String[] VQ_NAMES = {"1080p alta definición, horizontal (1920x1080)", "720p alta definición, horizontal (1280x720)", "Vertical 1080x1920 (celular, Reels, Estados)", "Vertical 720x1280", "Cuadrado 1080x1080 (Facebook, Instagram)", "Cuadrado 720x720"};
  static final int[][] VQ = {{1920, 1080, 6000000}, {1280, 720, 3500000}, {1080, 1920, 6000000}, {720, 1280, 3500000}, {1080, 1080, 5000000}, {720, 720, 3000000}};
  int[] vidCurAudio() { return vidUseProject ? data : vidAudio; }
  double vidPer() {
    int n = vidPhotos.size(); int[] a = vidCurAudio();
    if (vidAuto && a != null && a.length > 0 && n > 0) return Math.max(1.0, (double) a.length / SR / n);
    return vidSecs[0];
  }
  Runnable a2vUpdate;
  void vidRefresh() {
    if (a2vUpdate != null) a2vUpdate.run();
    if (vidDlg == null || !vidDlg.isShowing()) return;
    vidBox.removeAllViews(); int n = vidPhotos.size();
    if (n == 0) { TextView e = new TextView(this); e.setText("No hay fotos. Toca Añadir fotos."); e.setTextSize(17); vidBox.addView(e); }
    for (int i = 0; i < n; i++) {
      final int k = i; String nm = "Foto " + (i + 1) + " de " + n + ": " + vidNames.get(i);
      TextView t = new TextView(this); t.setText(nm); t.setTextSize(17); t.setPadding(0, dp(8), 0, 0); vidBox.addView(t);
      Button up = btn("Subir esta foto un lugar", new Runnable() { public void run() { if (k > 0) { Collections.swap(vidPhotos, k, k - 1); Collections.swap(vidNames, k, k - 1); say("Foto subida a la posición " + k); vidRefresh(); } else say("Ya es la primera."); } });
      Button dn = btn("Bajar esta foto un lugar", new Runnable() { public void run() { if (k < vidPhotos.size() - 1) { Collections.swap(vidPhotos, k, k + 1); Collections.swap(vidNames, k, k + 1); say("Foto bajada a la posición " + (k + 2)); vidRefresh(); } else say("Ya es la última."); } });
      Button rm = btn("Quitar esta foto", new Runnable() { public void run() { String x = vidNames.get(k); vidPhotos.remove(k); vidNames.remove(k); say("Quitada " + x); vidRefresh(); } });
      up.setContentDescription("Subir " + nm); dn.setContentDescription("Bajar " + nm); rm.setContentDescription("Quitar " + nm);
      vidBox.addView(row(up, dn, rm));
    }
    vidSummary();
  }
  String vidSummaryText() {
    int n = vidPhotos.size(); int[] a = vidCurAudio(); double per = vidPer(), tot = per * n;
    String au = a == null || a.length == 0 ? "sin audio (el video quedará en silencio)" : "audio de " + tl(a.length);
    return n + " fotos, " + String.format(Locale.US, "%.1f", per).replace('.', ',') + " s cada una, video de " + tl((long) (tot * SR)) + ", " + au + ". Calidad: " + VQ_NAMES[vidQ] + ".";
  }
  void vidSummary() { if (vidSum != null) vidSum.setText(vidSummaryText()); }
  void vidResult(int rc, int res, Intent it) {
    if (res != RESULT_OK || it == null) { say("Cancelado."); return; }
    if (rc == R_VPHOTO) {
      ArrayList<Uri> got = new ArrayList<>();
      if (it.getClipData() != null) for (int i = 0; i < it.getClipData().getItemCount(); i++) got.add(it.getClipData().getItemAt(i).getUri()); else if (it.getData() != null) got.add(it.getData());
      for (Uri u : got) { vidPhotos.add(u); vidNames.add(nameOf(this, u)); }
      say("Se añadieron " + got.size() + " fotos. Ahora hay " + vidPhotos.size() + ".");
      vidRefresh();
    } else if (rc == R_VAUDIO) {
      final Uri u = it.getData(); if (u == null) return; final String nm = nameOf(this, u); say("Leyendo " + nm + "…");
      new Thread(new Runnable() { public void run() { try { final int[] d = Media.decode(MainActivity.this, u);
        h.post(new Runnable() { public void run() { vidAudio = d; vidAudioName = nm; vidUseProject = false; vidAudioLbl.setText("Audio: " + nm + ", dura " + tl(d.length)); say("Audio cargado: " + nm + ", dura " + tl(d.length)); vidSummary(); } });
      } catch (final Throwable e) { h.post(new Runnable() { public void run() { say("No pude leer el audio: " + e); } }); } } }).start();
    } else if (rc == R_VOUT) {
      final Uri out = it.getData(); if (out == null) return; vidRender(out);
    }
  }
  void vidRender(final Uri out) {
    final int[] a = vidCurAudio() == null ? new int[0] : vidCurAudio(); final ArrayList<Uri> ph = new ArrayList<>(vidPhotos);
    int q = vidQ; boolean fell = false;
    while (q < VQ.length && !VideoMaker.sizeOk(VQ[q][0], VQ[q][1], 15)) { fell = true; q = (q % 2 == 0) ? q + 1 : VQ.length; }
    if (q >= VQ.length) { say("Este teléfono no puede crear video de ese tamaño. Prueba con 720p."); return; }
    final int[] sz = VQ[q]; final double per = vidPer(), fade = vidFade ? Math.min(vidFadeS[0], per / 2) : 0;
    final long tok = ++procTok; final Dialog pd = procDlg("Creando el video… esto puede tardar unos minutos. No cierres la aplicación.");
    if (fell) say("Tu teléfono no admite " + VQ_NAMES[vidQ] + ". Uso " + sz[0] + " por " + sz[1] + ".");
    stopPlay(); if (mpPlaying()) plPause();
    try { startForegroundService(new Intent(this, PlayService.class)); } catch (Exception e) {}
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    final long t0 = System.currentTimeMillis();
    new Thread(new Runnable() { public void run() {
      try {
        VideoMaker.make(MainActivity.this, ph, a, out, sz[0], sz[1], 15, per, fade, sz[2], new VideoMaker.Cb() {
          int last = -10;
          public boolean cancelled() { return tok != procTok; }
          public void progress(final int pct) { if (pct >= last + 10) { last = pct; h.post(new Runnable() { public void run() { if (tok == procTok) say("Creando video: " + pct + " por ciento"); } }); } } });
        final String nm = nameOf(MainActivity.this, out); long sizeB = 0; try (android.os.ParcelFileDescriptor f = getContentResolver().openFileDescriptor(out, "r")) { sizeB = f.getStatSize(); } catch (Exception e) {}
        final long mb = sizeB / (1024 * 1024); final long secs = (System.currentTimeMillis() - t0) / 1000;
        h.post(new Runnable() { public void run() { endVid(pd); if (tok == procTok) { beep(ToneGenerator.TONE_PROP_ACK); say("Procesado. Video creado: " + nm + ", " + tl((long) (per * ph.size() * SR)) + ", unos " + mb + " megabytes. Tardó " + secs + " segundos."); } } });
      } catch (final Throwable e) { h.post(new Runnable() { public void run() { endVid(pd); if (tok == procTok) say("No se pudo crear el video: " + e.getMessage()); else say("Creación de video cancelada."); } }); }
    } }).start();
  }
  void endVid(Dialog pd) {
    try { pd.dismiss(); } catch (Exception e) {}
    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    if (!mpPlaying() && !playing) { try { stopService(new Intent(this, PlayService.class)); } catch (Exception e) {} }
  }
  void dlgVideoMaker() {
    final Dialog dlg = new Dialog(this, android.R.style.Theme_DeviceDefault_NoActionBar); vidDlg = dlg;
    ScrollView sv = new ScrollView(this); final LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); l.setPadding(dp(12), dp(12), dp(12), dp(12)); sv.addView(l);
    TextView t = new TextView(this); t.setText("Creador de video"); t.setTextSize(22); t.setTypeface(null, android.graphics.Typeface.BOLD); if (Build.VERSION.SDK_INT >= 28) t.setAccessibilityHeading(true); l.addView(t);
    TextView hp = new TextView(this); hp.setTextSize(16);
    hp.setText("Hace un video MP4 (H.264 con audio AAC) con tus fotos y un audio. Pasos: 1, elige el audio. 2, añade las fotos y ponlas en orden. 3, elige la duración, el fundido y la calidad. 4, toca Crear video y elige dónde guardarlo. Las fotos se ven completas, con barras negras si no coinciden con la forma del video."); l.addView(hp);
    TextView h1 = new TextView(this); h1.setText("1. Audio"); h1.setTextSize(20); h1.setTypeface(null, android.graphics.Typeface.BOLD); h1.setPadding(0, dp(14), 0, 0); if (Build.VERSION.SDK_INT >= 28) h1.setAccessibilityHeading(true); l.addView(h1);
    vidAudioLbl = new TextView(this); vidAudioLbl.setTextSize(17); vidAudioLbl.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    vidAudioLbl.setText(vidUseProject ? (data.length > 0 ? "Audio: el del proyecto, dura " + tl(data.length) : "Audio: el proyecto está vacío") : "Audio: " + vidAudioName + ", dura " + tl(vidAudio.length)); l.addView(vidAudioLbl);
    l.addView(row(btn("Usar el audio del proyecto", new Runnable() { public void run() { vidUseProject = true; vidAudioLbl.setText(data.length > 0 ? "Audio: el del proyecto, dura " + tl(data.length) : "Audio: el proyecto está vacío"); say(vidAudioLbl.getText().toString()); vidSummary(); } }),
        btn("Elegir un audio de archivo…", new Runnable() { public void run() { Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT); i.addCategory(Intent.CATEGORY_OPENABLE); i.setType("audio/*"); startActivityForResult(i, R_VAUDIO); } })));
    TextView h2 = new TextView(this); h2.setText("2. Fotos"); h2.setTextSize(20); h2.setTypeface(null, android.graphics.Typeface.BOLD); h2.setPadding(0, dp(14), 0, 0); if (Build.VERSION.SDK_INT >= 28) h2.setAccessibilityHeading(true); l.addView(h2);
    l.addView(btn("Añadir fotos…", new Runnable() { public void run() { Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT); i.addCategory(Intent.CATEGORY_OPENABLE); i.setType("image/*"); i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true); startActivityForResult(i, R_VPHOTO); } }));
    vidBox = new LinearLayout(this); vidBox.setOrientation(LinearLayout.VERTICAL); l.addView(vidBox);
    TextView h3 = new TextView(this); h3.setText("3. Duración, fundido y calidad"); h3.setTextSize(20); h3.setTypeface(null, android.graphics.Typeface.BOLD); h3.setPadding(0, dp(14), 0, 0); if (Build.VERSION.SDK_INT >= 28) h3.setAccessibilityHeading(true); l.addView(h3);
    final CheckBox auto = new CheckBox(this); auto.setText("Ajustar las fotos a la duración del audio"); auto.setTextSize(17); auto.setChecked(vidAuto);
    auto.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() { public void onCheckedChanged(CompoundButton b, boolean c) { vidAuto = c; vidSummary(); say(c ? "Las fotos se reparten en la duración del audio." : "Cada foto dura los segundos que elijas, y el audio se corta o se completa con silencio."); } });
    l.addView(auto);
    addSlider(l, "Segundos por foto (si no se ajusta al audio)", 1, 30, 1, " s", vidSecs[0], vidSecs, new Runnable() { public void run() { vidSummary(); } });
    final CheckBox fd = new CheckBox(this); fd.setText("Fundido suave entre fotos"); fd.setTextSize(17); fd.setChecked(vidFade);
    fd.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() { public void onCheckedChanged(CompoundButton b, boolean c) { vidFade = c; say(c ? "Fundido activado." : "Sin fundido, corte directo."); } });
    l.addView(fd);
    addSlider(l, "Duración del fundido", 0.3, 2, 0.1, " s", vidFadeS[0], vidFadeS, null);
    vidQBtn = btn("calidad", new Runnable() { public void run() { vidQ = (vidQ + 1) % VQ.length; vidQBtn.setText("Calidad: " + VQ_NAMES[vidQ] + ". Toca para cambiar"); say(VQ_NAMES[vidQ]); vidSummary(); } });
    vidQBtn.setText("Calidad: " + VQ_NAMES[vidQ] + ". Toca para cambiar"); l.addView(vidQBtn);
    TextView h4 = new TextView(this); h4.setText("4. Crear"); h4.setTextSize(20); h4.setTypeface(null, android.graphics.Typeface.BOLD); h4.setPadding(0, dp(14), 0, 0); if (Build.VERSION.SDK_INT >= 28) h4.setAccessibilityHeading(true); l.addView(h4);
    vidSum = new TextView(this); vidSum.setTextSize(16); vidSum.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE); l.addView(vidSum);
    l.addView(btn("Decir el resumen del video", new Runnable() { public void run() { say(vidSummaryText()); } }));
    l.addView(bigBtn("Crear video…", 0xFFB71C1C, new Runnable() { public void run() {
      if (vidPhotos.isEmpty()) { say("Primero añade al menos una foto."); return; }
      Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT); i.addCategory(Intent.CATEGORY_OPENABLE); i.setType("video/mp4"); i.putExtra(Intent.EXTRA_TITLE, "video ol producciones.mp4"); startActivityForResult(i, R_VOUT); } }));
    l.addView(btn("Cerrar esta ventana", new Runnable() { public void run() { dlg.dismiss(); } }));
    dlg.setContentView(sv); dlg.setOnDismissListener(new DialogInterface.OnDismissListener() { public void onDismiss(DialogInterface d) { vidDlg = null; } });
    dlg.show(); vidRefresh();
  }

  // ---------- reproductor de audio (lista de reproduccion) ----------
  final ArrayList<Uri> plUris = new ArrayList<>(); final ArrayList<String> plNames = new ArrayList<>();
  int plIdx = -1, repeatMode = 0; boolean shuffle = false, mpReady = false, plWantPlay = false; double[] plSpeed = {1.0};
  MediaPlayer mp; AudioFocusRequest plFocus; Dialog plDlg; TextView plNow, plTime; SeekBar plSeek; Button plPlayBtn, plRepBtn, plShufBtn; LinearLayout plBox; boolean plSeeking;
  boolean mpPlaying() { try { return mp != null && mpReady && mp.isPlaying(); } catch (Exception e) { return false; } }
  String ms(long ms) {
    long t = ms / 1000, m = t / 60, sec = t % 60, hh = m / 60; m %= 60;
    return (hh > 0 ? hh + " h " : "") + (hh > 0 || m > 0 ? m + " min " : "") + sec + " s";
  }
  void plAddFrom(Intent it) {
    int before = plUris.size();
    ArrayList<Uri> got = new ArrayList<>();
    if (it.getClipData() != null) for (int i = 0; i < it.getClipData().getItemCount(); i++) got.add(it.getClipData().getItemAt(i).getUri());
    else if (it.getData() != null) got.add(it.getData());
    for (Uri u : got) { plUris.add(u); plNames.add(nameOf(this, u)); }
    say("Se añadieron " + got.size() + " audios. La lista tiene " + plUris.size() + ".");
    if (before == 0 && !plUris.isEmpty()) plIdx = 0;
    plRefresh();
  }
  void plRefresh() {
    if (plDlg == null || !plDlg.isShowing()) return;
    plBox.removeAllViews();
    if (plUris.isEmpty()) { TextView e = new TextView(this); e.setText("La lista está vacía. Toca Añadir audios."); e.setTextSize(17); plBox.addView(e); }
    for (int i = 0; i < plUris.size(); i++) {
      final int k = i; String label = (i + 1) + " de " + plUris.size() + ". " + plNames.get(i) + (i == plIdx ? " (actual)" : "");
      Button b = btn(label, new Runnable() { public void run() { plPlayIndex(k); } }); b.setAllCaps(false); b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
      if (i == plIdx) b.setTypeface(null, android.graphics.Typeface.BOLD);
      b.setContentDescription("Pista " + label + ". Toca para reproducir"); plBox.addView(b);
    }
    plUpdateNow();
  }
  void plUpdateNow() {
    if (plNow == null) return;
    plNow.setText(plIdx >= 0 && plIdx < plNames.size() ? "Pista " + (plIdx + 1) + " de " + plUris.size() + ": " + plNames.get(plIdx) : "Sin pista");
    plPlayBtn.setText(mpPlaying() ? "Pausar la reproducción" : "Reproducir la lista de audios"); plPlayBtn.setContentDescription(plPlayBtn.getText());
    plRepBtn.setText("Repetir: " + (repeatMode == 0 ? "no" : repeatMode == 1 ? "una pista" : "toda la lista") + ". Toca para cambiar");
    plShufBtn.setText("Aleatorio: " + (shuffle ? "sí" : "no") + ". Toca para cambiar");
  }
  void plSvc(boolean on) {
    try {
      if (on) { takePlFocus(); if (!playing) startForegroundService(new Intent(this, PlayService.class)); }
      else { dropPlFocus(); if (!playing) stopService(new Intent(this, PlayService.class)); }
    } catch (Exception e) {}
  }
  AudioManager.OnAudioFocusChangeListener plFocusL = new AudioManager.OnAudioFocusChangeListener() { public void onAudioFocusChange(int c) {
    if (c == AudioManager.AUDIOFOCUS_LOSS || c == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) h.post(new Runnable() { public void run() { if (mpPlaying()) { plPause(); say("Reproductor en pausa: otra aplicación usa el audio"); } } });
  } };
  void takePlFocus() { try { if (am == null) am = (AudioManager) getSystemService(AUDIO_SERVICE);
    plFocus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()).setOnAudioFocusChangeListener(plFocusL).build();
    am.requestAudioFocus(plFocus); } catch (Exception e) {} }
  void dropPlFocus() { try { if (am != null && plFocus != null) am.abandonAudioFocusRequest(plFocus); } catch (Exception e) {} plFocus = null; }
  void plRelease() { try { if (mp != null) { mp.release(); } } catch (Exception e) {} mp = null; mpReady = false; }
  void plPlayIndex(int i) {
    if (i < 0 || i >= plUris.size()) return;
    stopPlay(); plRelease(); plIdx = i; plWantPlay = true; mpReady = false;
    final MediaPlayer m = new MediaPlayer(); mp = m;
    try {
      m.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
      m.setDataSource(this, plUris.get(i));
      m.setOnPreparedListener(new MediaPlayer.OnPreparedListener() { public void onPrepared(MediaPlayer x) {
        if (mp != x) return; mpReady = true; plSeek.setMax(x.getDuration());
        if (plWantPlay) { plStart(); say("Reproduciendo " + plNames.get(plIdx) + ", dura " + ms(x.getDuration())); }
        plRefresh(); } });
      m.setOnCompletionListener(new MediaPlayer.OnCompletionListener() { public void onCompletion(MediaPlayer x) { if (mp == x) plNext(true); } });
      m.setOnErrorListener(new MediaPlayer.OnErrorListener() { public boolean onError(MediaPlayer x, int w, int e) {
        if (mp != x) return true; say("No se pudo reproducir " + plNames.get(plIdx) + ". Paso a la siguiente."); plWantPlay = true; h.postDelayed(new Runnable() { public void run() { plNext(false); } }, 800); return true; } });
      m.prepareAsync(); plRefresh();
    } catch (Exception e) { say("No se pudo abrir " + plNames.get(i) + ": " + e.getMessage()); }
  }
  void plStart() {
    if (mp == null || !mpReady) return;
    try { plSvc(true); mp.start(); mp.setPlaybackParams(mp.getPlaybackParams().setSpeed((float) plSpeed[0])); plWantPlay = true; keepScreen(true); } catch (Exception e) { say("Error al reproducir: " + e.getMessage()); }
    plUpdateNow(); h.removeCallbacks(plTick); h.post(plTick);
  }
  void keepScreen(boolean on) {}
  void plPause() {
    try { if (mp != null && mpReady && mp.isPlaying()) mp.pause(); } catch (Exception e) {}
    plWantPlay = false; plSvc(false); plUpdateNow(); plShowPos(true);
  }
  void plToggle() {
    if (plUris.isEmpty()) { say("La lista está vacía. Toca Añadir audios."); return; }
    if (mp == null || !mpReady) { plPlayIndex(plIdx < 0 ? 0 : plIdx); return; }
    if (mpPlaying()) { plPause(); say("Pausa en " + ms(mp.getCurrentPosition())); } else { stopPlay(); plStart(); say("Reproduciendo"); }
  }
  void plStop() {
    plWantPlay = false; plRelease(); plSvc(false);
    plSeek.setProgress(0); plTime.setText("Detenido"); plUpdateNow(); say("Detenido");
  }
  int plPickNext(boolean auto) {
    int n = plUris.size(); if (n == 0) return -1;
    if (auto && repeatMode == 1) return plIdx;
    if (shuffle && n > 1) { int k; do { k = (int) (Math.random() * n); } while (k == plIdx); return k; }
    int k = plIdx + 1; if (k >= n) { if (repeatMode == 2 || !auto) k = 0; else return -1; }
    return k;
  }
  void plNext(boolean auto) {
    int k = plPickNext(auto);
    if (k < 0) { plWantPlay = false; plRelease(); plSvc(false); plUpdateNow(); plSeek.setProgress(0); plTime.setText("Fin de la lista"); say("Fin de la lista"); return; }
    plPlayIndex(k);
  }
  void plPrev() {
    if (plUris.isEmpty()) return;
    if (mpReady && mp != null && mp.getCurrentPosition() > 3000) { mp.seekTo(0); say("Al inicio de la pista"); return; }
    int k = plIdx - 1; if (k < 0) k = plUris.size() - 1; plPlayIndex(k);
  }
  void plSeekBy(int dms) {
    if (mp == null || !mpReady) { say("No hay pista cargada."); return; }
    int t = Math.max(0, Math.min(mp.getDuration(), mp.getCurrentPosition() + dms)); mp.seekTo(t); plShowPos(true);
  }
  void plShowPos(boolean speak) {
    if (mp == null || !mpReady || plTime == null) return;
    try {
      String t = ms(mp.getCurrentPosition()) + " de " + ms(mp.getDuration());
      plTime.setText(t); if (!plSeeking) plSeek.setProgress(mp.getCurrentPosition());
      if (Build.VERSION.SDK_INT >= 30 && (speak || !mp.isPlaying())) plSeek.setStateDescription(t);
      if (speak) say(t);
    } catch (Exception e) {}
  }
  int plTickN;
  Runnable plTick = new Runnable() { public void run() {
    if (mp != null && mpReady) {
      try { if (mp.isPlaying()) {
        plTickN++; if (plDlg != null && plDlg.isShowing()) { plTime.setText(ms(mp.getCurrentPosition()) + " de " + ms(mp.getDuration())); if (!plSeeking) plSeek.setProgress(mp.getCurrentPosition()); }
        h.postDelayed(plTick, 500); } } catch (Exception e) {}
    } } };
  void dlgPlayer() {
    final Dialog dlg = new Dialog(this, android.R.style.Theme_DeviceDefault_NoActionBar); plDlg = dlg;
    ScrollView sv = new ScrollView(this); final LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); l.setPadding(dp(12), dp(12), dp(12), dp(12)); sv.addView(l);
    TextView t = new TextView(this); t.setText("Reproductor de audio"); t.setTextSize(22); t.setTypeface(null, android.graphics.Typeface.BOLD); if (Build.VERSION.SDK_INT >= 28) t.setAccessibilityHeading(true); l.addView(t);
    plNow = new TextView(this); plNow.setTextSize(18); plNow.setPadding(0, dp(8), 0, dp(4)); plNow.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE); l.addView(plNow);
    plTime = new TextView(this); plTime.setTextSize(17); plTime.setText("Detenido"); l.addView(plTime);
    plSeek = new SeekBar(this); plSeek.setContentDescription("Posición en la pista"); plSeek.setMax(1000); l.addView(plSeek);
    plSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
      public void onProgressChanged(SeekBar x, int pr, boolean user) { if (user && mp != null && mpReady) { plTime.setText(ms(pr) + " de " + ms(mp.getDuration())); if (Build.VERSION.SDK_INT >= 30) x.setStateDescription(ms(pr) + " de " + ms(mp.getDuration())); } }
      public void onStartTrackingTouch(SeekBar x) { plSeeking = true; }
      public void onStopTrackingTouch(SeekBar x) { plSeeking = false; if (mp != null && mpReady) mp.seekTo(x.getProgress()); } });
    plPlayBtn = bigBtn("Reproducir la lista de audios", 0xFF2E7D32, new Runnable() { public void run() { plToggle(); } });
    Button stopB = bigBtn("Detener la reproducción", 0xFFC62828, new Runnable() { public void run() { plStop(); } });
    l.addView(row(plPlayBtn, stopB));
    l.addView(row(btn("Ir al audio anterior de la lista", new Runnable() { public void run() { plPrev(); } }), btn("Ir al audio siguiente de la lista", new Runnable() { public void run() { plNext(false); } })));
    l.addView(row(btn("Atrás 10 s", new Runnable() { public void run() { plSeekBy(-10000); } }), btn("Adelante 10 s", new Runnable() { public void run() { plSeekBy(10000); } })));
    l.addView(btn("Decir en qué minuto va el audio", new Runnable() { public void run() { if (mp == null || !mpReady) say("No hay pista cargada."); else plShowPos(true); } }));
    plRepBtn = btn("repetir", new Runnable() { public void run() { repeatMode = (repeatMode + 1) % 3; plUpdateNow(); say(plRepBtn.getText().toString()); } });
    plShufBtn = btn("aleatorio", new Runnable() { public void run() { shuffle = !shuffle; plUpdateNow(); say(plShufBtn.getText().toString()); } });
    l.addView(row(plRepBtn, plShufBtn));
    addSlider(l, "Velocidad de reproducción", 0.5, 2.0, 0.1, " x", plSpeed[0], plSpeed, new Runnable() { public void run() {
      try { if (mp != null && mpReady && mp.isPlaying()) mp.setPlaybackParams(mp.getPlaybackParams().setSpeed((float) plSpeed[0])); } catch (Exception e) {} } });
    TextView lh = new TextView(this); lh.setText("Lista de reproducción"); lh.setTextSize(20); lh.setTypeface(null, android.graphics.Typeface.BOLD); lh.setPadding(0, dp(14), 0, dp(4)); if (Build.VERSION.SDK_INT >= 28) lh.setAccessibilityHeading(true); l.addView(lh);
    l.addView(btn("Añadir audios a la lista…", new Runnable() { public void run() {
      Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT); i.addCategory(Intent.CATEGORY_OPENABLE); i.setType("audio/*"); i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
      startActivityForResult(i, R_PLIST); } }));
    plBox = new LinearLayout(this); plBox.setOrientation(LinearLayout.VERTICAL); l.addView(plBox);
    l.addView(row(btn("Quitar la pista actual", new Runnable() { public void run() {
        if (plIdx < 0 || plIdx >= plUris.size()) { say("No hay pista actual."); return; }
        String nm = plNames.get(plIdx); plUris.remove(plIdx); plNames.remove(plIdx); plRelease(); plWantPlay = false; plSvc(false);
        if (plIdx >= plUris.size()) plIdx = plUris.size() - 1; say("Quitada " + nm + ". Quedan " + plUris.size() + "."); plRefresh(); } }),
      btn("Vaciar la lista", new Runnable() { public void run() { plRelease(); plWantPlay = false; plSvc(false); plUris.clear(); plNames.clear(); plIdx = -1; plSeek.setProgress(0); plTime.setText("Detenido"); say("Lista vaciada."); plRefresh(); } })));
    l.addView(btn("Cerrar (la música sigue sonando)", new Runnable() { public void run() { dlg.dismiss(); } }));
    l.addView(btn("Detener la reproducción y cerrar el reproductor", new Runnable() { public void run() { plStop(); dlg.dismiss(); } }));
    dlg.setContentView(sv);
    dlg.setOnDismissListener(new DialogInterface.OnDismissListener() { public void onDismiss(DialogInterface d) { plDlg = null; } });
    dlg.show(); plRefresh(); plShowPos(false);
    if (mpPlaying()) { h.removeCallbacks(plTick); h.post(plTick); }
  }

  // ---------- separar voz y resto ----------
  int[] otherTrack; String curTrackName = "", otherTrackName = "";
  int[] packSt(float[] l, float[] r) { int[] o = new int[l.length]; for (int i = 0; i < o.length; i++) o[i] = packF(l[i], r[i]); return o; }
  void opSwapTrack() {
    if (otherTrack == null) { say("Todavía no hay otra pista. Usa Crear pista: separar voz y resto."); return; }
    stopPlay(); push(); int[] t = data; setData(otherTrack); otherTrack = t; String n = curTrackName; curTrackName = otherTrackName; otherTrackName = n;
    selA = selB = -1; cursor = Math.min(cursor, data.length); refresh();
    say("Ahora estás en la pista " + curTrackName + ". La otra pista, " + otherTrackName + ", queda guardada. Puedes guardar esta con Archivo.");
  }
  void dlgSeparate() { dlgSeparate(0); }
  /** modo 0: las dos opciones; 1: solo la voz; 2: solo la musica sin voz. */
  void dlgSeparate(final int mode) {
    if (!needData()) return; stopPlay();
    final Dialog dlg = new Dialog(this, android.R.style.Theme_DeviceDefault_NoActionBar);
    ScrollView sv = new ScrollView(this); final LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); l.setPadding(dp(12), dp(12), dp(12), dp(12)); sv.addView(l);
    TextView t = new TextView(this); t.setText(mode == 1 ? "Separar la voz de la música" : mode == 2 ? "Separar la música de la voz" : "Separar voz y resto, o quitar la voz (karaoke)"); t.setTextSize(22); t.setTypeface(null, android.graphics.Typeface.BOLD); if (Build.VERSION.SDK_INT >= 28) t.setAccessibilityHeading(true); l.addView(t);
    TextView hp = new TextView(this); hp.setTextSize(16);
    hp.setText("Separa lo que está al centro del estéreo (normalmente la voz principal) de lo que está a los lados (música, instrumentos, coros abiertos). No es inteligencia artificial: en muchas canciones deja la voz bastante más baja pero casi nunca la quita del todo, y puede llevarse también el bajo, el bombo o instrumentos que estén al centro, y dejar eco de la voz. Funciona mejor si la voz está centrada y sola. Los coros que estén al centro se van con la voz. Un audio mono no se puede separar. Con Crear las dos pistas, la voz queda en el proyecto y el resto se guarda aparte. Con Quitar la voz, el resto queda en el proyecto. Cambiar a la otra pista pasa de una a otra. Se puede deshacer.");
    l.addView(hp);
    final double[] hard = new double[1], lo = new double[1], hi = new double[1];
    addSlider(l, "Dureza de la separación", 0.5, 4, 0.5, "", 1.5, hard);
    addSlider(l, "Voz desde", 50, 500, 10, " Hz", 100, lo);
    addSlider(l, "Voz hasta", 3000, 16000, 500, " Hz", 12000, hi);
    final TextView st = new TextView(this); st.setTextSize(16); st.setPadding(0, dp(12), 0, 0); st.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE); l.addView(st);
    final int a = lo0(), b = Math.min(data.length, a + 10 * SR); final int[] src = data;
    final Button[] pb = new Button[1];
    pb[0] = btn("Pausar la vista previa del efecto", new Runnable() { public void run() {
      if (!playing || playIsMain) { say("No hay vista previa sonando."); return; }
      if (paused) { if (resumePlay()) { pb[0].setText("Pausar la vista previa del efecto"); say("Vista previa continúa"); } }
      else if (pausePlay()) { pb[0].setText("Continuar vista previa"); say("Vista previa en pausa"); } } });
    for (int k = 0; k < 2; k++) {
      if ((mode == 1 && k == 1) || (mode == 2 && k == 0)) continue;
      final boolean voice = k == 0;
      l.addView(btn(voice ? "Escuchar vista previa de la voz (10 s)" : "Escuchar vista previa sin voz (10 s)", new Runnable() { public void run() {
        stopPlay(); pb[0].setText("Pausar la vista previa del efecto"); st.setText("Preparando vista previa… Detener vista previa cancela."); final long tok = ++procTok;
        final float[][] seg = splitCh(src, a, b);
        new Thread(new Runnable() { public void run() { try {
          float[][] r = Spectral.separate(seg[0], seg[1], hard[0], lo[0], hi[0]); final int[] o = voice ? packSt(r[0], r[1]) : packSt(r[2], r[3]);
          h.post(new Runnable() { public void run() { if (tok != procTok) return; st.setText("Reproduciendo " + (voice ? "la voz" : "el audio sin voz") + "."); startPlay(o, 0, o.length, false); } });
        } catch (final Throwable e) { h.post(new Runnable() { public void run() { st.setText("Error: " + e); } }); } } }).start(); } }));
    }
    l.addView(pb[0]);
    l.addView(btn("Detener la vista previa del efecto", new Runnable() { public void run() { procTok++; stopPlay(); pb[0].setText("Pausar la vista previa del efecto"); st.setText("Vista previa detenida."); say("Vista previa detenida"); } }));
    for (int k = 0; k < 2; k++) {
      if ((mode == 1 && k == 1) || (mode == 2 && k == 0)) continue;
      final boolean keepRest = k == 1;
      l.addView(btn(keepRest ? "Quitar la voz: dejar el resto en el proyecto" : "Crear las dos pistas: voz en el proyecto", new Runnable() { public void run() {
        stopPlay(); boolean mono = true; for (int i = 0; i < src.length && mono; i += 7) if (Math.abs(Pcm.L(src[i]) - Pcm.R(src[i])) > 64) mono = false;
        if (mono) { say("Este audio es mono: los dos lados son iguales, así que todo está al centro. No se puede separar."); return; }
        final long tok = ++procTok; final Dialog pd = procDlg(keepRest ? "Quitando la voz…" : "Separando voz y resto…"); final float[][] seg = splitCh(src, 0, src.length);
        new Thread(new Runnable() { public void run() { try {
          float[][] r = Spectral.separate(seg[0], seg[1], hard[0], lo[0], hi[0]); final int[] v = packSt(r[0], r[1]), rest = packSt(r[2], r[3]);
          h.post(new Runnable() { public void run() { if (tok != procTok) return; try { pd.dismiss(); } catch (Exception e) {}
            if (data != src) { say("El audio cambió mientras se procesaba. No se aplicó."); return; }
            dlg.dismiss(); push();
            if (keepRest) { setData(rest); otherTrack = v; curTrackName = "sin voz"; otherTrackName = "voz"; } else { setData(v); otherTrack = rest; curTrackName = "voz"; otherTrackName = "sin voz"; }
            selA = selB = -1; cursor = Math.min(cursor, data.length); refresh();
            beep(ToneGenerator.TONE_PROP_ACK); say("Procesado. Ahora estás en la pista " + curTrackName + ". La otra pista, " + otherTrackName + ", quedó guardada: usa Cambiar a la otra pista para pasar a ella. Guarda cada una con Archivo. Escucha el resultado: no siempre queda limpio."); } });
        } catch (final Throwable e) { h.post(new Runnable() { public void run() { try { pd.dismiss(); } catch (Exception x) {} if (tok == procTok) say("No se pudo separar: " + e); } }); } } }).start(); } }));
    }
    l.addView(btn("Cerrar esta ventana sin cambiar el audio", new Runnable() { public void run() { procTok++; stopPlay(); dlg.dismiss(); } }));
    dlg.setOnDismissListener(new DialogInterface.OnDismissListener() { public void onDismiss(DialogInterface d) { if (playing && !playIsMain) stopPlay(); } });
    dlg.setContentView(sv); dlg.show();
  }
  int lo0() { return hasSel() ? selLo() : Math.min(cursor, Math.max(0, data.length - 1)); }
  String fmtSec(double x) { return String.format(Locale.US, "%.1f", x).replace('.', ',') + " s"; }

  // ---------- texto a voz (voz de Android) ----------
  TextToSpeech tts; volatile boolean ttsReady;
  void ensureTts() {
    if (tts != null) return;
    tts = new TextToSpeech(getApplicationContext(), new TextToSpeech.OnInitListener() { public void onInit(int st) { ttsReady = st == TextToSpeech.SUCCESS; } });
  }
  void dlgTts() {
    ensureTts();
    LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); l.setPadding(dp(16), dp(8), dp(16), 0);
    final EditText txt = new EditText(this); txt.setHint("Escribe o pega aquí el texto"); txt.setContentDescription("Texto que se convertirá en voz");
    txt.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES); txt.setMinLines(4); txt.setGravity(Gravity.TOP); txt.setTextSize(18);
    l.addView(txt);
    final String[] names = {"Español (España)", "Español (México)", "Español (Estados Unidos)", "English (US)", "Português (Brasil)", "Français"};
    final Locale[] locs = {new Locale("es", "ES"), new Locale("es", "MX"), new Locale("es", "US"), Locale.US, new Locale("pt", "BR"), Locale.FRANCE};
    TextView lt = new TextView(this); lt.setText("Idioma"); lt.setTextSize(16); lt.setPadding(0, dp(8), 0, 0); l.addView(lt);
    final Spinner sp = new Spinner(this); sp.setContentDescription("Idioma de la voz"); sp.setAdapter(new ArrayAdapter<String>(this, android.R.layout.simple_spinner_dropdown_item, names)); l.addView(sp);
    final TextView rl = new TextView(this), pl = new TextView(this); rl.setTextSize(16); pl.setTextSize(16);
    final SeekBar rs = new SeekBar(this), ps = new SeekBar(this); rs.setMax(15); ps.setMax(15); rs.setProgress(5); ps.setProgress(5);
    final Runnable upd = new Runnable() { public void run() {
      String a = String.format(Locale.US, "%.1f", 0.5 + rs.getProgress() * 0.1).replace('.', ','), b = String.format(Locale.US, "%.1f", 0.5 + ps.getProgress() * 0.1).replace('.', ',');
      rl.setText("Velocidad: " + a); pl.setText("Tono: " + b);
      rs.setContentDescription("Velocidad de la voz"); ps.setContentDescription("Tono de la voz");
      if (Build.VERSION.SDK_INT >= 30) { rs.setStateDescription(a); ps.setStateDescription(b); }
    } };
    SeekBar.OnSeekBarChangeListener cl = new SeekBar.OnSeekBarChangeListener() {
      public void onProgressChanged(SeekBar s, int p, boolean u) { upd.run(); } public void onStartTrackingTouch(SeekBar s) {} public void onStopTrackingTouch(SeekBar s) {} };
    rs.setOnSeekBarChangeListener(cl); ps.setOnSeekBarChangeListener(cl); upd.run();
    rl.setPadding(0, dp(8), 0, 0); pl.setPadding(0, dp(8), 0, 0);
    l.addView(rl); l.addView(rs); l.addView(pl); l.addView(ps);
    ScrollView sv = new ScrollView(this); sv.addView(l);
    new AlertDialog.Builder(this).setTitle("Texto a voz").setView(sv)
        .setPositiveButton("Convertir a audio", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) {
          ttsRun(txt.getText().toString().trim(), locs[sp.getSelectedItemPosition()], (float) (0.5 + rs.getProgress() * 0.1), (float) (0.5 + ps.getProgress() * 0.1)); } })
        .setNegativeButton("Cancelar", null).show();
  }
  void ttsRun(String text, Locale loc, float rate, float pitch) {
    if (text.isEmpty()) { say("Escribe primero el texto."); return; }
    if (tts == null || !ttsReady) { say("La voz de Android aún no está lista, o no hay motor de voz instalado. Inténtalo otra vez en unos segundos."); return; }
    int r = tts.setLanguage(loc);
    if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) { say("Ese idioma no está instalado en la voz de Android. Se instala en Ajustes, Texto a voz."); return; }
    tts.setSpeechRate(rate); tts.setPitch(pitch); stopPlay();
    final List<String> parts = new ArrayList<>(); StringBuilder cur = new StringBuilder();
    for (String sn : text.split("(?<=[.!?\\n;:])")) {
      while (sn.length() > 3000) { parts.add(sn.substring(0, 3000)); sn = sn.substring(3000); }
      if (cur.length() + sn.length() > 3000) { parts.add(cur.toString()); cur.setLength(0); }
      cur.append(sn);
    }
    if (cur.toString().trim().length() > 0) parts.add(cur.toString());
    final Pcm.IntList all = new Pcm.IntList(); final int[] idx = {0};
    final File dir = getCacheDir();
    say("Convirtiendo el texto a voz…");
    final Runnable[] next = new Runnable[1];
    tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
      public void onStart(String id) {}
      public void onDone(String id) {
        new Thread(new Runnable() { public void run() {
          try {
            File f = new File(dir, "tts" + idx[0] + ".wav"); int[] d = WavReader.read(f); f.delete(); all.add(d, d.length);
            all.add(new int[SR / 4], SR / 4);
            idx[0]++; if (idx[0] < parts.size()) next[0].run();
            else { final int[] res = all.toArray(); h.post(new Runnable() { public void run() {
              push(); insertAt(cursor, res); int at = cursor; cursor += res.length; selA = at; selB = at + res.length; refresh();
              say("Listo: " + tl(res.length) + " de voz insertados en " + tl(at) + ". Puedes deshacer."); } }); }
          } catch (final Throwable e) { h.post(new Runnable() { public void run() { say("No se pudo convertir: " + e.getMessage()); } }); }
        } }).start();
      }
      public void onError(String id) { h.post(new Runnable() { public void run() { say("La voz de Android falló al convertir el texto."); } }); }
    });
    next[0] = new Runnable() { public void run() {
      File f = new File(dir, "tts" + idx[0] + ".wav"); f.delete();
      int rc = tts.synthesizeToFile(parts.get(idx[0]), new Bundle(), f, "ol" + idx[0]);
      if (rc != TextToSpeech.SUCCESS) h.post(new Runnable() { public void run() { say("La voz de Android no pudo empezar."); } });
    } };
    next[0].run();
  }


  // ---------- mezclador: voz + musica con bajada automatica ----------
  int[] musicData; String musicName = ""; Dialog mixDlg; TextView mixMusicLabel;
  final double[] mv = {0, -6, 15, -45, 60, 400, 700, 0, 0, 2};
  boolean mixDuck = true, mixLoop = true;

  TextView dlgHeading(String t) {
    TextView x = new TextView(this); x.setText(t); x.setTextSize(20); x.setTypeface(null, android.graphics.Typeface.BOLD); x.setPadding(0, dp(18), 0, dp(4));
    if (Build.VERSION.SDK_INT >= 28) x.setAccessibilityHeading(true); return x;
  }
  /** Una barra de ajuste con nombre, valor leido por el lector de pantalla y botones Menos y Mas. */
  void paramRow(LinearLayout l, final Dsp.P p, final double[] v, final int idx, List<Runnable> refreshers) {
    final int steps = (int) Math.round((p.max - p.min) / p.step);
    final TextView lb = new TextView(this); lb.setTextSize(17); lb.setPadding(0, dp(12), 0, 0); l.addView(lb);
    final SeekBar sb = new SeekBar(this); sb.setMax(steps); l.addView(sb);
    final Runnable upd = new Runnable() { public void run() {
      String vs = fmtVal(v[idx], p); lb.setText(p.name + ": " + vs); sb.setContentDescription(p.name);
      if (Build.VERSION.SDK_INT >= 30) sb.setStateDescription(vs);
    } };
    sb.setProgress((int) Math.round((v[idx] - p.min) / p.step)); upd.run();
    sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
      public void onProgressChanged(SeekBar s, int pr, boolean u) { v[idx] = p.min + pr * p.step; upd.run(); }
      public void onStartTrackingTouch(SeekBar s) {} public void onStopTrackingTouch(SeekBar s) {} });
    Button minus = btn("Menos", null), plus = btn("Más", null);
    minus.setContentDescription("Menos " + p.name); plus.setContentDescription("Más " + p.name);
    minus.setOnClickListener(new View.OnClickListener() { public void onClick(View x) { sb.setProgress(Math.max(0, sb.getProgress() - 1)); sb.announceForAccessibility(fmtVal(v[idx], p)); } });
    plus.setOnClickListener(new View.OnClickListener() { public void onClick(View x) { sb.setProgress(Math.min(steps, sb.getProgress() + 1)); sb.announceForAccessibility(fmtVal(v[idx], p)); } });
    l.addView(row(minus, plus));
    refreshers.add(new Runnable() { public void run() { sb.setProgress((int) Math.round((v[idx] - p.min) / p.step)); upd.run(); } });
  }
  void updateMixerLabel() {
    if (mixMusicLabel != null) mixMusicLabel.setText(musicData == null ? "Música: todavía no has elegido ninguna." : "Música: " + musicName + ", dura " + tl(musicData.length) + ".");
  }
  void dlgMixer() {
    if (data.length == 0) { say("Para mezclar necesitas primero la voz. Graba, o abre un audio, y luego vuelve al Mezclador."); beep(ToneGenerator.TONE_PROP_NACK); return; }
    stopPlay();
    final Dialog dlg = new Dialog(this, android.R.style.Theme_DeviceDefault_NoActionBar); mixDlg = dlg;
    ScrollView sv = new ScrollView(this); final LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); l.setPadding(dp(14), dp(12), dp(14), dp(24)); sv.addView(l);
    TextView t = new TextView(this); t.setText("Mezclador"); t.setTextSize(24); t.setTypeface(null, android.graphics.Typeface.BOLD); if (Build.VERSION.SDK_INT >= 28) t.setAccessibilityHeading(true); l.addView(t);
    TextView ex = new TextView(this); ex.setTextSize(16); ex.setText("Pista 1, la voz: es el audio que tienes en el proyecto, dura " + tl(data.length) + ". Pista 2, la música: elígela abajo. Con la bajada automática, la música baja sola cuando hablas y vuelve a subir cuando terminas de hablar.");
    l.addView(ex);
    final TextView ds = new TextView(this); ds.setTextSize(17); ds.setPadding(0, dp(8), 0, dp(4)); ds.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE); ds.setText("Elige una música para empezar.");
    l.addView(ds);
    mixMusicLabel = new TextView(this); mixMusicLabel.setTextSize(17); l.addView(mixMusicLabel); updateMixerLabel();
    l.addView(bigBtn("Elegir la música de fondo…", 0xFF6A1B9A, new Runnable() { public void run() { pick(R_MUSIC, "audio/*"); } }));
    final List<Runnable> refs = new ArrayList<>();
    l.addView(dlgHeading("Volumen de cada pista"));
    paramRow(l, new Dsp.P("Volumen de la voz", -30, 12, 0, 1, " dB"), mv, 0, refs);
    paramRow(l, new Dsp.P("Volumen de la música", -40, 6, -6, 1, " dB"), mv, 1, refs);
    l.addView(dlgHeading("Bajada automática de la música"));
    final CheckBox cd = new CheckBox(this); cd.setText("Bajar la música automáticamente cuando hablo"); cd.setTextSize(18); cd.setChecked(mixDuck); cd.setMinHeight(dp(56));
    cd.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() { public void onCheckedChanged(CompoundButton b, boolean c) { mixDuck = c; } }); l.addView(cd);
    paramRow(l, new Dsp.P("Cuánto baja la música", 0, 40, 15, 1, " dB"), mv, 2, refs);
    paramRow(l, new Dsp.P("Sensibilidad: nivel de voz que activa la bajada", -60, -20, -45, 1, " dB"), mv, 3, refs);
    paramRow(l, new Dsp.P("Rapidez al bajar, tiempo", 10, 500, 60, 10, " ms"), mv, 4, refs);
    paramRow(l, new Dsp.P("Espera antes de subir de nuevo", 0, 1500, 400, 50, " ms"), mv, 5, refs);
    paramRow(l, new Dsp.P("Rapidez al subir, tiempo", 100, 3000, 700, 100, " ms"), mv, 6, refs);
    l.addView(dlgHeading("Forma de la música"));
    final CheckBox cl = new CheckBox(this); cl.setText("Repetir la música si es más corta que la voz"); cl.setTextSize(18); cl.setChecked(mixLoop); cl.setMinHeight(dp(56));
    cl.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() { public void onCheckedChanged(CompoundButton b, boolean c) { mixLoop = c; } }); l.addView(cl);
    paramRow(l, new Dsp.P("Música sola antes de la voz", 0, 20, 0, 0.5, " s"), mv, 7, refs);
    paramRow(l, new Dsp.P("Música sola después de la voz", 0, 20, 0, 0.5, " s"), mv, 8, refs);
    paramRow(l, new Dsp.P("Fundido de la música al final", 0, 10, 2, 0.5, " s"), mv, 9, refs);
    final double[] defs = {0, -6, 15, -45, 60, 400, 700, 0, 0, 2};
    l.addView(dlgHeading("Escuchar y terminar"));
    l.addView(bigBtn("Escuchar vista previa, primeros 20 segundos", 0xFF2E7D32, new Runnable() { public void run() { runMix(dlg, ds, true, false); } }));
    l.addView(btn("Escuchar la mezcla completa del audio con la música", new Runnable() { public void run() { runMix(dlg, ds, false, false); } }));
    l.addView(btn("Detener la vista previa de la mezcla", new Runnable() { public void run() { stopPlay(); ds.setText("Detenido."); } }));
    l.addView(bigBtn("Aplicar mezcla al proyecto", 0xFF1565C0, new Runnable() { public void run() { runMix(dlg, ds, false, true); } }));
    l.addView(btn("Restablecer valores originales", new Runnable() { public void run() {
      System.arraycopy(defs, 0, mv, 0, mv.length); mixDuck = true; mixLoop = true; cd.setChecked(true); cl.setChecked(true);
      for (Runnable r : refs) r.run(); ds.setText("Valores originales restablecidos."); } }));
    l.addView(btn("Cerrar el mezclador", new Runnable() { public void run() { stopPlay(); dlg.dismiss(); } }));
    dlg.setContentView(sv);
    dlg.setOnDismissListener(new DialogInterface.OnDismissListener() { public void onDismiss(DialogInterface d) { if (playing && !playIsMain) stopPlay(); mixDlg = null; mixMusicLabel = null; } });
    dlg.show();
  }
  void runMix(final Dialog dlg, final TextView ds, final boolean preview, final boolean apply) {
    if (musicData == null) { ds.setText("Primero elige una música con el botón Elegir música."); beep(ToneGenerator.TONE_PROP_NACK); return; }
    stopPlay();
    final Mixer.Params p = new Mixer.Params();
    p.voiceDb = mv[0]; p.musicDb = mv[1]; p.duckDb = mv[2]; p.thrDb = mv[3]; p.attackMs = mv[4]; p.holdMs = mv[5]; p.releaseMs = mv[6];
    p.introS = mv[7]; p.outroS = mv[8]; p.fadeS = mv[9]; p.duck = mixDuck; p.loop = mixLoop;
    final int[] src = data, mus = musicData; ds.setText("Mezclando…");
    new Thread(new Runnable() { public void run() {
      try {
        final Mixer.Result r = Mixer.mix(src, mus, p, preview ? 20 * SR : 0);
        h.post(new Runnable() { public void run() {
          String extra = (p.duck ? " La música estuvo baja el " + Math.round(r.duckedPct) + " por ciento del tiempo." : " La bajada automática está apagada.")
              + (r.scaled ? " Bajé el volumen general para evitar distorsión." : "");
          if (apply) {
            if (data != src) { ds.setText("El audio cambió mientras se mezclaba. No se aplicó."); return; }
            push(); setData(r.data); cursor = 0; selA = selB = -1; fileName = "Mezcla"; refresh(); beep(ToneGenerator.TONE_PROP_ACK);
            say("Procesado. Mezcla aplicada al proyecto. Dura " + tl(r.data.length) + "." + extra + " Puedes deshacer, y guardar en MP3 o WAV desde Archivo."); dlg.dismiss();
          } else {
            ds.setText((preview ? "Reproduciendo la vista previa." : "Reproduciendo la mezcla completa, dura " + tl(r.data.length) + ".") + extra);
            startPlay(r.data, 0, r.data.length, false);
          }
        } });
      } catch (final Throwable e) { h.post(new Runnable() { public void run() { ds.setText("No se pudo mezclar: " + e); } }); }
    } }).start();
  }

  // ---------- archivos ----------
  void pick(int code, String type) {
    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT); i.addCategory(Intent.CATEGORY_OPENABLE);
    if (type.equals("*/*")) { i.setType("*/*"); i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"audio/*", "video/*"}); } else i.setType(type);
    pendingVideoPick = type.startsWith("video") && code == R_OPEN;
    startActivityForResult(i, code);
  }
  boolean pendingVideoPick;


  // ---------- convertir: audio a video, video a audio ----------
  void dlgA2V() {
    vidPhotos.clear(); vidNames.clear(); vidUseProject = false; vidAudio = null; vidAudioName = ""; vidAuto = true; vidFade = false;
    final Dialog dlg = new Dialog(this, android.R.style.Theme_DeviceDefault_NoActionBar); vidDlg = null;
    ScrollView sv = new ScrollView(this); final LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); l.setPadding(dp(12), dp(12), dp(12), dp(12)); sv.addView(l);
    TextView t = new TextView(this); t.setText("Audio a video"); t.setTextSize(22); t.setTypeface(null, android.graphics.Typeface.BOLD); if (Build.VERSION.SDK_INT >= 28) t.setAccessibilityHeading(true); l.addView(t);
    TextView hp = new TextView(this); hp.setTextSize(16); hp.setText("Convierte un audio en un video MP4 con una foto fija. Pasos: 1, elige el audio. 2, elige la foto. 3, toca Crear video y elige dónde guardarlo. El video dura lo mismo que el audio."); l.addView(hp);
    vidAudioLbl = new TextView(this); vidAudioLbl.setTextSize(17); vidAudioLbl.setPadding(0, dp(10), 0, 0); vidAudioLbl.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE); vidAudioLbl.setText("Audio: todavía no elegiste ninguno."); l.addView(vidAudioLbl);
    l.addView(btn("1. Elegir el audio de un archivo…", new Runnable() { public void run() { Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT); i.addCategory(Intent.CATEGORY_OPENABLE); i.setType("audio/*"); startActivityForResult(i, R_VAUDIO); } }));
    l.addView(btn("Usar el audio del proyecto", new Runnable() { public void run() { if (!needData()) return; vidUseProject = true; vidAudioLbl.setText("Audio: el del proyecto, dura " + tl(data.length)); say(vidAudioLbl.getText().toString()); } }));
    final TextView pl = new TextView(this); pl.setTextSize(17); pl.setPadding(0, dp(10), 0, 0); pl.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE); pl.setText("Foto: todavía no elegiste ninguna."); l.addView(pl);
    a2vUpdate = new Runnable() { public void run() { pl.setText(vidPhotos.isEmpty() ? "Foto: todavía no elegiste ninguna." : "Foto: " + vidNames.get(vidNames.size() - 1)); } };
    l.addView(btn("2. Elegir la foto…", new Runnable() { public void run() { vidPhotos.clear(); vidNames.clear(); Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT); i.addCategory(Intent.CATEGORY_OPENABLE); i.setType("image/*"); startActivityForResult(i, R_VPHOTO); } }));
    final Button q = btn("calidad", new Runnable() { public void run() {} }); q.setContentDescription(null); q.setText("Calidad: " + VQ_NAMES[vidQ] + ". Toca para cambiar");
    q.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { vidQ = (vidQ + 1) % VQ.length; q.setText("Calidad: " + VQ_NAMES[vidQ] + ". Toca para cambiar"); say(VQ_NAMES[vidQ]); } });
    l.addView(q);
    l.addView(bigBtn("3. Crear video…", 0xFFB71C1C, new Runnable() { public void run() {
      if (vidCurAudio() == null || vidCurAudio().length == 0) { say("Primero elige el audio."); return; }
      if (vidPhotos.isEmpty()) { say("Primero elige la foto."); return; }
      Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT); i.addCategory(Intent.CATEGORY_OPENABLE); i.setType("video/mp4"); i.putExtra(Intent.EXTRA_TITLE, "audio con foto.mp4"); startActivityForResult(i, R_VOUT); } }));
    l.addView(btn("Cerrar esta ventana", new Runnable() { public void run() { dlg.dismiss(); } }));
    dlg.setContentView(sv); dlg.setOnDismissListener(new DialogInterface.OnDismissListener() { public void onDismiss(DialogInterface d) { a2vUpdate = null; } });
    dlg.show(); say("Audio a video. Elige el audio y la foto.");
  }
  void dlgV2A() {
    say("Elige el video del que quieres sacar el audio.");
    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT); i.addCategory(Intent.CATEGORY_OPENABLE); i.setType("video/*"); startActivityForResult(i, R_VEXT);
  }

  // ---------- unir canciones ----------
  Button unirBtn() { Button b = bigBtn("Unir canciones", 0xFF6A1B9A, new Runnable() { public void run() { dlgJoin(); } }); b.setTextSize(19); b.setContentDescription("Unir canciones"); return b; }
  final ArrayList<Uri> joinUris = new ArrayList<>(); final ArrayList<String> joinNames = new ArrayList<>(); double[] joinCf = {3}; boolean joinTrim = true;
  LinearLayout joinBox; Dialog joinDlg; TextView joinSum;
  /** Une en orden con fundido de potencia constante entre una y otra (cf en muestras; 0 = corte directo). */
  static int[] joinMix(List<int[]> parts, int cf) {
    long total = 0; for (int[] a : parts) total += a.length;
    int len = 0; int[] buf = new int[(int) Math.min(total, Integer.MAX_VALUE - 16)];
    for (int k = 0; k < parts.size(); k++) {
      int[] a = parts.get(k);
      if (k == 0) { System.arraycopy(a, 0, buf, 0, a.length); len = a.length; continue; }
      int c = Math.min(cf, Math.min(a.length / 2, len / 2));
      int st = len - c;
      for (int i = 0; i < c; i++) {
        double t = (i + 0.5) / c, gOut = Math.cos(t * Math.PI / 2), gIn = Math.sin(t * Math.PI / 2);
        int x = buf[st + i], y = a[i];
        buf[st + i] = Pcm.pack(Pcm.clip16(Pcm.L(x) * gOut + Pcm.L(y) * gIn), Pcm.clip16(Pcm.R(x) * gOut + Pcm.R(y) * gIn));
      }
      System.arraycopy(a, c, buf, len, a.length - c); len += a.length - c;
    }
    return len == buf.length ? buf : Arrays.copyOf(buf, len);
  }
  void joinRefresh() {
    if (joinBox == null) return; joinBox.removeAllViews(); int n = joinUris.size();
    if (n == 0) { TextView e = new TextView(this); e.setText("No hay canciones en la lista. Toca Añadir canciones."); e.setTextSize(17); joinBox.addView(e); }
    for (int i = 0; i < n; i++) {
      final int k = i; final String nm = "Canción " + (i + 1) + " de " + n + ": " + joinNames.get(i);
      TextView t = new TextView(this); t.setText(nm); t.setTextSize(17); t.setPadding(0, dp(8), 0, 0); joinBox.addView(t);
      Button up = btn("Subir esta canción un lugar", new Runnable() { public void run() { if (k > 0) { Collections.swap(joinUris, k, k - 1); Collections.swap(joinNames, k, k - 1); say("Canción subida a la posición " + k + "."); joinRefresh(); } else say("Ya es la primera."); } });
      Button dn = btn("Bajar esta canción un lugar", new Runnable() { public void run() { if (k < joinUris.size() - 1) { Collections.swap(joinUris, k, k + 1); Collections.swap(joinNames, k, k + 1); say("Canción bajada a la posición " + (k + 2) + "."); joinRefresh(); } else say("Ya es la última."); } });
      Button rm = btn("Quitar esta canción de la lista", new Runnable() { public void run() { String x = joinNames.get(k); joinUris.remove(k); joinNames.remove(k); say("Quitada " + x + "."); joinRefresh(); } });
      up.setContentDescription("Subir un lugar, " + nm); dn.setContentDescription("Bajar un lugar, " + nm); rm.setContentDescription("Quitar de la lista, " + nm);
      joinBox.addView(row(up, dn, rm));
    }
    if (joinSum != null) joinSum.setText(n + " canciones en la lista. Fundido entre canciones: " + (joinCf[0] < 0.05 ? "ninguno, corte directo" : String.format(Locale.US, "%.1f", joinCf[0]).replace('.', ',') + " segundos") + ".");
  }
  void dlgJoin() {
    final Dialog dlg = new Dialog(this, android.R.style.Theme_DeviceDefault_NoActionBar); joinDlg = dlg;
    ScrollView sv = new ScrollView(this); final LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); l.setPadding(dp(12), dp(12), dp(12), dp(12)); sv.addView(l);
    TextView t = new TextView(this); t.setText("Unir canciones"); t.setTextSize(22); t.setTypeface(null, android.graphics.Typeface.BOLD); if (Build.VERSION.SDK_INT >= 28) t.setAccessibilityHeading(true); l.addView(t);
    TextView hp = new TextView(this); hp.setTextSize(16); hp.setText("Une varias canciones o audios en uno solo, uno detrás de otro, con un fundido suave entre ellas para que la mezcla suene bien. Pasos: 1, añade las canciones. 2, ponlas en orden. 3, deja activado quitar el silencio de las puntas, así cada canción entra cuando termina la anterior. 4, elige el largo del fundido (3 segundos por defecto, 0 es corte directo). 5, toca Unir canciones. Al terminar dice Procesado y se abre Guardar, con MP3 a 320 kbps ya elegido."); l.addView(hp);
    l.addView(heading("1. Canciones"));
    l.addView(btn("Añadir canciones a la lista…", new Runnable() { public void run() { Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT); i.addCategory(Intent.CATEGORY_OPENABLE); i.setType("audio/*"); i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true); startActivityForResult(i, R_JOIN); } }));
    joinBox = new LinearLayout(this); joinBox.setOrientation(LinearLayout.VERTICAL); l.addView(joinBox);
    final CheckBox tr = new CheckBox(this); tr.setText("Quitar el silencio del principio y del final de cada canción antes de unir"); tr.setTextSize(17); tr.setChecked(joinTrim);
    tr.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() { public void onCheckedChanged(CompoundButton b, boolean c) { joinTrim = c; say(c ? "Se quitará el silencio de las puntas de cada canción, así la siguiente entra justo cuando termina la anterior." : "No se quitará el silencio de las puntas."); } });
    l.addView(tr);
    l.addView(heading("2. Fundido entre canciones"));
    addSlider(l, "Largo del fundido entre canciones (0 es corte directo)", 0, 15, 0.5, " s", joinCf[0], joinCf, new Runnable() { public void run() { joinRefresh(); } });
    l.addView(heading("3. Unir"));
    joinSum = new TextView(this); joinSum.setTextSize(16); joinSum.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE); l.addView(joinSum);
    l.addView(bigBtn("Unir canciones en un solo audio", 0xFF6A1B9A, new Runnable() { public void run() { doJoin(); } }));
    l.addView(btn("Cerrar esta ventana", new Runnable() { public void run() { dlg.dismiss(); } }));
    dlg.setContentView(sv); dlg.setOnDismissListener(new DialogInterface.OnDismissListener() { public void onDismiss(DialogInterface d) { joinDlg = null; joinBox = null; joinSum = null; } });
    dlg.show(); joinRefresh(); say("Unir canciones. Toca Añadir canciones a la lista.");
  }
  void doJoin() {
    if (joinUris.size() < 2) { say("Añade al menos dos canciones para unirlas."); return; }
    final boolean trim = joinTrim; final ArrayList<Uri> us = new ArrayList<>(joinUris); final int cf = (int) Math.round(joinCf[0] * SR);
    stopPlay(); final long tok = ++procTok; final Dialog pd = procDlg("Uniendo " + us.size() + " canciones… puede tardar"); getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    new Thread(new Runnable() { public void run() {
      try {
        final ArrayList<int[]> parts = new ArrayList<>(); long tot = 0; long trimmedTot = 0;
        for (int i = 0; i < us.size(); i++) {
          if (tok != procTok) return; final int ii = i;
          h.post(new Runnable() { public void run() { if (tok == procTok) say("Leyendo la canción " + (ii + 1) + " de " + us.size() + "."); } });
          int[] d = Media.decode(MainActivity.this, us.get(i));
          if (trim) { int a0 = Silence.leadingCut(d, 0, d.length, -50, SR / 50); int e0 = Silence.trailingCut(d, 0, d.length, -50, SR / 50);
            if (a0 >= 0 && e0 >= 0 && a0 + e0 < d.length - SR) { trimmedTot += a0 + e0; d = Arrays.copyOfRange(d, a0, d.length - e0); } }
          parts.add(d); tot += d.length;
          if (tot > 400L * SR * 60) throw new IOException("las canciones suman demasiado, más de 400 minutos");
        }
        if (tok != procTok) return;
        final int[] r = joinMix(parts, cf); final long trimmed = trimmedTot;
        h.post(new Runnable() { public void run() {
          if (tok != procTok) return; endVid(pd);
          push(); setData(r); cursor = 0; selA = selB = -1; fileName = "canciones unidas"; saveName = "canciones unidas"; refresh();
          prefs.edit().putInt("saveFmt", 3).apply(); beep(ToneGenerator.TONE_PROP_ACK);
          say("Procesado. Se unieron " + us.size() + " canciones." + (trim ? " Se quitaron " + tl(trimmed) + " de silencio en total." : "") + " El audio dura " + tl(r.length) + ". Ahora elige dónde guardarlo: MP3 a 320 kbps ya está elegido.");
          if (joinDlg != null) joinDlg.dismiss(); dlgSave(); } });
      } catch (final Throwable e) { h.post(new Runnable() { public void run() { endVid(pd); if (tok == procTok) say("No se pudieron unir las canciones: " + (e instanceof OutOfMemoryError ? "el teléfono se quedó sin memoria; prueba con menos canciones" : e.getMessage())); } }); }
    } }).start();
  }

  // ---------- guardar en una carpeta elegida ----------
  static final String[] SAVE_FMT = {"MP3, 128 kbps (normal)", "MP3, 192 kbps (alta calidad)", "MP3, 256 kbps", "MP3, 320 kbps (máxima calidad)", "WAV (sin pérdida, pesa más)", "M4A (AAC, para teléfonos y Apple)", "FLAC (sin pérdida, pesa la mitad que WAV)", "AIFF (sin pérdida, para Mac y programas de audio)", "AAC suelto (archivo .aac)", "Opus (muy buena calidad con poco peso, Android 10 o más)"};
  static final int[] SAVE_KBPS = {128, 192, 256, 320, 0, 0, 0, 0, 0, 0};
  static final String[] SAVE_EXT = {".mp3", ".mp3", ".mp3", ".mp3", ".wav", ".m4a", ".flac", ".aif", ".aac", ".opus"};
  static final String[] SAVE_MIME = {"audio/mpeg", "audio/mpeg", "audio/mpeg", "audio/mpeg", "audio/x-wav", "audio/mp4", "audio/flac", "audio/aiff", "audio/aac", "audio/ogg"};
  String saveName = null;
  /** "prueba guardada", o "Audio guardado" si no hay nombre. */
  static String savedMsg(String file) {
    String b = file == null ? "" : file.replaceAll("\\.[A-Za-z0-9]{1,5}$", "").trim();
    if (b.length() == 0 || b.equals("archivo")) return "Audio guardado.";
    return b + " guardada.";
  }
  String folderLabel() {
    String t = prefs.getString("saveTree", null); if (t == null) return null;
    try { String id = DocumentsContract.getTreeDocumentId(Uri.parse(t)); int c = id.indexOf(':'); String n = c >= 0 ? id.substring(c + 1) : id; if (n.length() == 0) n = "almacenamiento principal"; return n; } catch (Exception e) { return "carpeta elegida"; }
  }
  void dlgSave() {
    if (!needData()) return;
    LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); l.setPadding(dp(16), dp(8), dp(16), 0);
    if (saveName == null) saveName = fileName.replaceAll("\\.[A-Za-z0-9]{1,4}$", "").replaceAll("[\\\\/:*?\"<>|]", "_");
    final EditText nm = field("Nombre del archivo, sin la extensión", saveName); l.addView(nm);
    TextView ft = new TextView(this); ft.setTextSize(16); ft.setText("Formato:"); l.addView(ft);
    final RadioGroup rg = new RadioGroup(this); int cur = prefs.getInt("saveFmt", 0);
    for (int i = 0; i < SAVE_FMT.length; i++) { RadioButton rb = new RadioButton(this); rb.setId(1000 + i); rb.setText(SAVE_FMT[i]); rb.setTextSize(17); rb.setMinHeight(dp(48)); rg.addView(rb); }
    rg.check(1000 + cur); l.addView(rg);
    final TextView fl = new TextView(this); fl.setTextSize(16); String lb = folderLabel();
    fl.setText(lb == null ? "Carpeta: todavía no elegiste ninguna." : "Carpeta elegida: " + lb); l.addView(fl);
    final AlertDialog[] dl = new AlertDialog[1];
    l.addView(btn("Elegir la carpeta donde guardar…", new Runnable() { public void run() {
      saveName = nm.getText().toString().trim(); prefs.edit().putInt("saveFmt", Math.max(0, rg.getCheckedRadioButtonId() - 1000)).apply();
      if (dl[0] != null) dl[0].dismiss();
      Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
      i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
      startActivityForResult(i, R_TREE); } }));
    ScrollView sv = new ScrollView(this); sv.addView(l);
    AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle("Guardar audio").setView(sv)
      .setPositiveButton("Guardar", null).setNeutralButton("Guardar con el selector de archivos de Android", null).setNegativeButton("Cancelar", null);
    final AlertDialog d = b.create(); dl[0] = d; d.show();
    d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
      int f = Math.max(0, rg.getCheckedRadioButtonId() - 1000); String n = nm.getText().toString().trim().replaceAll("[\\\\/:*?\"<>|]", "_");
      if (n.length() == 0) { say("Escribe un nombre para el archivo."); return; }
      if (prefs.getString("saveTree", null) == null) { say("Primero toca Elegir carpeta."); return; }
      saveName = n; prefs.edit().putInt("saveFmt", f).apply(); d.dismiss(); saveToTree(f, n); } });
    d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
      int f = Math.max(0, rg.getCheckedRadioButtonId() - 1000); prefs.edit().putInt("saveFmt", f).apply(); d.dismiss();
      pendingKbps = SAVE_KBPS[f]; pendingFmt = f; saveAs(R_FMT, SAVE_MIME[f], SAVE_EXT[f]); } });
  }
  void saveToTree(final int f, final String name) {
    final String t = prefs.getString("saveTree", null); if (t == null || !needData()) return;
    final int[] d = data; final int kb = SAVE_KBPS[f]; say("Guardando " + name + SAVE_EXT[f] + " en la carpeta " + folderLabel() + "…");
    new Thread(new Runnable() { public void run() {
      try {
        Uri tree = Uri.parse(t);
        Uri parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
        Uri out = DocumentsContract.createDocument(getContentResolver(), parent, SAVE_MIME[f], name + SAVE_EXT[f]);
        if (out == null) throw new IOException("la carpeta no permite crear archivos");
        Media.saveFmt(MainActivity.this, out, f, kb, d);
        final String real = nameOf(MainActivity.this, out);
        h.post(new Runnable() { public void run() { beep(ToneGenerator.TONE_PROP_ACK); say(savedMsg(real) + " En la carpeta " + folderLabel() + "."); } });
      } catch (final Throwable e) { h.post(new Runnable() { public void run() { say("No se pudo guardar en esa carpeta: " + e.getMessage() + ". Toca Guardar audio y elige otra carpeta, o usa Guardar con el selector de Android."); } }); }
    } }).start();
  }
  void saveAs(int code, String mime, String ext) {
    if (!needData()) return;
    Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT); i.addCategory(Intent.CATEGORY_OPENABLE); i.setType(mime);
    String base = fileName.replaceAll("\\.[A-Za-z0-9]{1,4}$", "").replaceAll("[\\\\/:*?\"<>|]", "_");
    i.putExtra(Intent.EXTRA_TITLE, base + ext); startActivityForResult(i, code);
  }
  static String nameOf(Context cx, Uri u) {
    try (android.database.Cursor c = cx.getContentResolver().query(u, null, null, null, null)) {
      if (c != null && c.moveToFirst()) { int i = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME); if (i >= 0) return c.getString(i); }
    } catch (Exception e) {}
    return "archivo";
  }

  @Override protected void onActivityResult(final int rc, int res, final Intent it) {
    super.onActivityResult(rc, res, it);
    if (rc == R_VPHOTO || rc == R_VAUDIO || rc == R_VOUT) { vidResult(rc, res, it); return; }
    if (rc == R_TREE) {
      if (res == RESULT_OK && it != null && it.getData() != null) {
        Uri tu = it.getData();
        try { getContentResolver().takePersistableUriPermission(tu, Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION); } catch (Exception e) {}
        prefs.edit().putString("saveTree", tu.toString()).apply(); say("Carpeta elegida: " + folderLabel() + ".");
      } else say("No se cambió la carpeta.");
      h.postDelayed(new Runnable() { public void run() { dlgSave(); } }, 600); return;
    }
    if (rc == R_JOIN) {
      if (res == RESULT_OK && it != null) {
        ArrayList<Uri> got = new ArrayList<>();
        if (it.getClipData() != null) for (int i = 0; i < it.getClipData().getItemCount(); i++) got.add(it.getClipData().getItemAt(i).getUri()); else if (it.getData() != null) got.add(it.getData());
        for (Uri u : got) { joinUris.add(u); joinNames.add(nameOf(this, u)); }
        say("Se añadieron " + got.size() + " canciones. Ahora hay " + joinUris.size() + " en la lista."); joinRefresh();
      } else say("No se añadió ninguna canción.");
      return;
    }
    if (rc == R_VEXT) {
      if (res != RESULT_OK || it == null || it.getData() == null) { say("Cancelado."); return; }
      final Uri vu = it.getData(); final String vn = nameOf(this, vu); say("Sacando el audio de " + vn + "…"); stopPlay();
      new Thread(new Runnable() { public void run() {
        try { final int[] d = Media.decode(MainActivity.this, vu);
          if (d.length == 0) throw new IOException("el video no tiene audio");
          h.post(new Runnable() { public void run() { push(); setData(d); cursor = 0; selA = selB = -1; fileName = vn; saveName = null; refresh();
            beep(ToneGenerator.TONE_PROP_ACK); say("Procesado. Audio sacado de " + vn + ", dura " + tl(d.length) + ". Ahora elige el formato y la carpeta para guardarlo."); dlgSave(); } });
        } catch (final Throwable e) { h.post(new Runnable() { public void run() { say("No pude sacar el audio de ese video: " + e.getMessage()); } }); } } }).start();
      return;
    }
    if (rc == R_PLIST) { if (res == RESULT_OK && it != null) plAddFrom(it); else say("No se añadió ningún audio."); return; }
    if (res != RESULT_OK || it == null || it.getData() == null) { say("Cancelado."); return; }
    final Uri u = it.getData();
    switch (rc) {
      case R_OPEN: case R_INSERT: case R_MIX: case R_STEREO: case R_PLAY: {
        final String nm = nameOf(this, u); say("Leyendo " + nm + "…"); stopPlay();
        new Thread(new Runnable() { public void run() {
          try {
            final int[] d = Media.decode(MainActivity.this, u);
            h.post(new Runnable() { public void run() {
              push();
              if (rc == R_OPEN || rc == R_STEREO || rc == R_PLAY) { setData(d); cursor = 0; selA = selB = -1; fileName = nm; say("Abierto " + nm + ". Dura " + tl(d.length) + "."); if (rc == R_STEREO) { refresh(); dlgEffectByName("Mono a estéreo"); } if (rc == R_PLAY) { refresh(); playFromCursor(); } }
              else if (rc == R_INSERT) { insertAt(cursor, d); say("Insertado " + nm + ": " + tl(d.length) + " en " + tl(cursor) + "."); cursor += d.length; }
              else {
                int end = cursor + d.length; int[] r = Arrays.copyOf(data, Math.max(data.length, end));
                for (int i = 0; i < d.length; i++) r[cursor + i] = Pcm.pack(Pcm.clip16(Pcm.L(r[cursor + i]) + Pcm.L(d[i])), Pcm.clip16(Pcm.R(r[cursor + i]) + Pcm.R(d[i])));
                setData(r); say("Mezclado " + nm + " en " + tl(cursor) + ".");
              }
              refresh();
            } });
          } catch (final Throwable e) { h.post(new Runnable() { public void run() { say("No pude leer ese archivo: " + e.getMessage()); } }); }
        } }).start();
        break;
      }
      case R_MUSIC: {
        final String nm = nameOf(this, u); say("Leyendo la música " + nm + "…");
        new Thread(new Runnable() { public void run() {
          try {
            final int[] d = Media.decode(MainActivity.this, u);
            h.post(new Runnable() { public void run() {
              musicData = d; musicName = nm; updateMixerLabel(); beep(ToneGenerator.TONE_PROP_ACK);
              String m = "Música cargada: " + nm + ", dura " + tl(d.length) + ".";
              say(m); if (mixMusicLabel == null) dlgMixer();
            } });
          } catch (final Throwable e) { h.post(new Runnable() { public void run() { say("No pude leer esa música: " + e.getMessage()); } }); }
        } }).start();
        break;
      }
      case R_FMT: case R_WAV: case R_MP3: case R_M4A: {
        final int[] d = data; say("Guardando…");
        new Thread(new Runnable() { public void run() {
          try {
            Media.saveFmt(MainActivity.this, u, rc == R_FMT ? pendingFmt : rc == R_M4A ? 5 : rc == R_WAV ? 4 : 0, pendingKbps, d);
            final String nm = nameOf(MainActivity.this, u);
            h.post(new Runnable() { public void run() { say(savedMsg(nm)); } });
          } catch (final Throwable e) { h.post(new Runnable() { public void run() { say("No se pudo guardar: " + e); } }); }
        } }).start();
        break;
      }
      case R_VTRIM: {
        pendingVideo = u; double dur = Media.durationSec(this, u);
        LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); l.setPadding(dp(16), dp(8), dp(16), 0);
        final EditText a = field("Desde (segundos o minutos:segundos)", "0"), b = field("Hasta (vacío = hasta el final)", ""); l.addView(a); l.addView(b);
        new AlertDialog.Builder(this).setTitle("Recortar video").setMessage(dur > 0 ? "El video dura " + tl((long) (dur * SR)) + ". Corta sin perder calidad; el inicio puede adelantarse un poco hasta el cuadro clave anterior." : "No supe la duración.")
            .setView(l).setPositiveButton("Siguiente", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) {
              double x = parseTime(a.getText().toString()), y = b.getText().toString().trim().isEmpty() ? 0 : parseTime(b.getText().toString());
              if (x < 0 || y < 0 || (y > 0 && y <= x)) { say("Los tiempos no son válidos."); return; }
              pendingStart = x; pendingEnd = y;
              Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT); i.addCategory(Intent.CATEGORY_OPENABLE); i.setType("video/mp4"); i.putExtra(Intent.EXTRA_TITLE, "video recortado.mp4");
              startActivityForResult(i, R_VTRIM_OUT); } })
            .setNegativeButton("Cancelar", null).show();
        break;
      }
      case R_VTRIM_OUT: {
        final Uri in = pendingVideo; final double s = pendingStart, e = pendingEnd; say("Recortando el video…");
        new Thread(new Runnable() { public void run() {
          try { Media.trimVideo(MainActivity.this, in, u, s, e); h.post(new Runnable() { public void run() { say("Video recortado y guardado."); } }); }
          catch (final Throwable ex) { h.post(new Runnable() { public void run() { say("No se pudo recortar el video: " + ex); } }); }
        } }).start();
        break;
      }
      case R_VADD: {
        if (!needData()) return; pendingVideo = u;
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT); i.addCategory(Intent.CATEGORY_OPENABLE); i.setType("video/mp4"); i.putExtra(Intent.EXTRA_TITLE, "video con audio nuevo.mp4");
        startActivityForResult(i, R_VADD_OUT);
        break;
      }
      case R_VADD_OUT: {
        final Uri in = pendingVideo; final int[] d = data; say("Creando el video con tu audio…");
        new Thread(new Runnable() { public void run() {
          try { Media.replaceVideoAudio(MainActivity.this, in, u, d); h.post(new Runnable() { public void run() { say("Video guardado con el audio editado."); } }); }
          catch (final Throwable ex) { h.post(new Runnable() { public void run() { say("No se pudo crear el video: " + ex); } }); }
        } }).start();
        break;
      }
    }
  }

  @Override protected void onDestroy() { super.onDestroy(); try { if (vox != null) vox.shutdown(); } catch (Exception e) {} plRelease(); dropPlFocus(); playing = false; dropFocus(); try { stopService(new Intent(this, PlayService.class)); } catch (Exception e) {} if (tts != null) tts.shutdown(); }

  @Override protected void onPause() {
    super.onPause();
    if (recording) stopRec();
    // la reproduccion sigue con la pantalla apagada (servicio en primer plano)
  }
      }
