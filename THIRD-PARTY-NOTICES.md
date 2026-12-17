# Third-Party Notices

Myusiq is free and open-source software licensed under the **MIT License**. See [`LICENSE`](LICENSE).

This file lists the third-party components used by the Android phone app, the Wear OS app and the shared module, plus the fonts and native libraries bundled with them. It was verified on **17 December 2026** against:

- `gradle/libs.versions.toml`, `app/build.gradle.kts`, `shared/build.gradle.kts` and `wear/build.gradle.kts`
- the published Maven POMs for the declared versions
- the files inside the v1.9.1 APK (`lib/`, `assets/`, `META-INF/` and `res/font/`)
- the upstream license files and project pages linked below

Versions listed are the versions declared in the Gradle files unless a row says "resolved". Gradle can select a newer version when two dependencies ask for different versions (for example, `media3-cast:1.11.0` raises `play-services-cast-framework` from the declared `21.3.0` to `22.3.1`, and raises `mediarouter` from `1.7.0` to `1.8.1`).

## Copyleft and special terms — review before distribution

- **Copyleft: Jaudiotagger 3.0.1 is licensed under LGPL-2.1-or-later.** Copyright (C) 2015 Paul Taylor. It is included unmodified in the app's compiled code (it is a Java library compiled into `classes.dex`). The LGPL lets Myusiq use the library, but if you distribute the APK you must meet the LGPL's notice and source/relinking obligations. If you do not want an LGPL component in the distributed APK, replace Jaudiotagger or decide on a compliance approach before shipping. License text: <https://bitbucket.org/ijabz/jaudiotagger/raw/master/license.txt> and <https://www.gnu.org/licenses/old-licenses/lgpl-2.1.html>.
- **Google Play services (Cast framework and Wearable) are not open source.** They are licensed under the Android Software Development Kit License. See <https://developer.android.com/studio/terms.html>.
- **Google Play App Update is not open source.** It is licensed under the Play Core Software Development Kit Terms of Service. See <https://developer.android.com/guide/playcore/license>.
- **No GPL, AGPL, FFmpeg, Lottie, chart library or native audio-codec library** is declared in the Gradle files or present in the inspected APK. The only native libraries are the three AndroidX libraries listed below.

## 1. Direct runtime dependencies

These are the runtime dependencies declared by `app`, `shared` and `wear`. The "Used in" column shows the module that declares each one.

