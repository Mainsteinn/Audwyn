plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("io.github.takahirom.roborazzi")
}

val ksPath: String? = System.getenv("AW_KEYSTORE")

android {
    lint {
        // A SARIF copy of the report feeds GitHub code scanning.
        sarifReport = true
    }
    namespace = "dev.mainstein.audwyn"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "dev.mainstein.audwyn"
        minSdk = 28
        targetSdk = 36
        // versionCode = major * 10000 + minor * 100 + patch; CI checks that the two agree.
        versionCode = 12002
        versionName = "1.20.2"
    }

    signingConfigs {
        if (ksPath != null) {
            create("release") {
                storeFile = file(ksPath)
                storePassword = System.getenv("AW_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("AW_KEY_ALIAS")
                keyPassword = System.getenv("AW_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Without the release key the APK stays unsigned, so a debug-signed one can never pass for a release.
            signingConfig = if (ksPath != null) signingConfigs.getByName("release") else null
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true; buildConfig = true }
    androidResources {
        noCompress += "bin"
        generateLocaleConfig = true
        // Only the languages the app is translated into, so library dialogs never switch language on their own.
        localeFilters += listOf("en", "de", "tr", "fr")
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        // -PfuzzSeconds=N runs the Jazzer fuzz test for N seconds; without it the test is skipped.
        unitTests.all {
            // -Pmonkey=SEED lets MonkeyTest tap around at random; without it it is skipped.
            it.systemProperty("monkey.seed", providers.gradleProperty("monkey").getOrElse("0"))
            it.systemProperty("fuzz.seconds", providers.gradleProperty("fuzzSeconds").getOrElse("0"))
            it.systemProperty("fuzz.dir", layout.buildDirectory.dir("fuzz").get().asFile.path)
        }
    }
    dependenciesInfo { includeInApk = false; includeInBundle = false }
    packaging {
        resources.excludes += listOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/LICENSE*", "/META-INF/NOTICE*", "DebugProbesKt.bin")
    }
}

dependencies {
    val bom = platform("androidx.compose:compose-bom:2026.12.00")
    implementation(bom)
    implementation("androidx.core:core-ktx:1.20.0")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    implementation("androidx.lifecycle:lifecycle-service:2.11.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.glance:glance-appwidget:1.2.0")
    // Glance pulls an old WorkManager (Room 2.2) whose shrinker rules lose the database constructor; pin current ones.
    implementation("androidx.work:work-runtime:2.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("com.code-intelligence:jazzer-api:0.30.0")
    testImplementation("com.code-intelligence:jazzer:0.30.0")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("androidx.test.ext:junit:1.3.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.82.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.82.0")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
