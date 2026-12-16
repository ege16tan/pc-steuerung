# APK-Varianten: Zwei Looks (Material You / One UI) ueber Gradle-Produktvarianten

*Stand der Recherche: 15.12.2026. Quellen sind offizielle Android-/AGP-Dokumentation, sofern nicht anders markiert. Projektkontext: `Android App/app/build.gradle.kts` (AGP 8.13.2, Kotlin DSL, `applicationId = "com.example.pcsteuerung"`, `versionCode = 31`, `versionName = "0.20.0"`, `buildConfig` derzeit nicht aktiviert, `signingConfigs.release` bereits vorhanden).*

## 1. Wie definiert man in einem Kotlin/Android-Gradle-Projekt (AGP 8.x, Kotlin DSL oder Groovy) productFlavors/flavorDimensions, applicationIdSuffix, versionNameSuffix, eigene App-Namen/Icons/Strings je Variante (resValue, sourceSets) und BuildConfig-Felder?

### Takeaway
Eine einzelne Flavor-Dimension `look` mit den Flavors `standard` (Material You) und `oneui` erzeugt die Varianten `standardDebug`/`standardRelease` und `oneuiDebug`/`oneuiRelease`. Der App-Name und das Icon werden ueber den Flavor-Quellsatz (`src/<flavor>/res/...`) ueberschrieben, zusaetzliche Strings und BuildConfig-Konstanten kommen aus `resValue(...)` bzw. `buildConfigField(...)` (dafuer in AGP 8+ `buildFeatures.buildConfig = true` setzen).

