plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// API keys are entered on-device; never embed Gemini or GitHub secrets in APKs.
// Public HTTPS location of the daily Telugu report JSON. Never a credential.
val evoReportUrl = (System.getenv("EVO_REPORT_URL")
    ?: (project.findProperty("EVO_REPORT_URL") as String?)
    ?: "").trim()
// One monotonic V1000 version per workflow run; reruns keep the same code.
// Local builds without CI metadata use the next integration build version.
val finalRunNumber = (System.getenv("GITHUB_RUN_NUMBER") ?: System.getenv("JARVIS_FINAL_RUN_NUMBER") ?: "620").let { raw ->
    require(raw.matches(Regex("[1-9][0-9]{0,9}"))) { "Invalid final QA run number" }
    raw.toLong().also { require(it <= 2099999000L) { "Android version code limit exceeded" } }
}
val jarvisVersionCode = (1000L + finalRunNumber).toInt()
// Only a validated commit ID is embedded; no repository credentials.
val sourceCommit = System.getenv("GITHUB_SHA").orEmpty().takeIf { it.matches(Regex("[a-f0-9]{40}")) }.orEmpty()

android {
    namespace = "com.example"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.aistudio.pandubabu.omega.v19ultra"
        minSdk = 24
        targetSdk = 36
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionCode = jarvisVersionCode
        versionName = "V1000.$finalRunNumber"

        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }

        buildConfigField("String", "SOURCE_COMMIT", "\"$sourceCommit\"")
        buildConfigField("String", "EVO_REPORT_URL", "\"$evoReportUrl\"")
    }

    val ownerKeystorePath = System.getenv("RELEASE_KEYSTORE_PATH")?.trim().orEmpty()
    val ownerKeystorePass = System.getenv("RELEASE_KEYSTORE_PASSWORD").orEmpty()
    val ownerKeyAlias = System.getenv("RELEASE_KEY_ALIAS")?.trim().orEmpty()
    val ownerKeyPass = System.getenv("RELEASE_KEY_PASSWORD").orEmpty()
    val hasOwnerSigning = ownerKeystorePath.isNotEmpty() && file(ownerKeystorePath).isFile &&
        ownerKeystorePass.isNotEmpty() && ownerKeyAlias.isNotEmpty() && ownerKeyPass.isNotEmpty()

    signingConfigs {
        if (hasOwnerSigning) {
            create("ownerRelease") {
                storeFile = file(ownerKeystorePath)
                storePassword = ownerKeystorePass
                keyAlias = ownerKeyAlias
                keyPassword = ownerKeyPass
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            if (hasOwnerSigning) {
                signingConfig = signingConfigs.getByName("ownerRelease")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            isMinifyEnabled = false
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    testOptions {
        unitTests.all {
            it.testLogging {
                events("failed")
                exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
                showExceptions = true
                showCauses = true
            }
        }
    }
}

dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.4")
    val composeBom = platform("androidx.compose:compose-bom:2025.02.00")
    implementation(composeBom)

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    implementation("androidx.work:work-runtime-ktx:2.10.1")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.camera:camera-core:1.5.0")
    implementation("androidx.camera:camera-camera2:1.5.0")
    implementation("androidx.camera:camera-lifecycle:1.5.0")
    implementation("androidx.camera:camera-view:1.5.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.savedstate:savedstate-ktx:1.2.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.alphacephei:vosk-android:0.3.75@aar")
    implementation("net.java.dev.jna:jna:5.18.1@aar")
    implementation("org.apache.commons:commons-compress:1.27.1")
    implementation("com.google.zxing:core:3.5.4")

    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
