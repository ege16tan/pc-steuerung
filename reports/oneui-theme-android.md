# One-UI-Look lohnt als eigenes Compose-Theme

Für die Compose-App „PC Steuerung“ sind die beiden genannten Repos `OneUIProject/oneui-design` und `tribalfs/oneui-design` **kein direkter Baustein**: Sie liefern klassische Android-Views, XML-Themes und Ressourcen, keine Compose-Komponenten und kein Material-3-Theme ([OneUIProject README](https://github.com/OneUIProject/oneui-design/blob/main/README.md), [tribalfs README](https://github.com/tribalfs/oneui-design/blob/main/README.md)). Der realistische Weg ist ein **eigenes Theme-Set in Compose** (Farbschema, Typografie, Formen) neben dem vorhandenen Material-You-Modus, wahlweise in einer APK mit Umschalter oder zusätzlich als zweite APK-Variante. Ein echtes „Theme-Plugin“ von außen gibt es auf Android für Drittanbieter-Apps nicht.

## Beide Repos bauen One UI für klassische Views, nicht für Compose

| | `OneUIProject/oneui-design` | `tribalfs/oneui-design` |
|---|---|---|
| Rolle | Original, One-UI-4-Designbibliothek (2022, Java) | Kotlin-Derivat, One UI 6/7/8, aktiv |
| Letzter Commit / Version | 25.07.2023, v1.2.6 | 10.11.2026, 0.9.20+oneui8 |
| Stars | 228 | 129 |
| Lizenz | MIT | MIT |
| Bezug | Maven Central `io.github.oneuiproject:design:1.2.6` | nur GitHub Packages (401 ohne Token; Issue #25 offen) |
| Technik | AppCompat-Theme, Android-Views, SESL-Abhängigkeiten | AppCompat-Theme, Views, ersetzt AndroidX/Material durch SESL-Forks; compileSdk 37, AGP 9.3.2 |

Quellen: [OneUIProject API](https://api.github.com/repos/OneUIProject/oneui-design), [tribalfs API](https://api.github.com/repos/tribalfs/oneui-design), [POM 1.2.6](https://repo1.maven.org/maven2/io/github/oneuiproject/design/1.2.6/design-1.2.6.pom), [tribalfs Issue #25](https://github.com/tribalfs/oneui-design/issues/25), [tribalfs build](https://github.com/tribalfs/oneui-design/blob/main/build.gradle.kts).

- `OneUIProject` ist das Original, `tribalfs` die davon abstammende, eigenständig weiterentwickelte Kotlin-Fassung (GitHub führt sie nicht als Fork; beide Copyright-Zeilen stehen in der tribalfs-Lizenz) ([tribalfs LICENSE](https://github.com/tribalfs/oneui-design/blob/main/LICENSE)).
- Beide sind **View-Bibliotheken**: keine Compose-Quellen, kein Compose-Compiler-Plugin ([lib/build.gradle.kts](https://github.com/tribalfs/oneui-design/blob/main/lib/build.gradle.kts)). Ein Einsatz in unserer App ginge nur über `AndroidView`/AppCompat und würde SESL gegen unsere AndroidX-/Material-3-Welt setzen – ein invasiver Eingriff mit offenem Kompatibilitätsrisiko.
- Für einen Look reichen die Repos als **Vorlage**: Farbwerte, Radien (z. B. 26 dp für Buttons, 12/8 dp, 8–26 dp Listen), Dimens und Gewichte (300/400/600/700). Viele Farbtokens verweisen allerdings auf `sesl_*` aus den SESL-Modulen, sind also nicht direkt ablesbar ([tribalfs dimens.xml](https://github.com/tribalfs/oneui-design/blob/main/lib/src/main/res/values/dimens.xml), [tribalfs colors.xml](https://github.com/tribalfs/oneui-design/blob/main/lib/src/main/res/values/colors.xml)).

## Samsung-Schrift und -Icons sind die heiklen Punkte

- **SamsungOne** ist proprietär („All rights reserved“, Marke); eine öffentliche Lizenz zur Nutzung in Drittanbieter-Apps wurde nicht gefunden ([cufonfonts](https://www.cufonfonts.com/font/samsungone), [font.download](https://font.download/font/samsungone)).
- Die mitgelieferte `samsungsharpsans_bold.otf` steht in beiden Repos nur unter dem MIT-Text des Codes; keine separate Font-Lizenz ([LICENSE OneUIProject](https://github.com/OneUIProject/oneui-design/blob/main/LICENSE)).
- Samsungs eigener One-UI-Design-Guide nennt **Roboto** als Standardschrift der UI ([Design Guidelines PDF](https://design.samsung.com/global/contents/one-ui/download/oneui_design_guide_eng.pdf)).
- `oneui-icons` hat im Repo MIT, die Icons stammen aber aus Samsung-Apps extrahiert – die Rechtekette ist unklar ([Repo](https://github.com/OneUIProject/oneui-icons)).
- Das Compose-Projekt `Oneuix` vermeidet das ausdrücklich: keine Samsung-Fonts/-Icons, auf Samsung-Geräten Systemschrift/-Icons ([Oneuix README](https://github.com/Koch2333/Oneuix)).

Für unsere App heißt das: **keine Samsung-Dateien ausliefern**, sondern Systemschrift (Roboto bzw. auf Samsung `sec`) und eigene/System-Icons verwenden. Der Name „One UI“ sollte reine Stilbeschreibung bleiben, kein Markenauftritt.

## Compose-Alternativen existieren, sind aber jung oder unfertig

- **Koch2333/Oneuix** (Apache-2.0): Compose-Bibliothek mit Theme-/Motion-Tokens, `OneuixTheme`, `OneuixScaffold`, App-Bar, Navigation, Buttons, Switch/Radio/Slider/Textfelder, Dialogen, BottomSheet, Preferences. Version **0.2.4 vom 10.12.2026**, 10 Stars, API kann sich ändern; AARs nur über JitPack oder `publishToMavenLocal` ([Repo](https://github.com/Koch2333/Oneuix)).
- **SimonBumiller/oneui-compose** (Apache-2.0): „Work in Progress“, letzter Push Mai 2024, 54 Stars ([Repo](https://github.com/SimonBumiller/oneui-compose)).
- Fazit: Für den Look unserer eigenen Screens wäre `Oneuix` ein Risiko (0.x, wenige Tage alt, gegen Material3-Interna gebaut); als **Referenz** für Radien/Farben/Motion nützlich, als Abhängigkeit derzeit nicht empfohlen.

## Ein Theme-Plugin per Overlay ist für normale Apps nicht machbar

- Runtime Resource Overlays (RRO) werden nur von System-/Partitions-Overlays oder mit `CHANGE_OVERLAY_PACKAGES` aktiviert; `OverlayManager` ist `@SystemApi` ([AOSP RRO](https://source.android.com/docs/core/runtime/rros), [OverlayManager.java](https://android.googlesource.com/platform/frameworks/base/+/HEAD/core/java/android/content/om/OverlayManager.java)). Ein von Nutzern installiertes „Theme-Plugin-APK“ kann das Aussehen unserer App also nicht von außen ändern.
- Was geht: eine **App-interne Theme-Abstraktion**. In Compose wählt ein `AppTheme`-Composable je nach Auswahl `ColorScheme`, `Typography` und `Shapes` und steckt sie in `MaterialTheme` ([Material 3 in Compose](https://developer.android.com/develop/ui/compose/designsystems/material3)); eigene Zusatz-Tokens wie Kartenradien laufen über `CompositionLocal` oder Extension Properties ([Custom design systems](https://developer.android.com/develop/ui/compose/designsystems/custom)).
- „Material You“ ist in Compose nur die Farbquelle `dynamicLightColorScheme`/`dynamicDarkColorScheme` (ab API 31, `@RequiresApi(31)`) – kein fertiges zweites Theme ([API-Referenz](https://developer.android.com/reference/kotlin/androidx/compose/material3/package-summary#dynamiclightcolorscheme)). Unsere App nutzt das bereits (`MainActivity.kt`, ~Zeile 159–177) mit Fallback auf `lightColorScheme()`/`darkColorScheme()` und `animatedColorScheme`.
- Saubere Trennung: **Modus** (System/Hell/Dunkel) und **Palette** (Material You / One UI) getrennt halten. Für den Umschalter reicht Zustand in Compose (kein Activity-Neustart); `AppCompatDelegate`/`UiModeManager` wäre nur nötig, wenn XML-Ressourcen oder der Splash Screen mitwechseln sollen ([Dark theme](https://developer.android.com/develop/ui/views/theming/darktheme)).
- Achtung Kontrast: `on*`-Rollen korrekt paaren und die bestehenden `copy(alpha=…)`-Stellen in beiden Schemata prüfen; Samsung-Geräte können bei dynamischen Farben von der Google-Palette abweichen ([material-components-android #3924](https://github.com/material-components/material-components-android/issues/3924)).

## Zwei APK-Varianten sind möglich, teilen aber keine Daten

Eine Flavor-Dimension `look` mit `standard` und `oneui` ergibt die Varianten `standardRelease` und `oneuiRelease`; Signierung aus `buildTypes.release` gilt für beide, App-Name/Icon kommen aus `src/<flavor>/res`, `BuildConfig` braucht in AGP 8 `buildFeatures { buildConfig = true }` ([Build variants](https://developer.android.com/build/build-variants), [AGP 8.0 Notes](https://developer.android.com/build/releases/agp-8-0-0-release-notes)).

- **Nur `oneui` bekommt `applicationIdSuffix = ".oneui"`**; `standard` behält `com.example.pcsteuerung` und bleibt für Bestandsnutzer updatefähig. Mit Suffix ist die One-UI-App eine separate App: parallel installierbar, eigenes Icon, **eigene** SharedPreferences/Keystore-Daten (Profile und Auto-Login fehlen dort anfangs) ([Configure app module](https://developer.android.com/build/configure-app-module), [Save data](https://developer.android.com/training/basics/data-storage/shared-preferences)).
- Für den bestehenden In-App-Updater (`app-release.apk`) müsste die One-UI-Variante ein eigenes Asset und eine variantenabhängige Auswahl bekommen; ein `versionNameSuffix` wie `-oneui` kann den Versionsvergleich stören.
- **Aufwand** (Schätzung aus den Befunden, keine Messung): Stufe 1 „One-UI-Farbgefühl“ = statisches helles/dunkles `ColorScheme` mit korrekten `on*`-Rollen, `Shapes` mit größeren Radien, `Typography` mit passenden Gewichten – gering, ca. 1–3 Entwicklertage; Stufe 2 „One-UI-nahe Komponenten“ = eigene Wrapper für Cards, Buttons, List-Items, Bars, Dialoge – mittel, 1–3 Wochen; Stufe 3 „echter Klon“ = proprietäre Schrift, Motion, Icons – hoch und dauerhaft pflegeintensiv. Da unsere Screens bereits konsequent `MaterialTheme.colorScheme.*` nutzen, ist Stufe 1 besonders günstig.

## Conclusion

Für „PC Steuerung“ ist die **eine APK mit Laufzeit-Umschalter** die bessere Wahl: ein Build, ein `app-release.apk`, ein Updater, gemeinsame Profile; die Palette „Material You“ vs. „One UI“ wird nur ein zweiter Zweig in `AppTheme`. Zwei getrennte APKs lohnen sich erst, wenn die One-UI-Fassung ein eigenes Produkt mit eigenem Namen/Icon und getrenntem Datenbestand sein soll – dann zuerst die Theme-Abstraktion bauen und die Flavors daraufsetzen. Die beiden GitHub-Repos dienen dabei als **Wertvorlage** (Farben, Radien, Dimens), nicht als Abhängigkeit; Samsung-Schrift und -Icons bleiben draußen.

Offen und nicht verifiziert: ein Build-/Laufzeittest der View-Repos neben Compose BOM 2025.09.00; der Zugriff auf die GitHub-Packages-Artefakte von tribalfs (401 anonym); die aktuellen Exaktwerte der `sesl_*`-Farben; eine belastbare Samsung-Primärquelle zur Namens- und Font-Nutzung.
