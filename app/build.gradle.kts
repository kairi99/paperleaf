// SPDX-License-Identifier: GPL-3.0-or-later
// Adapted from FairScan's app/build.gradle.kts (commit 23870bd); modified for Paperleaf.
import java.util.Properties
import javax.inject.Inject

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// The app ID and name come only from gradle.properties; stop early if either is missing or blank.
fun requiredProperty(name: String): String =
    providers.gradleProperty(name).orNull?.trim()?.takeIf { it.isNotEmpty() }
        ?: throw GradleException("Gradle property '$name' is missing or blank. Set it in gradle.properties.")

val appId = requiredProperty("scanner.appId")
val appName = requiredProperty("scanner.appName")

android {
    namespace = "io.github.kairi99.scanner"
    compileSdk = 37
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = appId
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "1.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        resValue("string", "app_name", appName)
    }

    // One APK per processor, no universal APK. versionCode = base(3) * 10 + ABI index, set in androidComponents below.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a")
            isUniversalApk = false
        }
    }

    // Release signing key lives outside the repo; no file means an unsigned release (never the debug key).
    val signingFile = File(
        System.getenv("PAPERLEAF_SIGNING_PROPERTIES") ?: "${System.getProperty("user.home")}/.config/paperleaf/signing.properties"
    )
    if (signingFile.isFile) {
        val keys = Properties().apply { signingFile.inputStream().use { load(it) } }
        signingConfigs.create("release") {
            storeFile = File(keys.getProperty("storeFile"))
            storePassword = keys.getProperty("storePassword")
            keyAlias = keys.getProperty("keyAlias")
            keyPassword = keys.getProperty("keyPassword")
            enableV3Signing = true
        }
    }

    buildTypes {
        // R8 + resource shrinking; the mapping file lands in build/outputs/mapping/release (build/ is git-ignored).
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11)
        }
    }
    // Android 13+ app language list (res/xml/locales_config.xml) is generated from the values-* folders: en (default) and es.
    androidResources {
        generateLocaleConfig = true
    }
    // Untranslated or hard-coded text must fail the build; the checks that exist for Compose run too.
    lint {
        error += listOf("MissingTranslation", "HardcodedText", "ExtraTranslation", "ComposableNaming", "ModifierParameter", "ContentDescription")
    }

    buildFeatures {
        compose = true
        resValues = true
        buildConfig = true // BuildConfig.DEBUG guards debug-only logs
    }
}

androidComponents {
    onVariants { variant ->
        val abiIndex = mapOf("armeabi-v7a" to 1, "arm64-v8a" to 2)
        variant.outputs.forEach { output ->
            val abi = output.filters.firstOrNull { it.filterType == com.android.build.api.variant.FilterConfiguration.FilterType.ABI }?.identifier
            if (abi != null) output.versionCode.set(3 * 10 + abiIndex.getValue(abi))
        }
    }
}

dependencies {
    implementation(project(":imaging")) {
        exclude(group = "org.openpnp", module = "opencv")
    }

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.litert)
    // The only user of odml-image is litert-support's MlImage adapter, which we do not call; its licence
    // (Android SDK License) is not open source, so keep it out.
    implementation(libs.litert.support) { exclude(group = "com.google.android.odml") }
    implementation(libs.opencv)
    // OCR engine. The app bundles it and the fast English and Spanish files.
    implementation(libs.tesseract4android)
    // Versioned JSON for saved documents (see storage/).
    implementation(libs.kotlinx.serialization.json)
    // Reads the EXIF turn of captured JPEGs (and, later, imported photos).
    implementation(libs.androidx.exifinterface)

    // PDF export: FairScan's PdfBox-Android version. PC tests read the PDFs back with desktop PdfBox (tests only).
    // Bouncy Castle is only used by PdfBox's password and certificate encryption, which version 1 doesn't use.
    implementation(libs.pdfbox.android) { exclude(group = "org.bouncycastle") }

    debugImplementation(libs.androidx.ui.tooling)
    debugImplementation(libs.androidx.ui.tooling.preview)

    testImplementation(libs.junit)
    testImplementation(libs.assertj)
    testImplementation(libs.pdfbox.desktop)

    // Phone tests (OCR and field labels). Tesseract comes from the app's own implementation line above.
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.test.runner)
    // Compose UI tests (field labels); test-only, never in the release classpath.
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.ui.test.junit4)
    debugImplementation(libs.androidx.ui.test.manifest)
}