### Cited findings
- Flavors unterstuetzen dieselben Eigenschaften wie `defaultConfig`; jede Flavor gehoert zu einer benannten `flavorDimensions`-Gruppe (bei nur einer Dimension vergibt AGP sie automatisch). Mehrere Dimensionen werden pro Variante kombiniert; innerhalb derselben Dimension werden Flavors nicht kombiniert. — [Configure build variants](https://developer.android.com/build/build-variants)
- Offizielles Kotlin-DSL-Beispiel fuer Flavors mit `dimension = "version"`, `applicationIdSuffix = ".demo"`/`.full` und `versionNameSuffix = "-demo"`/`-full`; in Groovy entsprechend `flavorDimensions "version"`, `dimension "version"`, `applicationIdSuffix ".demo"`, `versionNameSuffix "-demo"`. Varianten heissen `<product-flavor><Build-Type>`, also z. B. `demoDebug`, `demoRelease`. — [Configure build variants](https://developer.android.com/build/build-variants)
- `buildConfigField()` fuegt der generierten `BuildConfig`-Klasse eigene Felder hinzu, `resValue()` eigene App-Ressourcenwerte; das offizielle Beispiel nutzt beide in `buildTypes` und empfiehlt statische Werte fuer inkrementelle Builds. Fuer flavorspezifische Werte gehoeren sie in den jeweiligen Flavor-Block (im selben Dokument gezeigt). — [Gradle tips and recipes](https://developer.android.com/build/gradle-tips)
- AGP 8.0 hat `android.defaults.buildfeatures.buildconfig` von `true` auf `false` gedreht: `BuildConfig` wird ohne `buildFeatures { buildConfig = true }` nicht mehr erzeugt. — [AGP 8.0.0 release notes](https://developer.android.com/build/releases/agp-8-0-0-release-notes)
- `namespace` ist der Paketname fuer generierte `R`- und `BuildConfig`-Klassen; `applicationId` identifiziert die App auf Geraet und Store. Der Name `applicationIdSuffix` erlaubt eigene IDs fuer Varianten, ohne Quellcode oder `R`-Paket zu aendern; der Build kopiert die finale `applicationId` ans Ende der Manifest-`package`-Angabe. — [Configure the app module](https://developer.android.com/build/configure-app-module)
- Quellsaetze haben eine feste Prioritaet: Variante (`src/demoDebug/`) > Build-Typ (`src/debug/`) > Flavor (`src/demo/`) > `main` (`src/main/`). Flavor-Quellsaetze koennen laut Doku genutzt werden, um das Branding der App je Kunde/Flavor zu aendern. — [Configure build variants – Create source sets](https://developer.android.com/build/build-variants)
- Manifest-Platzhalter `${applicationId}` werden beim Build durch die tatsaechliche Application ID ersetzt; die offizielle Doku zeigt Flavors mit `applicationIdSuffix` zusammen mit solchen Platzhaltern. — [Manage manifest files](https://developer.android.com/build/manage-manifests)
- App-Label und Icon sind Manifest-Attribute der `<application>`: `android:label="@string/app_name"`, `android:icon="@mipmap/ic_launcher"`; das MAIN/LAUNCHER-Intent-Filter-Beispiel zeigt den Launcher-Einstieg. — [Intents and intent filters](https://developer.android.com/guide/components/intents-filters)

### Inferences
- Vorschlag Kotlin DSL (AGP 8.x, an das Projekt angelehnt; nicht gebaut/getestet, reine Recherche):
```kotlin
android {
    namespace = "com.example.pcsteuerung"
    defaultConfig {
        applicationId = "com.example.pcsteuerung"
        versionCode = 31
        versionName = "0.20.0"
    }

    flavorDimensions += "look"
    productFlavors {
        create("standard") {
            dimension = "look"
            // Bewusst KEIN applicationIdSuffix: bestehende Releases bleiben updatefaehig.
            buildConfigField("String", "LOOK", "\"MATERIAL_YOU\"")
            // versionNameSuffix nur setzen, wenn der In-App-Updater damit umgehen kann (siehe Q2).
        }
        create("oneui") {
            dimension = "look"
            applicationIdSuffix = ".oneui"          // -> com.example.pcsteuerung.oneui
            versionNameSuffix = "-oneui"
            buildConfigField("String", "LOOK", "\"ONE_UI\"")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true   // in AGP 8.x noetig, sobald buildConfigField genutzt wird
    }
}
```
- Groovy-Entsprechung: `flavorDimensions "look"`; `productFlavors { standard { dimension "look"; buildConfigField "String", "LOOK", "\"MATERIAL_YOU\"" }; oneui { dimension "look"; applicationIdSuffix ".oneui"; versionNameSuffix "-oneui"; buildConfigField "String", "LOOK", "\"ONE_UI\"" } }`; `buildFeatures { buildConfig true }`.
- App-Name: In `main` steht bereits `app_name = "PC Steuerung"` in `res/values/strings.xml`. Sauberster Weg fuer die One-UI-Variante ist eine Flavor-Ressource `app/src/oneui/res/values/strings.xml` mit `<string name="app_name">PC Steuerung One UI</string>`; der Flavor-Quellsatz hat hoehere Prioritaet als `main` und ueberschreibt den Wert. Kein `resValue("string", "app_name", ...)` zusaetzlich zu einer gleichnamigen `main`-Definition verwenden (Duplicate-Resource-Gefahr; als praktische Einschaetzung, nicht als Doku-Zitat). Alternative: `app_name` aus `main` entfernen und in beiden Flavors per `resValue("string", "app_name", "…")` bzw. per Flavor-`strings.xml` definieren.
- Icons: Adaptive-Icon-XML und/oder `mipmap-*`-PNGs je Flavor unter `app/src/oneui/res/...` ablegen (gleiche Ressourcennamen wie in `main`); der Flavor-Quellsatz ueberschreibt sie. Fuer den Standard-Look bleibt `main` unveraendert. Die App nutzt bereits `@mipmap/ic_launcher` als Icon-Namen.
- Weitere Texte je Variante koennen entweder ueber eigene Flavor-`strings.xml` oder ueber neue, nur per `resValue` erzeugte String-Ressourcen (z. B. `resValue("string", "theme_variant_label", "One UI")`) kommen. `resValue` immer nur fuer Ressourcen nutzen, die nicht zugleich in `main` oder einem anderen Quellsatz definiert sind.
- `BuildConfig` liegt im Namespace-Paket `com.example.pcsteuerung`, unabhaengig vom `applicationIdSuffix`; `BuildConfig.LOOK` ist damit in beiden Varianten unter demselben Import verfuegbar.
- Projektbezug: Das Manifest nutzt bereits `${applicationId}.fileprovider` und `${applicationId}.shizuku` als Authorities; mit `applicationIdSuffix = ".oneui"` werden diese automatisch variantenspezifisch, ohne Manifest-Aenderung.

### Gaps
- Kein offizielles Beispiel gefunden, das exakt eine visuelle Flavor (gleicher Code, nur Theme-Ressourcen) durchdekliniert; die Kombination oben ist aus den offiziellen Einzelbausteinen abgeleitet und wurde nicht in Gradle ausgefuehrt.
- Nicht geprueft, ob R8/Resource-Shrinking in der One-UI-Variante ungenutzte Ressourcen des jeweils anderen Looks zuverlaessig entfernt (siehe Q3).

## 2. Wie bekommt man fuer jede Variante einen eigenen Release-Build/APK-Namen (assembleRelease, variant.outputs, Signierung mit demselben Keystore)? Welche Auswirkungen hat applicationIdSuffix auf Installation (beide gleichzeitig installierbar), Updatefaehigkeit, SharedPreferences/Keystore-Daten, Deep Links/Intents?

### Takeaway
`gradlew assembleRelease` baut alle Release-Varianten; gezielt geht es mit `assembleStandardRelease` bzw. `assembleOneUIRelease`. Die Signierung wird einmal am Build-Typ `release` gesetzt und gilt damit fuer beide Flavors mit demselben Keystore. Nur die Variante mit geaenderter `applicationId` ist eine separate App: Beide koennen parallel installiert werden, teilen aber keine Daten und muessen getrennt aktualisiert werden.

### Cited findings
- Task-Namen sind die Camel-Case-Variante des Variantennamens: Aus `assembleDebug` wird bei Flavor `demo` z. B. `assembleDemoDebug`; `gradlew tasks` listet alle Build-/Install-Tasks. — [Build your app from the command line](https://developer.android.com/build/building-cmdline)
- Gradle signiert Release-APK/AAB nur, wenn explizit eine Signing-Konfiguration gesetzt ist. Offizielles Muster: `signingConfigs { create("release") { storeFile = file(...); storePassword = ...; keyAlias = ...; keyPassword = ... } }` und `buildTypes { getByName("release") { signingConfig = signingConfigs.getByName("release") } }`. — [Configure build variants – Configure signing settings](https://developer.android.com/build/build-variants); [Gradle tips and recipes](https://developer.android.com/build/gradle-tips)
- Passwoerter gehoeren nicht im Klartext in die Build-Datei; die offizielle Empfehlung ist, Signierdaten aus Umgebungsvariablen oder einer lokalen, nicht eingecheckten `keystore.properties` zu laden. — [Gradle tips and recipes – Remove private signing information](https://developer.android.com/build/gradle-tips); [Sign your app](https://developer.android.com/studio/publish/app-signing)
- Update-Regel des Systems: Beim Installieren einer Aktualisierung vergleicht Android die Zertifikate der neuen mit der bestehenden Version; nur bei gleichem Zertifikat wird aktualisiert. Bei anderem Zertifikat muss eine andere `applicationId` vergeben werden, was einer Neuinstallation als separate App entspricht. Der Signierschluessel soll waehrend der gesamten Lebensdauer der App gleich bleiben. — [Sign your app – Signing considerations](https://developer.android.com/studio/publish/app-signing)
- Zwei Apps mit derselben `applicationId` koennen nicht parallel existieren; `applicationIdSuffix` wird offiziell genau dafuer beschrieben, Debug- und Release-Build gleichzeitig auf einem Geraet zu haben. Die Build-Typ-Konfiguration wird nach der Flavor-Konfiguration angewandt (Beispiel `com.example.myapp.free.debug`). — [Configure build variants – Change the application ID](https://developer.android.com/build/build-variants)
- Jede App hat eigene app-spezifische Verzeichnisse im internen Speicher; andere Apps koennen nicht darauf zugreifen. Beim Deinstallieren werden die app-spezifischen Dateien entfernt. — [Access app-specific files](https://developer.android.com/training/data-storage/app-specific)
- `SharedPreferences`-Dateien werden vom Framework verwaltet und im privaten Modus (`Context.MODE_PRIVATE`) nur fuer die eigene App zugaenglich abgelegt. — [Save simple data with SharedPreferences](https://developer.android.com/training/basics/data-storage/shared-preferences)
- Android Keystore: Schluessel sind an die App gebunden; Apps legen autorisierte Verwendungen fest, die ausserhalb des App-Prozesses durchgesetzt werden. Andere Apps erhalten nur ueber eine ausdrueckliche Freigabe Zugriff auf einen Schluessel (`KeyStoreManager.grantKeyAccess` „Grants access to the key owned by the calling app … to another app … with the provided uid“). — [Android Keystore system](https://developer.android.com/privacy-and-security/keystore); [KeyStoreManager](https://developer.android.com/reference/android/security/keystore/KeyStoreManager)
- Implizite Intents: Passt ein Intent auf mehrere deklarierte Intent-Filter, zeigt das System einen Auswahldialog, in dem der Nutzer die App waehlt; explizite Intents richten sich dagegen an eine konkrete Komponente (Paket/Klasse). — [Intents and intent filters](https://developer.android.com/guide/components/intents-filters)
- App Links (`android:autoVerify="true"`, https) werden ueber Digital Asset Links geprueft. In `assetlinks.json` steht `package_name` = die im `build.gradle` deklarierte Application ID der App und `sha256_cert_fingerprints` = Fingerabdruecke des Signaturzertifikats. Eine Website kann in derselben `assetlinks.json` Verknuepfungen mit mehreren Apps erklaeren. — [Configure website associations](https://developer.android.com/training/app-links/configure-assetlinks); [Verify Android App Links](https://developer.android.com/training/app-links/verify-android-applinks)
- Umbenennen der APK in AGP 8.x (alte DSL, offizielles Rezept): innerhalb von `android { applicationVariants.all { outputs.all { val output = this as com.android.build.gradle.api.ApkVariantOutput; … output.outputFileName = "my-cool-new-name.apk" } } }`. — [Android skills: AGP 9 upgrade – Gradle recipes (Rohdatei)](https://raw.githubusercontent.com/android/skills/main/build-system/agp/agp-9-upgrade/references/recipes.md)
- Ab AGP 9 mit neuer DSL ist `applicationVariants` nicht mehr verfuegbar; die offizielle Migration empfiehlt, auf Artefakterzeugung ueber `androidComponents.onVariants` zu reagieren; das vollstaendige Beispiel liegt im `listenToArtifacts`-Rezept des Repositories `android/gradle-recipes`. — [Android skills: AGP 9 upgrade – Gradle recipes (Rohdatei)](https://raw.githubusercontent.com/android/skills/main/build-system/agp/agp-9-upgrade/references/recipes.md); [android/gradle-recipes – listenToArtifacts (agp-9.0)](https://github.com/android/gradle-recipes/tree/agp-9.0/listenToArtifacts)
- Sekundaerquelle (Blog, nicht offiziell): Dort wird als AGP-9-Migration `androidComponents { onVariants { variant -> variant.outputs.forEach { output -> output.outputFileName.set(newName) } } }` gezeigt. — [The Wellspring: AGP 9.0 Modify APK Packaging Name](https://www.devillusion.asia/en/blog/c141c0c0bd20435e89ae29c5eaa55c8e)
- Aktueller AGP-Stand laut offizieller Uebersichtsseite (abgerufen 15.12.2026): **AGP 9.4.0 (September 2026)**, benoetigt mindestens Gradle 9.6.0, SDK Build Tools 36.0.0, JDK 17, unterstuetzt max. API-Level 37. AGP 9.3 verlangt mindestens Gradle 9.5.0. Eine separate Seite fuer AGP 9.5 existiert bereits (dort u. a. Fixes bis 9.5.3 genannt). Das Projekt ist mit AGP 8.13.2 gepinnt. — [Android Gradle plugin release notes (Uebersicht)](https://developer.android.com/build/releases/gradle-plugin); [AGP 9.4.0 release notes](https://developer.android.com/build/releases/agp-9-4-0-release-notes); [AGP 9.3.0 release notes](https://developer.android.com/build/releases/agp-9-3-0-release-notes); [AGP 9.5.0 release notes](https://developer.android.com/build/releases/agp-9-5-0-release-notes)

### Inferences
- **Release bauen:** `gradlew.bat assembleRelease` erzeugt beide Release-APKs; fuer getrennte CI-Schritte `gradlew.bat assembleStandardRelease` und `gradlew.bat assembleOneUIRelease`. Die Signierung im bestehenden `buildTypes.release` (`signingConfig = signingConfigs.getByName("release")`) gilt automatisch fuer beide Flavors, solange kein Flavor eine eigene `signingConfig` ueberschreibt. Derselbe Keystore fuer beide Varianten ist moeglich und sinnvoll (gleicher SHA-256-Fingerabdruck fuer App Links, weniger Verwaltung); die Keystore-Datei und `keystore.properties` bleiben lokal/geheim und werden nie committet.
- **APK-Namen (AGP 8.x, Kotlin DSL, an das offizielle alte Rezept angelehnt; nicht ausgefuehrt):**
```kotlin
import com.android.build.gradle.api.ApkVariantOutput

android {
    applicationVariants.all {
        outputs.all {
            val output = this as ApkVariantOutput
            if (buildType.name == "release") {
                output.outputFileName = "PC-Steuerung-${flavorName}-${versionName}.apk"
            }
        }
    }
}
```
  Ergebnis: `PC-Steuerung-standard-0.20.0.apk` und `PC-Steuerung-oneui-0.20.0-oneui.apk` (bzw. ohne `versionNameSuffix` ohne den Zusatz). Der AGP-interne Klassencast kann je nach AGP-Version variieren (`BaseVariantOutputImpl`/`ApkVariantOutputImpl`); das offizielle Rezept nutzt `com.android.build.gradle.api.ApkVariantOutput`.
- **AGP-9-Hinweis:** Der Name `outputFileName` ist eine bequeme, aber interne/legacy API. Vor einem Upgrade auf AGP 9.4+ muss die Umbenennung auf das Artefakt-Rezept (`listenToArtifacts`) umgestellt oder der Dateiname beim Upload vergeben werden. Der Blog-Snippet mit `output.outputFileName.set(...)` ist nicht gegen AGP 9.4 verifiziert.
- **GitHub-Release statt Gradle-Output:** Der lokale `outputFileName` aendert nur den Gradle-Output; der Asset-Name im GitHub-Release wird beim Upload frei gewaehlt. Fuer den vorhandenen In-App-Updater (`AppUpdater.kt`: `APK_ASSET = "app-release.apk"`, Download ueber GitHub-API, Installation via `${context.packageName}.fileprovider`) gilt: Die Standard-Variante kann weiterhin als `app-release.apk` hochgeladen werden. Die One-UI-Variante braucht einen eigenen Asset-Namen (z. B. `app-oneui-release.apk`) und der Updater muss wissen, welches Asset zu seiner Variante gehoert (z. B. ueber `BuildConfig.LOOK`). Sonst laedt die One-UI-App die Standard-APK herunter und der Paket-Installer aktualisiert die *andere* App statt der eigenen. Zusaetzlich muss der Updater weiter die eigene `applicationId` installieren; ein Downgrade-Schutz ueber `versionCode` bleibt je App getrennt.
- **Installation/Update:** `standard` behaelt `com.example.pcsteuerung` und ist bei gleichem Keystore updatefaehig ueber bestehende Installationen. `oneui` (`com.example.pcsteuerung.oneui`) ist eine neue, separate App: Sie installiert parallel, bekommt ein eigenes Launcher-Icon, eigene Benachrichtigungsberechtigung, eigene App-Daten und wird nur durch APKs mit derselben ID `.oneui` aktualisiert. Ein Update der Standard-App aktualisiert die One-UI-App nicht mit und umgekehrt. Ein Wechsel des Looks per Neuinstallation der jeweils anderen Variante ist kein Update, sondern eine Zweitinstallation; die Standard-App bleibt dabei samt Daten bestehen, solange sie nicht deinstalliert wird.
- **Daten:** SharedPreferences, Dateien, Datenbanken und der verschluesselte `ProfileStore`/`AutoLogon`-Keystore-Bestand der One-UI-Variante sind getrennt von der Standard-Variante. Die One-UI-Variante startet leer (Ersteinrichtung/Profile neu noetig); vorhandene PC-Profile und Zugangsdaten wandern nicht automatisch mit. Ein gemeinsamer Backup-Restore ueber zwei verschiedene Application IDs ist nicht vorgesehen. Innerhalb derselben Variante bleiben die Daten bei Updates erhalten (gleiche Application ID, gleicher Keystore).
- **`applicationIdSuffix` aendert nicht:** Namespace, `R`-Klasse, Kotlin-Pakete, Code, `BuildConfig`-Paket, den Inhalt der SharedPreferences-Dateien. Es aendert die Identitaet der installierten App, ihre Sandbox, die Standard-FileProvider-/Shizuku-Authorities (weil im Manifest `${applicationId}` verwendet wird) und ggf. Deep-Link-Zuordnungen.
- **Deep Links/Intents:** Eine URL mit Custom-Scheme, deren Intent-Filter in beiden Varianten identisch ist, fuehrt bei installierten beiden Varianten zu einem Auswahldialog (oder einer Standard-App-Wahl) – nicht eindeutig zur One-UI-Variante. Fuer eindeutige Zuordnung entweder den Intent-Filter nur in einer Variante deklarieren (Flavor-Manifest) oder unterschiedliche Schemes/Hosts verwenden. App Links (https, autoVerify) werden nur fuer die Package Names verifiziert, die in `assetlinks.json` des Hosts stehen; sollen beide Varianten denselben Host verifizieren, beide `package_name`-Eintraege (gleicher Zertifikat-Fingerabdruck, da gleicher Keystore) in die Datei aufnehmen. Explizite Intents muessen die jeweilige Application ID/Komponente nennen. Innerhalb der App verwendete explizite Intents (z. B. `package:${context.packageName}` im Updater) bleiben durch den Suffix korrekt.
- **Projekt-Fallstrick `versionNameSuffix`:** Der Updater vergleicht das GitHub-Release-Tag mit `versionName` (`GithubReleases.isNewer(found.tag, versionName)`). Ein Suffix wie `-oneui` oder `-standard` kann diesen Vergleich stoeren, falls er strikt nach Semver parst. Entweder keinen `versionNameSuffix` setzen und die Variante nur ueber App-ID/Icon/Namen unterscheiden oder den Vergleich/BuildConfig-VersionName explizit anpassen und testen.

### Gaps
- Die konkrete Kotlin-DSL-Syntax zum Umbenennen in AGP 8.13.2 und das AGP-9-Artefakt-Rezept wurden nicht kompiliert/getestet; die offizielle `listenToArtifacts`-Logik liegt im Custom-Plugin des Rezepts und wurde nicht extrahiert.
- Es wurde kein offizieller Satz gefunden, der woertlich sagt „unterschiedliche `applicationId` = getrennte Keystore-Namespaces“; die Schlussfolgerung stuetzt sich auf die dokumentierte App-Bindung der Keystore-Schluessel und die app-spezifische Sandbox.
- Verhalten von Android Auto Backup bei zwei Varianten mit demselben Signaturzertifikat wurde nicht im Detail geprueft (nur, dass es sich um getrennte Apps mit getrennten Daten handelt).

## 3. Alternativen zu Flavors: eine APK mit In-App-Theme-Umschalter vs. zwei Flavors – Vor-/Nachteile (Wartung, Testaufwand, Groesse, Nutzererlebnis, Play-Store-Varianten)?

### Takeaway
Zwei Flavors sind die richtige Wahl, wenn „One UI“ ein eigenstaendiges Produkt mit eigenem Namen, Icon und getrenntem Datenbestand sein soll. Fuer dieselbe App mit waehlbarem Look ist eine einzige APK mit Laufzeit-Umschalter fuer ein per GitHub-Release sideloadetes Projekt meist die bessere Wahl: ein Asset, ein Updater, gemeinsame Profile und Daten. In beiden Faellen sollte der Theme-Code hinter einer Abstraktion liegen.

### Cited findings
- Product Flavors sind laut offizieller API-Beschreibung unterschiedliche Versionen eines Projekts, die auf einem Geraet, im Play Store oder in einem Repository nebeneinander existieren koennen; sie koennen sich in Features, Geraeteanforderungen, Ressourcen und Application IDs unterscheiden, waehrend Code und Ressourcen gemeinsam genutzt werden. — [ProductFlavor API-Referenz](https://developer.android.com/reference/tools/gradle-api/current/com/android/build/api/dsl/ProductFlavor)
- Fuer separate Play-Store-Eintraege brauchen Varianten unterschiedliche Application IDs; das alte „Multiple APK support“ mit gleicher Application ID ist laut Doku nur fuer Legacy-Apps (vor August 2021) und unterschiedliche Geraetekonfigurationen mit unterschiedlichen `versionCode`-Werten gedacht. AABs nutzen standardmaessig eine Application ID und einen Version Code. — [Configure build variants – Change the application ID](https://developer.android.com/build/build-variants); [Multiple APK support](https://developer.android.com/google/play/publishing/multiple-apks)
- Quellsaetze: `main` enthaelt alles Gemeinsame; Flavor-Quellsaetze enthalten Dateien, die nur mit der jeweiligen Konfiguration kompiliert/gepackt werden. — [Configure build variants – Create source sets](https://developer.android.com/build/build-variants)
- Dynamic Color ist Kernteil von Material You: Ein Algorithmus leitet Farben aus dem Wallpaper des Nutzers ab; verfuegbar ab Android 12, mit `dynamicLightColorScheme()`/`dynamicDarkColorScheme()` in Compose und Fallback auf ein eigenes Farbschema. — [Material Design 3 in Compose – Dynamic color schemes](https://developer.android.com/develop/ui/compose/designsystems/material3)
- `MaterialTheme(colorScheme = …, typography = …, shapes = …)` nimmt die Theme-Subsysteme zur Laufzeit entgegen; Komponenten lesen sie ueber `MaterialTheme.colorScheme` usw. — [Material Design 3 in Compose – Material theming](https://developer.android.com/develop/ui/compose/designsystems/material3)

### Inferences
- **Zwei Flavors – Vorteile:** Kompilierzeitliche Trennung; jede APK enthaelt nur die Ressourcen und ggf. das Theme-Initialisierungs-Setup ihres Looks (sofern die Flavors keine Code-Abhaengigkeiten des jeweils anderen enthalten). Kein Laufzeit-Umschalter, keine Persistenz der Theme-Wahl, keine Gefahr, dass ein Nutzer versehentlich im falschen Look landet. Eigenes Label, eigenes Icon, eigene Application ID (One UI als separate App mit eigenem Updater-Asset) sind moeglich. Der Standard-Flavor bleibt fuer Bestandsnutzer ein normales Update.
- **Zwei Flavors – Nachteile:** Zwei Artefakte bauen, signieren, hochladen, dokumentieren und teste(n); der In-App-Updater wird variantenabhaengig komplexer. Wer den Look wechseln will, muss die andere App installieren und einrichten (getrennte SharedPreferences/Keystore-Daten). Zwei Icons in der App-Schublade koennen verwirren. Der Code muss dennoch sauber getrennt sein; Flavors allein verhindern hartcodierte Farben nicht. Getrennte Anwendungsfaelle wie PC-Profile, Warnungs-Historie und Auto-Login-Daten muessen bei Bedarf doppelt gepflegt werden.
- **Eine APK mit Umschalter – Vorteile:** Ein Build, ein Asset `app-release.apk`, ein Updater, eine App-ID, alle Profile/Keystore-Daten und Einstellungen bleiben beim Umschalten erhalten. Nutzer koennen Material You und One UI direkt vergleichen und wechseln, ohne Datenverlust oder Zweit-Installation. Geringere Release-/CI-Komplexitaet, keine Application-ID-/Deep-Link-/Backup-Fragen. Play-Store-Sicht: ein Listing, ein AAB; die Theme-Wahl ist normales App-Feature.
- **Eine APK mit Umschalter – Nachteile:** Code und Ressourcen beider Looks sind in jeder APK enthalten (Groesse steigt; R8/Resource-Shrinking kann nur entfernen, was keiner Variante zugeordnet werden kann, der Umschalter referenziert aber beide). Testmatrix: jeder Screen/jeder Zustand muss in beiden Looks geprueft werden; ein Umschalter erhoeht die Zahl der UI-Kombinationen. Theme-Wahl braucht einen Default (z. B. Material You, adaptiv zum System) und Persistenz (SharedPreferences/DataStore); ein Wechsel zur Laufzeit muss Activity/Compose-Neuzusammensetzung sauber ausloesen. Ein In-App-Look „One UI“ ist nur eine Nachbildung des Looks innerhalb der eigenen App und aendert nichts an der echten Samsung-System-UI.
- **Empfehlung fuer dieses Projekt (Sideload, gleiche Funktionen, gleiche PC-Profile):** Ein APK mit `AppThemeStyle`-Enum und Umschalter ist die nutzerfreundlichere Variante; der bestehende `AppUpdater` bleibt unveraendert. Zwei Flavors lohnen sich, wenn die One-UI-Fassung bewusst als separates Produkt (eigener Name/Icon, ggf. eigene App-ID `.oneui`, eigenes Release-Asset) auftreten soll. Ein Hybrid ist sinnvoll, wenn man beides vorbereiten will: Theme-Abstraktion mit `BuildConfig.DEFAULT_LOOK` als Default je Flavor, aber ohne Anspruch, dass Daten zwischen Flavors wandern.
- **Play-Store-Varianten (nur zur Einordnung, keine Pflicht):** Soll nur der Look unterschiedlich sein, ist ein AAB mit In-App-Umschalter die einfachste Store-Variante. Zwei separate Store-Eintraege brauchen unterschiedliche Application IDs; für ein und denselben Eintrag waeren zwei Look-APKs mit derselben ID nur ueber die Legacy-Multiple-APK-Schiene und nicht als unterschiedliche Produkte gedacht. Sideload ueber GitHub ist von diesen Regeln nicht betroffen.

### Gaps
- Die Vor-/Nachteilsliste ist eine Architekturabzug/Ingenieur-Einschaetzung auf Basis der zitierten Doku; es gibt keine offizielle Android-Quelle, die „Flavors vs. In-App-Theme-Switch“ direkt vergleicht.
- Groesse des Zuwachses bei einer APK mit beiden Looks wurde nicht gemessen; haengt von Umfang der Compose-Screens, Ressourcen und Shrinking ab.
- Keine Untersuchung zu Play-AAB-Varianten/App-Bundles als Alternative zu Flavors, da laut Aufgabe Sideload gilt und keine Play-Pflicht besteht.

## 4. Wie haelt man den Theme-Code sauber getrennt (z. B. Theme-Enum + austauschbare ColorScheme/Typography/Shapes, BuildConfig-Variante als Default)? Beispiele/Quellen.

### Takeaway
Ein eigenes `AppThemeStyle`-Enum (MATERIAL_YOU, ONE_UI) plus eine zentrale `AppTheme`-Composable, die pro Stil ein vollstaendiges Set aus `ColorScheme`, `Typography` und `Shapes` (und ggf. eigene Zusatz-Tokens) auswaehlt und via `MaterialTheme` bereitstellt, trennt die Looks sauber. Die Screens verwenden ausschliesslich `MaterialTheme.colorScheme`/`typography`/`shapes`; der Default kommt aus `BuildConfig.LOOK`, die Laufzeitwahl (falls Einzel-APK) bleibt ein hoher Zustand.

### Cited findings
- M3 in Compose: Ein Theme besteht aus Color Scheme, Typography und Shapes; `MaterialTheme(colorScheme = …, typography = …, shapes = …)` stellt sie bereit. Das Material Theme Builder Tool erzeugt Compose-Code (`Color.kt` mit Rollen fuer Light/Dark, `Theme.kt` mit `lightColorScheme`/`darkColorScheme` und einer `…Theme`-Funktion). Fuer Hell/Dunkel wird `isSystemInDarkTheme()` genutzt; Dynamic Color ab Android 12 ueber `dynamicLightColorScheme(LocalContext.current)`/`dynamicDarkColorScheme(LocalContext.current)`, sonst Fallback auf eigene Schemata. — [Material Design 3 in Compose](https://developer.android.com/develop/ui/compose/designsystems/material3)
- Aufbau eines Compose-Themes: Theme-Systemklassen (z. B. `ColorScheme`, `Typography`, `Shapes`) werden als `CompositionLocal`s bereitgestellt; die Theme-Funktion erzeugt die Werte und stellt sie per `CompositionLocalProvider` bereit; ein gleichnamiges Theme-Objekt bietet bequeme Properties (`Theme.colorSystem…`). — [Anatomy of a theme in Compose](https://developer.android.com/develop/ui/compose/designsystems/anatomy)
- Custom Design Systems: Material-Theming kann ueber Extension-Properties erweitert werden (z. B. `val ColorScheme.snackbarAction` oder `val Shapes.card`) oder ueber ein eigenes `ExtendedTheme`, das zusaetzliche Farben als eigenes `CompositionLocal` bereitstellt und `MaterialTheme` umschliesst. Fuer eigene Subsysteme koennen `ColorScheme`, `Typography` oder `Shapes` durch eigene Datentypen/CompositionLocals ersetzt werden. — [Custom design systems in Compose](https://developer.android.com/develop/ui/compose/designsystems/custom)
- Die Compose-Material3-Doku zeigt `Shapes` als eigenen Konfigurationspunkt und das Ueberschreiben von `Typography` (einzelne `TextStyle`s wie `titleLarge`, `bodyLarge`, `labelLarge` mit Groesse, Gewicht, Zeichenabstand, FontFamily). Material Theme Builder exportiert Theme-Code. — [Material Design 3 in Compose](https://developer.android.com/develop/ui/compose/designsystems/material3)

### Inferences
- Vorgeschlagenes Modell (eigener Entwurf, aus den Doku-Bausteinen abgeleitet; nicht im Projekt implementiert):
```kotlin
enum class AppThemeStyle(val key: String) {
    MATERIAL_YOU("MATERIAL_YOU"),
    ONE_UI("ONE_UI");

    companion object {
        fun fromBuildConfig(): AppThemeStyle =
            entries.firstOrNull { it.key == BuildConfig.LOOK } ?: MATERIAL_YOU
    }
}

@Immutable
data class AppThemeTokens(
    val tileCorner: Shape,
    val cardElevation: Dp,
    // weitere nicht-Material-Tokens (z. B. Fortschrittsring, Kartenanordnung)
)
```
- Zentrale Theme-Funktion (Beispiel-Struktur):
```kotlin
@Composable
fun AppTheme(
    style: AppThemeStyle = remember { AppThemeStyle.fromBuildConfig() },
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = style == AppThemeStyle.MATERIAL_YOU,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val colorScheme: ColorScheme = when (style) {
        AppThemeStyle.MATERIAL_YOU ->
            if (dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            } else {
                if (darkTheme) MaterialYouDarkColors else MaterialYouLightColors
            }
        AppThemeStyle.ONE_UI ->
            if (darkTheme) OneUiDarkColors else OneUiLightColors
    }
    val typography = if (style == AppThemeStyle.ONE_UI) OneUiTypography else MaterialYouTypography
    val shapes = if (style == AppThemeStyle.ONE_UI) OneUiShapes else MaterialYouShapes
    val tokens = if (style == AppThemeStyle.ONE_UI) OneUiTokens else MaterialYouTokens

    CompositionLocalProvider(LocalAppTokens provides tokens) {
        MaterialTheme(colorScheme = colorScheme, typography = typography, shapes = shapes, content = content)
    }
}

object AppTheme {
    val tokens: AppThemeTokens @Composable get() = LocalAppTokens.current
}
```
  (Icons/Illustrationen und ggf. eigene Komponenten wie ein spezielles Karten-Layout kommen je Stil aus getrennten Dateien; die Screens kennen nur `AppTheme` und `MaterialTheme`.)
- Dateiorganisation: `ui/theme/AppTheme.kt`, `AppThemeStyle.kt`, `AppThemeTokens.kt`; `ui/theme/materialyou/` mit `MaterialYouColor.kt`/`MaterialYouTheme.kt` (Light/Dark-Schemata, Typography, Shapes, Tokens); `ui/theme/oneui/` mit den entsprechenden Dateien. Farben nur als benannte Rollen in den jeweiligen Theme-Dateien, keine `Color(0xFF…)`-Literale in Screens. Ein Stil entscheidet in `AppTheme`, nicht in einzelnen Composables.
- `BuildConfig`-Default: In jedem Flavor `buildConfigField("String", "LOOK", "\"MATERIAL_YOU\"")` bzw. `"\"ONE_UI\""`; in der Einzel-APK zusaetzlich `AppSettings`-Feld (z. B. `theme_style`) mit Fallback auf `BuildConfig.LOOK`. Damit ist derselbe Code sowohl fuer Flavors (Default fest) als auch fuer eine Einzel-APK mit Umschalter (Default aus BuildConfig, Laufzeitwahl ueberschreibt) nutzbar. Bei reinen Flavors ist der Umschalter nicht noetig; `AppTheme()` ohne Parameter nimmt den BuildConfig-Default.
- Material You: Auf Android 12+ Dynamic Color als Default anbieten und bei aelteren Geraeten/ohne Dynamic Color auf ein eigenes Material-3-Farbschema zurueckfallen. One UI: eigenes, festes Farbschema/Typography/Shapes (grosszuegige Rundungen, eigene Karten-/Kachel-Tokens) als zweites Set; die Systemschrift kann beibehalten werden, um Groesse/Performance ueberschaubar zu halten.
- Testbarkeit: Da `AppTheme(style = …)` den Stil als Parameter nimmt, koennen Compose-UI-Tests/Previews jeden Screen in beiden Stilen und Hell/Dunkel rendern, ohne die App neu zu bauen. `AppThemeStyle.fromBuildConfig()` ist separat unit-testbar. Ein reiner `when`-Ausdruck ueber das Enum stellt sicher, dass beim Hinzufuegen eines Stils der Compiler auf fehlende Faelle hinweist.
- Aufwand: Die Tabellen „Subsysteme“ (Farbe/Typo/Formen) decken nur ab, was Material-Komponenten verwenden. Fuer einen wirklich eigenstaendigen One-UI-Look braucht es zusaetzlich eigene Tokens/Composables (z. B. `AppTheme.tokens.tileCorner`, eigene Kartenkomponenten), die ueber die in `custom design systems` beschriebenen `CompositionLocal`s/Extension-Properties sauber ergaenzt werden koennen.

### Gaps
- Keine offizielle Android-Quelle gefunden, die konkret ein Enum-basiertes Multi-Look-Theme oder eine „One UI“-Nachbildung in Compose beschreibt; das Muster ist aus den offiziellen Theme-/Custom-Design-System-Dokumenten abgeleitet und wurde nicht kompiliert.
- Samsung One UI ist ein proprietaires Designsystem; belastbare oeffentliche Spezifikationen zu exakten Farb-/Shape-/Typo-Werten wurden in dieser Runde nicht recherchiert (Themendesign ist nicht Teil dieses Unterauftrags).
- Nicht geprueft: ob und wie Dynamic-Color-Paletten (Material Color Utilities) fuer den One-UI-Stil wiederverwendet werden koennen; Material Theme Builder als Tool zur Erzeugung der Basispaletten ist dokumentiert, die konkreten One-UI-Werte muessen gestalterisch festgelegt werden.
