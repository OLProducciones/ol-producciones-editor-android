# ol producciones editor de audio para Android

**ES:** Editor de audio para Android, accesible con lectores de pantalla (TalkBack) y claro para quienes ven: grabar, editar, efectos, mezclador con bajada automática, silencios, separar voz, reproductor y creador de video con fotos.

**EN:** Android audio editor, accessible with screen readers (TalkBack) and clear for sighted users: record, edit, effects, mixer with auto-ducking, silence tools, voice separation, audio player and photo video maker.

Creado por Osvaldo Luis Ortiz Martínez.

## Estado / Status
Versión 3.2 (oficial). La app busca sola las actualizaciones en GitHub al abrirla y además cada 2 horas aunque esté cerrada, y avisa cuando hay una versión nueva, que se descarga e instala con un toque. Probada por el autor en su teléfono. La accesibilidad con lectores de pantalla se cuidó en el diseño (etiquetas habladas, anuncios y voz propia de la app), pero no se verificó con TalkBack en una amplia variedad de dispositivos: si encuentras un problema, repórtalo. El procesamiento de audio se verificó además en JVM con señales sintéticas.

Version 3.2 (official). The app checks GitHub for updates when opened and also every 2 hours even while closed, and offers to download and install a new version with one tap. Tested by the author on his phone. Screen-reader accessibility was designed in (spoken labels, announcements and the app's own voice) but not verified with TalkBack across a wide range of devices: please report any issue. Audio processing was also checked on the JVM with synthetic signals.

## Requisitos / Requirements
Android 10 a 16 (minSdk 29, targetSdk 34). Java 8, sin Gradle, sin AndroidX. Solo una dependencia externa: [jump3r](https://codeberg.org/sciss/jump3r) (puerto de LAME a Java, LGPL 2.1 o posterior), que **no** se incluye aquí; descárgala y pasa su ruta a `build.sh`. `stub/` contiene una clase mínima `javax.sound.sampled.AudioFormat` que jump3r necesita y Android no trae.

## Compilar / Build
```
export ANDROID_JAR=.../android-34/android.jar BUILD_TOOLS=.../build-tools/34.0.0 JUMP3R_JAR=.../jump3r.jar
export KEYSTORE=mi.jks KS_ALIAS=alias KS_PASS=clave   # tu propia llave / your own key
./build.sh
```

## Licencia / License
Licencia cerrada (código cerrado). Los términos completos están en el archivo `LICENSE` de este repositorio y en `assets/LICENCIA.txt` dentro de la app (también visibles en su pantalla "Acerca de"). En resumen: uso gratuito, personal y no comercial; no se permite vender, modificar, descompilar ni crear obras derivadas. Al compilar hay que respetar además la LGPL 2.1+ de jump3r.

Closed (proprietary) license. Full terms in the `LICENSE` file of this repository and in `assets/LICENCIA.txt` inside the app (also shown on its "About" screen). In short: free, personal, non-commercial use; no selling, modifying, decompiling or derivative works. Building must also respect jump3r's LGPL 2.1+.
