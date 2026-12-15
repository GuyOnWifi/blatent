plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
    id("androidx.baselineprofile")
}

android {
    namespace = "com.blatant.latent"
    // Android 17, minor release 1 (API 37.1). AGP 9.5.3 understands minor SDKs
    // natively, so this resolves to $ANDROID_HOME/platforms/android-37.1 — the
    // only 37.x platform the SDK actually ships. Do not encode it as
    // `compileSdk = 371`: that number is not an API level, and it only "works"
    // when a hand-edited platforms/android-371.0 alias exists and
    // android.suppressUnsupportedCompileSdk hides the mismatch.
    compileSdk = 37
    compileSdkMinor = 1

    defaultConfig {
        applicationId = "com.blatant.latent"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"

        buildConfigField("String", "SUPABASE_URL", "\"https://api.trylatent.co\"")
        buildConfigField("String", "SUPABASE_ANON_KEY", "\"${(findProperty("latent.supabaseKey") ?: "").toString()}\"")
        buildConfigField("String", "GOOGLE_WEB_CLIENT_ID", "\"${(findProperty("latent.googleWebClientId") ?: "").toString()}\"")
        buildConfigField("String", "SENTRY_DSN", "\"${(findProperty("latent.sentryDsn") ?: "").toString()}\"")
        buildConfigField("String", "POSTHOG_API_KEY", "\"${(findProperty("latent.posthogKey") ?: "").toString()}\"")
        buildConfigField("String", "POSTHOG_HOST", "\"${(findProperty("latent.posthogHost") ?: "https://us.i.posthog.com").toString()}\"")

        vectorDrawables { useSupportLibrary = true }
    }

    signingConfigs {
        create("release") {
            // Local keystore for pushing release APKs to the device; not CI-signed.
            storeFile = file("${System.getProperty("user.home")}/.android/latent-release.keystore")
            storePassword = "latent"
            keyAlias = "latent"
            keyPassword = "latent"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            // -Platent.debugSign signs the release build with the debug key. That
            // lets a release-mode APK upgrade an installed debug build in place
            // (same certificate), so performance can be measured on a real device
            // without uninstalling it and losing the session and recorded clips.
            signingConfig = if (providers.gradleProperty("latent.debugSign").isPresent) {
                signingConfigs.getByName("debug")
            } else {
                signingConfigs.getByName("release")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            // keep debug builds fast to iterate
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    composeCompiler {
        // See app/compose-stability.conf for why the collection types are declared stable.
        stabilityConfigurationFiles.add(rootProject.layout.projectDirectory.file("app/compose-stability.conf"))
        // Reports land in build/compose-reports: they name every composable the
        // compiler could not mark skippable, which is what jank is made of.
        reportsDestination.set(layout.buildDirectory.dir("compose-reports"))
        metricsDestination.set(layout.buildDirectory.dir("compose-metrics"))
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.08.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    // Layout Inspector / recomposition counts in debug builds. There are no
    // @Preview functions yet, so ui-tooling-preview and ui-test-manifest (only
    // needed by instrumented Compose tests, and there is no androidTest source
    // set) are deliberately absent.
    debugImplementation("androidx.compose.ui:ui-tooling")

    // Unit tests for the pure logic (stats, clock, prompts, media keys).
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.mockito:mockito-core:5.14.2")

    implementation("androidx.activity:activity-compose:1.13.0")
    // FileProvider (share sheet), ContextCompat (camera permission), toBitmap.
    // Declared even though activity-compose already drags it in: we call it directly.
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.navigation:navigation-compose:2.10.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-process:2.11.1")

    // Camera: the focus camera itself
    implementation("androidx.camera:camera-camera2:1.7.0")
    implementation("androidx.camera:camera-lifecycle:1.7.0")
    implementation("androidx.camera:camera-video:1.7.0")
    implementation("androidx.camera:camera-view:1.7.0")

    // Local truth: sessions live on-device first, cloud second
    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-ktx:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")
    implementation("androidx.datastore:datastore-preferences:1.3.0")

    // Daily reminder: a periodic worker that only reads the saved gap. Survives reboot.
    implementation("androidx.work:work-runtime-ktx:2.10.5")

    // Shared backend (social): Supabase at api.trylatent.co
    implementation("io.github.jan-tennert.supabase:postgrest-kt:3.9.0")
    implementation("io.github.jan-tennert.supabase:auth-kt:3.9.0")
    implementation("io.github.jan-tennert.supabase:realtime-kt:3.9.0")
    implementation("io.github.jan-tennert.supabase:storage-kt:3.9.0")
    // supabase-kt ships no HTTP engine; without one createSupabaseClient throws.
    implementation("io.ktor:ktor-client-okhttp:3.6.2")
    // MediaUrls.kt builds OkHttpClient/Request by hand, so pin the engine the
    // Ktor and Coil transports already resolved (5.5.x) instead of inheriting it.
    implementation("com.squareup.okhttp3:okhttp:5.5.1")

    // Google sign-in: Credential Manager hands back an ID token for supabase signInWith(IDToken)
    implementation("androidx.credentials:credentials:1.6.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.6.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.2.1")

    // Avatars & thumbnails
    implementation("io.coil-kt.coil3:coil-compose:3.7.0")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.7.0")

    // Timelapse playback in session detail / editor
    implementation("androidx.media3:media3-exoplayer:1.11.1")
    // PlayerView: RESIZE_MODE_ZOOM crops a 9:16 clip into the card instead of stretching it.
    implementation("androidx.media3:media3-ui:1.11.1")

    // Dispatchers.Main + lifecycle-aware scopes. 1.11.0 is also the version the
    // Compose/lifecycle artifacts resolve to; declaring it keeps one copy.
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    // Writes the runtime profile after startup; the generated baseline profile
    // (baselineprofile module) ships in assets/dexopt/baseline.prof.
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
}

// Coil 3.7.0 and supabase-kt 3.9.0 both ask for kotlin-stdlib 2.5.0. Kotlin
// 2.3.21 can read metadata one minor ahead of itself, i.e. 2.4.x, but not 2.5 —
// compiling against 2.5.0 fails with "metadata version 2.5.0 not supported".
// Hold every kotlin-stdlib artifact at 2.4.21, the newest series this compiler
// accepts. Delete this block once the Kotlin/KSP/Compose plugins move to 2.5.
configurations.configureEach {
    resolutionStrategy.eachDependency {
        if (requested.group == "org.jetbrains.kotlin" && requested.name.startsWith("kotlin-stdlib")) {
            useVersion("2.4.21")
            because("2.3.21 compiler reads stdlib metadata up to 2.4; coil/supabase request 2.5.0")
        }
    }
}
/**
 * R8's mapping file is the only way to read a release stack trace: without it
 * every frame is `a.a.a`. AGP writes it to
 *
 *     app/build/outputs/mapping/release/mapping.txt
 *
 * after `minifyReleaseWithR8`. The copy below keeps a version-stamped snapshot
 * in `app/build/outputs/mapping/archive/` so a later build cannot overwrite the
 * map the crash came from:
 *
 *     app/build/outputs/mapping/archive/latent-<versionName>-<versionCode>.txt
 *
 * Upload that file (or point Sentry's ProGuard upload at it) when symbolising
 * a report from that build.
 */
// Archive each release mapping.txt under a versioned name so crashes from a
// shipped build can always be symbolicated. A plain task (no Copy rename
// closure, which holds a script reference) keeps the configuration cache happy.
val releaseVersionName: String = android.defaultConfig.versionName ?: "dev"
val releaseVersionCode: Int = android.defaultConfig.versionCode ?: 0

val keepReleaseMapping by tasks.registering {
    val source = layout.buildDirectory.file("outputs/mapping/release/mapping.txt")
    val target = layout.buildDirectory.file("outputs/mapping/archive/latent-$releaseVersionName-$releaseVersionCode.txt")
    inputs.file(source).withPropertyName("mapping").optional()
    outputs.file(target).withPropertyName("archive").optional()
    doLast {
        val from = source.get().asFile
        if (!from.exists()) return@doLast
        val to = target.get().asFile
        to.parentFile.mkdirs()
        from.copyTo(to, overwrite = true)
    }
}

tasks.matching { it.name == "minifyReleaseWithR8" || it.name == "assembleRelease" }.configureEach {
    finalizedBy(keepReleaseMapping)
}
