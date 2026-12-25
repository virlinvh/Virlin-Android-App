plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("io.github.takahirom.roborazzi")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.virlin.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.virlin.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 10
        versionName = "1.0.9"
        vectorDrawables { useSupportLibrary = true }
        // Required for instrumented (androidTest) execution. Test-only; no runtime impact.
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildTypes {
        debug {
            versionNameSuffix = "-import-20261114-1444"
        }
        release {
            isMinifyEnabled = false
            // Secrets belong to the local/CI environment, never the repository.
            val signingValues = listOf("VIRLIN_KEYSTORE", "VIRLIN_STORE_PASSWORD", "VIRLIN_KEY_ALIAS", "VIRLIN_KEY_PASSWORD")
                .map { providers.environmentVariable(it).orNull }
            require(signingValues.all { it == null } || signingValues.all { !it.isNullOrBlank() }) {
                "Provide all four VIRLIN signing environment variables, or none for an unsigned development build."
            }
            if (signingValues.all { !it.isNullOrBlank() }) {
                signingConfig = signingConfigs.create("production") {
                    storeFile = file(signingValues[0]!!)
                    storePassword = signingValues[1]
                    keyAlias = signingValues[2]
                    keyPassword = signingValues[3]
                }
            }
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    ksp { arg("room.schemaLocation", "$projectDir/schemas") }
    // Exported Room schemas are test assets so MigrationTestHelper can build every old version (Pass 10).
    sourceSets { getByName("androidTest").assets.srcDirs("$projectDir/schemas") }
    buildFeatures { compose = true; buildConfig = true }

    // Required by Robolectric/Roborazzi so unit tests can resolve Android resources.
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            isReturnDefaultValues = true
        }
    }
}

// Native Robolectric resources must not accumulate across the whole multi-SDK suite.
tasks.withType<Test>().configureEach {
    maxHeapSize = "2g"
    maxParallelForks = 1
    forkEvery = 40
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.3")
    implementation("androidx.lifecycle:lifecycle-process:2.8.3")
    implementation("androidx.activity:activity-compose:1.9.0")
    implementation(platform("androidx.compose:compose-bom:2024.06.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-text-google-fonts")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.navigation:navigation-compose:2.7.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    implementation("org.jsoup:jsoup:1.23.2")
    // Connect AI agents: background summary upload (agent control phase 1).
    implementation("androidx.work:work-runtime-ktx:2.9.1")

    // ---- Room: durable local persistence behind WorkStreamRepository (Pass 5) ----
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    // ---- Unit tests + Roborazzi screenshot regression (JVM/Robolectric) ----
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
    testImplementation("org.robolectric:robolectric:4.12.2")
    testImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation(platform("androidx.compose:compose-bom:2024.06.00"))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.26.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.26.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-junit-rule:1.26.0")

    // ---- Instrumented Compose UI tests (on-device / emulator) ----
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
    androidTestImplementation(platform("androidx.compose:compose-bom:2024.06.00"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.room:room-testing:2.6.1")
    androidTestImplementation("androidx.test:core-ktx:1.6.1")
    androidTestImplementation("androidx.test:rules:1.6.1")
    androidTestImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
}
