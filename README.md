# Rocketry Design

An offline Android app for designing model rockets and predicting their flights. It is based on [OpenRocket](https://github.com/openrocket/openrocket) 24.12.

This is an independent app, **not an official OpenRocket app**. It comes with no warranty. Its results are estimates and do not show that a launch is safe.

## What is here

| Folder | Content |
|---|---|
| `app/src`, `app/figure`, `app/mobile` | The app: engine access, the rocket drawing, and the Android screens and resources |
| `app/portable` | Replacements that let the engine run on Android, PC checks, and R8 rules |
| `app/l10n`, `app/licenses`, `app/art` | Translations, license texts shown in the app, and the icon renderer |
| `engine/core` | The OpenRocket core source (with ROCKETRY's changes) used in the app, its data files, and the raw data in `resources-src` |
| `engine/swing` | The OpenRocket classes that draw rockets. The build adapts them for Android (`app/Port-Figure.ps1`). |

The build also makes small changes to a few engine classes, such as replacing desktop-only geometry. These changes are written out in `app/Verify-Portable.ps1`.

## Building

You need Windows, PowerShell 7 and JDK 17. The commands below start in this folder.

**1. Android SDK.** Put these parts of the Android SDK into `app/sdk`:

- `android-36/android.jar`: from SDK Platform 36 (the app is compiled against it)
- `android-15/`: the content of SDK Build-Tools 35 (`aapt2.exe`, `zipalign.exe`, `lib/d8.jar`, `lib/apksigner.jar`, ...)

**2. Libraries.** Put the JAR files of core's dependencies, **including the dependencies' own dependencies**, into a folder named `libraries`. The direct ones are listed in `engine/core/build.gradle`, and the shared one (`jakarta.xml.bind-api` 4.0.2) is in OpenRocket's main `build.gradle`. All of them are on Maven Central, except `script-api-1.0.jar`. That one is in OpenRocket's own repository, but JDK 17 already has the classes it provides, so it is not needed.

Most of them are only needed to compile. Of all the libraries, only [JTS](https://github.com/locationtech/jts/tree/1.19.0) 1.19.0 and [SLF4J](https://github.com/qos-ch/slf4j/tree/v_2.0.12) 2.0.12 remain in the app; they are not modified. (exp4j is part of OpenRocket's core source.)

**3. Engine, then app:**

```powershell
$jdk = 'C:\path\to\jdk-17'
./app/Build-Engine.ps1 -Core ./engine/core -Libraries ./libraries -Jdk $jdk -Output ./build/engine.jar
./app/Build-SmokeApk.ps1 -Mobile -BuiltEngine -EngineJar ./build/engine.jar -Jdk $jdk -Core ./engine/core/src/main/java/info/openrocket/core -Swing ./engine/swing/src/main/java/info/openrocket/swing
```

This runs the engine's self-test and the translation checks on the PC, then makes `app/portable-build/rocketry-v1-local.apk`. The APK needs Android 14 or later and is signed with a temporary key. To keep updating an installed app, add `-KeyStore path/to/your-key.p12`. The key is created the first time, with its password in a `.pass` file next to it. Never publish either file.

This local build contains a self-test that **any app on the device can start and that replaces the open design**, so do not distribute it.

**4. Bundle for an app store (optional).** Run this after step 3:

```powershell
./app/Build-Release.ps1 -EngineJar ./build/engine.jar -Jdk $jdk -AppId your.own.app.id
```

This removes the self-test and makes an Android App Bundle, signed with an upload key that is created the first time. It also needs [bundletool](https://github.com/google/bundletool) 1.18.1 and its libraries, as stored in a Gradle cache (`-GradleCache`). Choose your own app ID: `com.rocketryindustry.design` is ROCKETRY's.

To change the icon, see `app/art/README.md`.

## Licenses

- The app and OpenRocket: **GNU GPL, version 3 or later**, with OpenRocket's additional permission (`LICENSE.TXT`). OpenRocket is copyright © Sampo Niskanen and contributors. Files that name another license keep it.
- JTS, SLF4J and exp4j: `app/licenses/THIRD_PARTY.TXT`.
- The GPL does not give permission to use trademarks. The ROCKETRY name, logo and symbol belong to their owner. Instagram, YouTube and NAVER are trademarks of their owners. If you publish a changed version, use your own name, icon, logo and contact details.

[Privacy Policy](PRIVACY.md) · [Terms](TERMS.md) · Questions: help@rocketryindustry.com
