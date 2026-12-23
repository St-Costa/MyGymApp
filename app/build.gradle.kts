plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.hilt.android)
    alias(libs.plugins.ksp)
    alias(libs.plugins.androidx.baselineprofile)
}

android {
    namespace = "com.mygymapp"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.mygymapp"
        minSdk = 26
        targetSdk = 36
        // Single source of truth lives in gradle.properties (see CONVENTIONS.md#versioning).
        versionCode = providers.gradleProperty("appVersionCode").get().toInt()
        versionName = providers.gradleProperty("appVersionName").get()
    }

    buildTypes {
        release {
            // Shrink + obfuscate release APKs. Keep-rules live in proguard-rules.pro;
            // validate every change with assembleRelease + the on-device smoke in
            // docs/CONVENTIONS.md#release-minify (the Debug self-test covers the math).
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    kotlinOptions {
        jvmTarget = "11"
    }
    // Phase 153: pin compilation to JDK 21 (the machine default JDK 25 breaks Gradle;
    // Gradle provisions/detects a 21 toolchain automatically when missing). This covers
    // compilation — the Gradle daemon itself still needs a compatible JVM, which the
    // pre-commit hook guarantees via JAVA_HOME (see docs/CONVENTIONS.md#local-test-gate).
    kotlin {
        jvmToolchain(21)
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    // Upgrade vulnerable transitives without replacing the Polar SDK or encrypted store.
    // Constraints apply only when the library is actually requested; do not use force().
    constraints {
        implementation(libs.gson) { because("CVE-2022-25647; keep Gson on a compatible 2.x release") }
        implementation(libs.guava) { because("CVE-2020-8908, CVE-2023-2976 and CVE-2026-102554; retain Android flavor") }
        implementation(libs.protobuf.lite) { because("Protobuf parsing DoS advisories through CVE-2024-7254; retain 3.x lite runtime") }
        implementation(libs.commons.io) { because("CVE-2024-47554 in XmlStreamReader; Java 8 compatible") }
    }
    implementation(libs.gson)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.navigation.compose)

    implementation(libs.hilt.android)
    ksp(libs.hilt.android.compiler)
    implementation(libs.hilt.navigation.compose)

    implementation(libs.snakeyaml.engine)
    implementation(libs.androidx.browser)
    implementation(libs.coil.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.material.icons.extended)

    implementation(libs.polar.ble.sdk)
    implementation(libs.rxjava3)
    implementation(libs.rxandroid3)

    // Server sync (docs/SYNC.md): raw session files pushed to a self-hosted
    // server over Tailscale via WorkManager-driven retry.
    implementation(libs.okhttp)
    // EncryptedSharedPreferences for sync_config (bearer token at rest).
    implementation(libs.androidx.security.crypto)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)

    // Daily step average (docs/SYNC.md § Daily step average): TYPE_STEP_COUNTER alone
    // proved unreliable on Samsung/One UI — the OS gates the sensor behind a separate
    // "Health, fitness and wellness" permission (Health Connect), not the standard
    // ACTIVITY_RECOGNITION runtime permission. Health Connect is the vendor-agnostic way
    // to read steps that actually works across OEMs.
    implementation(libs.androidx.health.connect.client)

    debugImplementation(libs.androidx.ui.tooling)

    testImplementation(libs.junit)
    // Exercise Polar's precompiled generated messages against the constrained runtime.
    testImplementation(libs.protobuf.lite)
    testImplementation(libs.gson)

    // Baseline Profile (docs/CHANGELOG.md § Baseline Profile): profileinstaller makes
    // ProfileInstaller install the shipped baseline-prof.txt AOT at first launch; the
    // baselineProfile() dependency wires the :baseline-profile module's generated profile
    // into release assemble/bundle.
    implementation(libs.androidx.profileinstaller)
    baselineProfile(project(":baseline-profile"))
}
