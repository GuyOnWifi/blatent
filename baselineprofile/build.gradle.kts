plugins {
    id("com.android.test")
    id("androidx.baselineprofile")
}

android {
    namespace = "com.blatant.latent.baselineprofile"
    // Same API 37.1 as :app; a baseline profile module must compile against the
    // same platform as the app it profiles.
    compileSdk = 37
    compileSdkMinor = 1

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    defaultConfig {
        minSdk = 26
        targetSdk = 36
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    targetProjectPath = ":app"
}

dependencies {
    implementation("androidx.test.ext:junit:1.3.0")
    implementation("androidx.test.uiautomator:uiautomator:2.4.1")
    implementation("androidx.benchmark:benchmark-macro-junit4:1.5.0")
}