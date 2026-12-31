plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "com.thirks.iptv"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.thirks.iptv"
        val standaloneTest = providers.gradleProperty("standaloneTest").orNull == "true"
        if (standaloneTest) applicationIdSuffix = ".test"
        manifestPlaceholders["appLabel"] = if (standaloneTest) "ThirksIPTV Test" else "ThirksIPTV"
        minSdk = 23   // Fire OS 5+
        targetSdk = 34
        // Each CI run and rerun has a distinct, increasing Android version code.
        val run = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()
        val attempt = System.getenv("GITHUB_RUN_ATTEMPT")?.toIntOrNull() ?: 1
        versionCode = if (run != null) 100000 + run * 1000 + attempt else 104
        versionName = "0.24.45"
    }
    buildTypes {
        getByName("release") {
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Only the publication workflow has access to the existing signing key.
        }
    }
    buildFeatures { compose = true }
    composeOptions { kotlinCompilerExtensionVersion = "1.5.14" }
    compileOptions { isCoreLibraryDesugaringEnabled = true; sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation("org.jsoup:jsoup:1.18.3")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
    implementation("com.wireguard.android:tunnel:1.0.20250531")
    implementation("com.google.zxing:core:3.5.3")
    testImplementation("junit:junit:4.13.2")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation(platform("androidx.compose:compose-bom:2024.09.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.media3:media3-datasource-okhttp:1.4.1")
    implementation("androidx.media3:media3-database:1.4.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.4.1")
    implementation("androidx.media3:media3-ui:1.4.1")
    implementation("com.google.code.gson:gson:2.10.1")
}