| Component | Version | Used in | Copyright holder | License | License text |
| --- | --- | --- | --- | --- | --- |
| `androidx.activity:activity-ktx` | 1.8.0 | app | The Android Open Source Project | Apache-2.0 | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.activity:activity-compose` | 1.9.3 | wear | The Android Open Source Project | Apache-2.0 | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.appcompat:appcompat` | 1.6.1 | app | The Android Open Source Project | Apache-2.0 | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.constraintlayout:constraintlayout` | 2.1.4 | app | The Android Open Source Project | Apache-2.0 | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.core:core-ktx` | 1.10.1 | app, wear | The Android Open Source Project | Apache-2.0 | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.core:core-splashscreen` | 1.2.0 | app | The Android Open Source Project | Apache-2.0 | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.gridlayout:gridlayout` | 1.1.0 | app | The Android Open Source Project | Apache-2.0 | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.navigation:navigation-fragment-ktx` | 2.10.0 | app | The Android Open Source Project | Apache-2.0 | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.navigation:navigation-ui-ktx` | 2.10.0 | app | The Android Open Source Project | Apache-2.0 | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.datastore:datastore-preferences` | 1.2.1 | app | The Android Open Source Project | Apache-2.0 | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.lifecycle:lifecycle-runtime-ktx` | 2.11.0 | app, wear | The Android Open Source Project | Apache-2.0 | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.media3:media3-exoplayer` | 1.11.0 | app | The Android Open Source Project | Apache-2.0 | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.media3:media3-session` | 1.11.0 | app, wear | The Android Open Source Project | Apache-2.0 | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.media3:media3-cast` | 1.11.0 | app | The Android Open Source Project | Apache-2.0 | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.mediarouter:mediarouter` | 1.7.0 | app | The Android Open Source Project | Apache-2.0 | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.palette:palette-ktx` | 1.0.0 | app, wear | The Android Open Source Project | Apache-2.0 | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.swiperefreshlayout:swiperefreshlayout` | 1.2.0 | app | The Android Open Source Project | Apache-2.0 | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.dynamicanimation:dynamicanimation-ktx` | 1.1.0 | app | The Android Open Source Project | Apache-2.0 | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.room:room-runtime` | 2.8.4 | app, shared | The Android Open Source Project | Apache-2.0 | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.room:room-ktx` | 2.8.4 | app | The Android Open Source Project | Apache-2.0 | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.work:work-runtime-ktx` | 2.9.0 | app | The Android Open Source Project | Apache-2.0 | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.profileinstaller:profileinstaller` | 1.4.1 | app | The Android Open Source Project | Apache-2.0 | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.documentfile:documentfile` | 1.0.1 | app | The Android Open Source Project | Apache-2.0 | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.sqlite:sqlite-bundled` | 2.5.0 | shared | The Android Open Source Project | Apache-2.0 (bundles SQLite 3.46.0, public domain) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0), [SQLite](https://www.sqlite.org/copyright.html) |
| `androidx.wear.compose:compose-foundation` | 1.7.0 | wear | The Android Open Source Project | Apache-2.0 | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.wear.compose:compose-material3` | 1.7.0 | wear | The Android Open Source Project | Apache-2.0 | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.wear.tiles:tiles` | 1.4.1 | wear | The Android Open Source Project | Apache-2.0 | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `androidx.wear.watchface:watchface-complications-data-source` | 1.2.1 | wear | The Android Open Source Project | Apache-2.0 | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `com.google.android.material:material` | 1.14.0 | app | The Android Open Source Project | Apache-2.0 | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `org.jetbrains.kotlinx:kotlinx-coroutines-android` | 1.9.0 | app | JetBrains s.r.o. and contributors | Apache-2.0 | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `com.squareup.okhttp3:okhttp` | 4.12.0 | app | Square, Inc. | Apache-2.0 | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `com.google.code.gson:gson` | 2.10.1 | app | Google Inc. | Apache-2.0 | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `com.github.bumptech.glide:glide` | 5.0.9 | app | Google, Inc. and contributors | BSD-2-Clause for the main library; Apache-2.0 and MIT for bundled parts | [Glide LICENSE](https://github.com/bumptech/glide/blob/master/LICENSE) |
| `net.jthink:jaudiotagger` | 3.0.1 | app | Copyright (C) 2015 Paul Taylor (JThink Ltd) | **LGPL-2.1-or-later** — see warning at top | [upstream license.txt](https://bitbucket.org/ijabz/jaudiotagger/raw/master/license.txt), [LGPL-2.1](https://www.gnu.org/licenses/old-licenses/lgpl-2.1.html) |
| `com.google.android.gms:play-services-cast-framework` | 21.3.0 (resolved 22.3.1) | app | Google LLC | Android Software Development Kit License (proprietary) | [Android SDK License](https://developer.android.com/studio/terms.html) |
| `com.google.android.gms:play-services-wearable` | 20.0.1 | app, wear | Google LLC | Android Software Development Kit License (proprietary) | [Android SDK License](https://developer.android.com/studio/terms.html) |
| `com.google.android.play:app-update` | 2.1.0 | app | Google LLC | Play Core Software Development Kit Terms of Service (proprietary) | [Play Core Terms](https://developer.android.com/guide/playcore/license) |

## 2. Bundled native libraries

The v1.9.1 APK contains these `.so` files for `arm64-v8a`, `armeabi-v7a`, `x86` and `x86_64`. No other native libraries are present.

| Native library | Component and version | Copyright holder | License | License text |
| --- | --- | --- | --- | --- |
| `libsqliteJni.so` (all four ABIs) | `androidx.sqlite:sqlite-bundled-android:2.5.0` / `androidx.sqlite:sqlite-bundled:2.5.0`; bundled SQLite 3.46.0 | The Android Open Source Project (wrapper); SQLite authors (engine) | Apache-2.0 (wrapper); SQLite is public domain | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0), [SQLite](https://www.sqlite.org/copyright.html) |
| `libandroidx.graphics.path.so` (all four ABIs) | `androidx.graphics:graphics-path:1.0.1` | The Android Open Source Project | Apache-2.0 | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `libdatastore_shared_counter.so` (all four ABIs) | `androidx.datastore:datastore-core:1.2.1` | The Android Open Source Project | Apache-2.0 | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |

## 3. Bundled fonts

Both fonts are variable fonts. They are bundled in the app; the website uses the self-hosted Space Grotesk WOFF2.

| Font | Where used | Copyright holder | License | License text |
| --- | --- | --- | --- | --- |
| Space Grotesk (variable) | App: `app/src/main/res/font/space_grotesk_variable_font_wght.ttf`; site: `docs/fonts/space-grotesk-latin.woff2` | Copyright 2020 The Space Grotesk Project Authors (Florian Karsten) | SIL Open Font License 1.1 | Local: [`docs/fonts/OFL-SpaceGrotesk.txt`](docs/fonts/OFL-SpaceGrotesk.txt); [Google Fonts](https://github.com/google/fonts/blob/main/ofl/spacegrotesk/OFL.txt) |
| Syne (variable) | App: `app/src/main/res/font/syne_variable_font_wght.ttf` | Copyright 2017 The Syne Project Authors (Bonjour Monde) | SIL Open Font License 1.1 | [Google Fonts](https://github.com/google/fonts/blob/main/ofl/syne/OFL.txt) |

## 4. Significant transitive runtime components

These components are pulled in by the dependencies above and are part of the runtime graph. Versions are the resolved versions from the POM graph.

| Component | Version | Copyright holder | License | License text |
| --- | --- | --- | --- | --- |
| Kotlin standard library (`org.jetbrains.kotlin:kotlin-stdlib`) | 2.2.10 | JetBrains s.r.o. and contributors | Apache-2.0 | [Kotlin license](https://github.com/JetBrains/kotlin/blob/master/license/LICENSE.txt) |
| `kotlinx-coroutines-core` | 1.9.0 | JetBrains s.r.o. and contributors | Apache-2.0 | [Coroutines license](https://github.com/Kotlin/kotlinx.coroutines/blob/master/LICENSE.txt) |
| Okio (`com.squareup.okio:okio`, `okio-jvm`) | 3.9.1 | Square, Inc. | Apache-2.0 | [Okio license](https://github.com/square/okio/blob/master/LICENSE.txt) |
| AndroidX Annotation and Collection (`annotation`, `annotation-experimental`, `collection`, `collection-ktx`) | 1.9.1 / 1.5.0 / 1.5.0 / 1.4.2 | The Android Open Source Project | Apache-2.0 | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| AndroidX Lifecycle (`lifecycle-common`, `lifecycle-runtime`, `lifecycle-viewmodel`, `lifecycle-viewmodel-savedstate`, `lifecycle-process`, `lifecycle-runtime-compose`) | 2.11.0 (runtime-compose 2.10.0) | The Android Open Source Project | Apache-2.0 | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| AndroidX Activity (`activity`, `activity-ktx`, `activity-compose`) | resolved 1.10.0 | The Android Open Source Project | Apache-2.0 | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| AndroidX Room common | 2.8.4 | The Android Open Source Project | Apache-2.0 | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| AndroidX Media3 core (`media3-common`, `media3-container`, `media3-database`, `media3-datasource`, `media3-decoder`, `media3-extractor`) | 1.11.0 | The Android Open Source Project | Apache-2.0 | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| AndroidX DataStore core (`datastore-core`, `datastore-core-okio`, `datastore-preferences-core`, `datastore-preferences-proto`, `datastore-preferences-external-protobuf`) | 1.2.1 | The Android Open Source Project | Apache-2.0 | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| Jetpack Compose runtime, UI, foundation and animation (`androidx.compose.*`) | 1.10.0 | The Android Open Source Project | Apache-2.0 | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| Jetpack Compose Material3 (`androidx.compose.material3:material3`) | 1.4.0 | The Android Open Source Project | Apache-2.0 | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| Google Play services base | 18.7.2 | Google LLC | Android Software Development Kit License (proprietary) | [Android SDK License](https://developer.android.com/studio/terms.html) |
| Google Play services basement | 18.9.0 | Google LLC | Android Software Development Kit License (proprietary) | [Android SDK License](https://developer.android.com/studio/terms.html) |
| Google Play services tasks | 18.3.2 | Google LLC | Android Software Development Kit License (proprietary) | [Android SDK License](https://developer.android.com/studio/terms.html) |
| Google Play services flags | 18.1.0 | Google LLC | Android Software Development Kit License (proprietary) | [Android SDK License](https://developer.android.com/studio/terms.html) |
| Google Play services cast | 22.3.1 | Google LLC | Android Software Development Kit License (proprietary) | [Android SDK License](https://developer.android.com/studio/terms.html) |
| Google Play Core common | 2.0.3 | Google LLC | Play Core Software Development Kit Terms of Service (proprietary) | [Play Core Terms](https://developer.android.com/guide/playcore/license) |
| Guava (`guava` 33.3.1-android, `failureaccess` 1.0.2, `listenablefuture` 9999.0) | 33.3.1-android | Google LLC / The Guava Authors | Apache-2.0 | [Guava license](https://github.com/google/guava/blob/master/LICENSE) |
| Checker Framework `checker-qual` | 3.43.0 | Michael Ernst, Suzanne Millstein and contributors | MIT | [Checker Framework license](https://github.com/typetools/checker-framework/blob/master/LICENSE.txt) |
| JSR-305 `jsr305` | 3.0.2 | JSR-305 authors / FindBugs project | Apache-2.0 | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| Error Prone annotations, J2ObjC annotations, JSpecify and JetBrains annotations (`error_prone_annotations` 2.28.0, `j2objc-annotations` 3.0.0, `jspecify` 1.0.0, `org.jetbrains:annotations` 23.0.0) | 2.28.0 / 3.0.0 / 1.0.0 / 23.0.0 | Google LLC; Kevin Bourrillion and JSpecify authors; JetBrains s.r.o. | Apache-2.0 | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| `javax.inject:javax.inject` | 1 | JSR-330 Expert Group | Apache-2.0 | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| Google Data Transport (`transport-api` 3.0.0; `transport-runtime` 3.1.3; `transport-backend-cct` 3.1.3) | 3.0.0 / 3.1.3 | Google LLC | Apache-2.0 | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| Firebase Encoders (`firebase-encoders` 17.0.0, `firebase-encoders-json` 18.0.0, `firebase-encoders-proto` 16.0.0) | 17.0.0 / 18.0.0 / 16.0.0 | Google LLC | Apache-2.0 | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| Glide helper modules (`gifdecoder`, `disklrucache`, `annotations`) | 5.0.9 | Google, Inc. and contributors | BSD-2-Clause for the main library; Apache-2.0 and MIT for bundled parts | [Glide LICENSE](https://github.com/bumptech/glide/blob/master/LICENSE) |
| AndroidX Wear Tiles and ProtoLayout (`tiles-proto`, `protolayout`, `protolayout-expression`, `protolayout-expression-pipeline`, `protolayout-external-protobuf`, `protolayout-proto`) | 1.4.1 / 1.2.1 | The Android Open Source Project | Apache-2.0 | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| AndroidX Wear Watchface (`watchface-complications`, `watchface-complications-data`) | 1.2.1 | The Android Open Source Project | Apache-2.0 | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| AndroidX Concurrent Futures and Preference (`concurrent-futures`, `preference`) | 1.1.0 | The Android Open Source Project | Apache-2.0 | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| Protocol Buffers (`com.google.protobuf:protobuf-java`) | 3.25.5 | Google LLC | BSD-3-Clause | [Protocol Buffers license](https://github.com/protocolbuffers/protobuf/blob/main/LICENSE) |

The Gradle/POM graph also includes further AndroidX modules that are part of the same families above (for example `androidx.arch.core`, `androidx.customview`, `androidx.drawerlayout`, `androidx.emoji2`, `androidx.exifinterface`, `androidx.fragment`, `androidx.graphics`, `androidx.savedstate`, `androidx.startup`, `androidx.tracing`, `androidx.transition`, `androidx.vectordrawable`, `androidx.versionedparcelable`, `androidx.viewpager`, `androidx.viewpager2` and `androidx.window`). All are licensed under **Apache-2.0** with copyright held by **The Android Open Source Project**, with the license text at <https://www.apache.org/licenses/LICENSE-2.0>.

## Audited and not shipped

These items were checked and are **not** part of the current runtime build:

- **Coil 2.6.0** — removed from `gradle/libs.versions.toml`; not declared by any module and not in the current APK. If used later: Apache-2.0, <https://github.com/coil-kt/coil/blob/main/LICENSE>.
- **jsoup 1.23.2** — removed from the version catalog and not declared on `main`, but still present in the older v1.9.1 APK (`META-INF/jsoup/LICENSE`). If you ship the older v1.9.1 APK, jsoup is MIT-licensed: <https://jsoup.org/license>.
- **androidx.media 1.8.0** — removed from the catalog; not declared by any module. Apache-2.0, AOSP.
- **androidx.compose.ui:ui-graphics** — removed from the catalog as a direct entry; Compose UI graphics 1.10.0 is still brought in transitively and is covered in the table above. Apache-2.0, AOSP.
- **androidx.room:room-compiler 2.8.4** — KSP annotation processor used only at build time, not shipped in the APK. Apache-2.0, AOSP.
- **FFmpeg, libmp3lame, libvorbis, Lottie, MPAndroidChart or another chart library, and any other native audio library** — not declared and not present in the inspected APK. Playback uses Media3/ExoPlayer and platform codecs.
- **Test-only and build-only dependencies** — JUnit 4.13.2, AndroidX Test/Espresso, MockK, Turbine, kotlinx-coroutines-test, sqlite-jdbc, WorkManager testing, AndroidX arch core testing, the Room compiler and Gradle plugins (Android Gradle Plugin, Kotlin, KSP, Room plugin, Compose compiler) are not packaged in the app and are not part of this notice.

## Website

The website at `docs/` has no third-party analytics, ads or JavaScript libraries. It self-hosts the Space Grotesk WOFF2 font (OFL-1.1, listed above), uses system fonts for the monospace stack, and has no third-party fonts or runtime GitHub requests.
