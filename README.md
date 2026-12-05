# OL Producciones Editor (Android)

**ES:** Editor de audio para Android, accesible con lectores de pantalla (TalkBack) y claro para quienes ven: grabar, editar, efectos, mezclador con bajada automática, silencios, separar voz, reproductor y creador de video con fotos.

**EN:** Android audio editor, accessible with screen readers (TalkBack) and clear for sighted users: record, edit, effects, mixer with auto-ducking, silence tools, voice separation, audio player and photo video maker.

Nombre sugerido del repositorio / suggested repo name: `ol-producciones-editor-android`

## Estado / Status
Versión de prueba 1.6. Escrita sin acceso a un teléfono: **no se ha probado en dispositivos reales ni con TalkBack**. Pruebas hechas solo en JVM con señales sintéticas para el procesamiento de audio. Test version 1.6. Written without a physical device: not tested on real phones or with TalkBack; audio DSP checked only on the JVM with synthetic signals.

## Requisitos / Requirements
Android 10 a 16 (minSdk 29, targetSdk 34). Java 8, sin Gradle, sin AndroidX. Solo una dependencia externa: [jump3r](https://codeberg.org/sciss/jump3r) (puerto de LAME a Java, LGPL 2.1 o posterior), que **no** se incluye aquí; descárgala y pasa su ruta a `build.sh`. `stub/` contiene una clase mínima `javax.sound.sampled.AudioFormat` que jump3r necesita y Android no trae.

## Compilar / Build
```
export ANDROID_JAR=.../android-34/android.jar BUILD_TOOLS=.../build-tools/34.0.0 JUMP3R_JAR=.../jump3r.jar
export KEYSTORE=mi.jks KS_ALIAS=alias KS_PASS=clave   # tu propia llave
./build.sh
```

## Licencia / License
Sin definir todavía: el autor debe elegirla. Al repartir un APK hay que respetar la LGPL de jump3r. No license chosen yet; the owner must pick one. Distributing an APK must respect jump3r's LGPL.

Creado por DJ Ovi de OL Producciones.
