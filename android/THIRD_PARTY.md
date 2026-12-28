# Android dependencies

Baby, Mucke! uses the MIT license. The APK contains the original project
license in `assets/LICENSE`. The build resolves the runtime components below
from [Google Maven](https://maven.google.com/) for AndroidX and
[Maven Central](https://central.sonatype.com/) for the remaining groups.
The libraries are used without source modifications. R8 removes unused code
and resources in release builds. The dependency list includes compatibility
artifacts and annotations that may not contribute code to the installed app.

## Licenses and notices

The libraries below use the [Apache License 2.0](licenses/Apache-2.0.txt).
Their respective projects include [AndroidX](https://github.com/androidx/androidx),
[Media3](https://github.com/androidx/media), [Guava](https://github.com/google/guava),
[OkHttp](https://github.com/square/okhttp), [Okio](https://github.com/square/okio),
[Kotlin](https://github.com/JetBrains/kotlin),
[kotlinx.coroutines](https://github.com/Kotlin/kotlinx.coroutines),
[kotlinx.serialization](https://github.com/Kotlin/kotlinx.serialization),
[JetBrains annotations](https://github.com/JetBrains/java-annotations) and
[JSpecify](https://github.com/jspecify/jspecify).

OkHttp includes data compiled from the [Public Suffix List](https://publicsuffix.org/list/).
This data is distributed under the [Mozilla Public License 2.0](licenses/MPL-2.0.txt).
See `okhttp3/internal/publicsuffix/NOTICE` in the APK and the
[OkHttp 4.12.0 source archive](https://repo.maven.apache.org/maven2/com/squareup/okhttp3/okhttp/4.12.0/okhttp-4.12.0-sources.jar).

## Resolved release artifacts

Each entry gives the Maven group, artifact and version for the release runtime classpath.

```text
androidx.activity:activity-compose:1.11.0
androidx.activity:activity-ktx:1.11.0
androidx.activity:activity:1.11.0
androidx.annotation:annotation-experimental:1.4.1
androidx.annotation:annotation-jvm:1.9.1
androidx.arch.core:core-common:2.2.0
androidx.arch.core:core-runtime:2.2.0
androidx.autofill:autofill:1.0.0
androidx.collection:collection-jvm:1.5.0
androidx.collection:collection-ktx:1.5.0
androidx.compose.animation:animation-android:1.9.4
androidx.compose.animation:animation-core-android:1.9.4
androidx.compose.foundation:foundation-android:1.9.4
androidx.compose.foundation:foundation-layout-android:1.9.4
androidx.compose.material3:material3-android:1.4.0
androidx.compose.material:material-icons-core-android:1.7.8
androidx.compose.material:material-icons-extended-android:1.7.8
androidx.compose.material:material-ripple-android:1.9.4
androidx.compose.runtime:runtime-android:1.9.4
androidx.compose.runtime:runtime-annotation-android:1.9.4
androidx.compose.runtime:runtime-saveable-android:1.9.4
androidx.compose.ui:ui-android:1.9.4
androidx.compose.ui:ui-geometry-android:1.9.4
androidx.compose.ui:ui-graphics-android:1.9.4
androidx.compose.ui:ui-text-android:1.9.4
androidx.compose.ui:ui-unit-android:1.9.4
androidx.compose.ui:ui-util-android:1.9.4
androidx.concurrent:concurrent-futures:1.1.0
androidx.core:core-ktx:1.15.0
androidx.core:core-viewtree:1.0.0
androidx.core:core:1.15.0
androidx.customview:customview-poolingcontainer:1.0.0
androidx.emoji2:emoji2:1.4.0
androidx.exifinterface:exifinterface:1.3.6
androidx.graphics:graphics-path:1.0.1
androidx.interpolator:interpolator:1.0.0
androidx.lifecycle:lifecycle-common-java8:2.9.4
androidx.lifecycle:lifecycle-common-jvm:2.9.4
androidx.lifecycle:lifecycle-livedata-core:2.9.4
androidx.lifecycle:lifecycle-process:2.9.4
androidx.lifecycle:lifecycle-runtime-android:2.9.4
androidx.lifecycle:lifecycle-runtime-compose-android:2.9.4
androidx.lifecycle:lifecycle-runtime-ktx-android:2.9.4
androidx.lifecycle:lifecycle-viewmodel-android:2.9.4
androidx.lifecycle:lifecycle-viewmodel-ktx:2.9.4
androidx.lifecycle:lifecycle-viewmodel-savedstate-android:2.9.4
androidx.media3:media3-common:1.8.0
androidx.media3:media3-container:1.8.0
androidx.media3:media3-database:1.8.0
androidx.media3:media3-datasource-okhttp:1.8.0
androidx.media3:media3-datasource:1.8.0
androidx.media3:media3-decoder:1.8.0
androidx.media3:media3-exoplayer-hls:1.8.0
androidx.media3:media3-exoplayer:1.8.0
androidx.media3:media3-extractor:1.8.0
androidx.media3:media3-session:1.8.0
androidx.media:media:1.7.0
androidx.profileinstaller:profileinstaller:1.4.0
androidx.savedstate:savedstate-android:1.3.3
androidx.savedstate:savedstate-compose-android:1.3.3
androidx.savedstate:savedstate-ktx:1.3.3
androidx.startup:startup-runtime:1.1.1
androidx.tracing:tracing:1.2.0
androidx.versionedparcelable:versionedparcelable:1.1.1
com.google.guava:failureaccess:1.0.2
com.google.guava:guava:33.3.1-android
com.google.guava:listenablefuture:9999.0-empty-to-avoid-conflict-with-guava
com.squareup.okhttp3:okhttp:4.12.0
com.squareup.okio:okio-jvm:3.6.0
org.jetbrains.kotlin:kotlin-stdlib-jdk7:1.9.10
org.jetbrains.kotlin:kotlin-stdlib-jdk8:1.9.10
org.jetbrains.kotlin:kotlin-stdlib:2.2.21
org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2
org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm:1.10.2
org.jetbrains.kotlinx:kotlinx-serialization-core-jvm:1.7.3
org.jetbrains:annotations:23.0.0
org.jspecify:jspecify:1.0.0
```
