plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}
android {
    namespace = "dev.getup.alarm"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        applicationId = "dev.getup.alarm"
        minSdk = 34
        targetSdk = 36
        versionCode = 1
        versionName = "0.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildFeatures { compose = true }
    // The recorded walks, to replay through the real alarm.
    sourceSets["androidTest"].assets.directories += "../core/src/test/resources"
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}
dependencies {
    implementation(project(":core"))
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.core:core-ktx:1.20.0")
    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("com.google.android.gms:play-services-wearable:20.0.1")
    ksp("androidx.room:room-compiler:2.8.5")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.4.1")
}

// Gradle's own "connected" tasks uninstall the app afterwards, which on a real phone would erase its alarms.
tasks.configureEach {
    if (name.startsWith("connected") && name.endsWith("AndroidTest")) enabled = false // use ./check
}
