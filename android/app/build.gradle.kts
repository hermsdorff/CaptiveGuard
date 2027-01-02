import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val localProps = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) {
        file.inputStream().use { load(it) }
    }
}

fun buildConfigString(propKey: String): String {
    val raw = localProps.getProperty(propKey, "").trim()
    val escaped = raw.replace("\\", "\\\\").replace("\"", "\\\"")
    return "\"$escaped\""
}

fun resolveLocalFile(propKey: String): File? {
    val raw = localProps.getProperty(propKey, "").trim()
    if (raw.isEmpty()) return null
    val expanded = if (raw.startsWith("~/")) {
        System.getProperty("user.home") + raw.substring(1)
    } else {
        raw
    }
    val candidate = File(expanded)
    return if (candidate.isAbsolute) candidate else rootProject.file(expanded)
}

val releaseStoreFile = resolveLocalFile("captiveguard.releaseStoreFile")
val releaseStorePassword = localProps.getProperty("captiveguard.releaseStorePassword", "").trim()
val releaseKeyAlias = localProps.getProperty("captiveguard.releaseKeyAlias", "").trim()
val releaseKeyPassword = localProps.getProperty("captiveguard.releaseKeyPassword", "").trim()
val hasReleaseSigning = releaseStoreFile != null &&
    releaseStoreFile.exists() &&
    releaseStorePassword.isNotEmpty() &&
    releaseKeyAlias.isNotEmpty() &&
    releaseKeyPassword.isNotEmpty()

val rotationOldStoreFile = resolveLocalFile("captiveguard.rotationOldStoreFile")
val rotationOldStorePassword = localProps.getProperty("captiveguard.rotationOldStorePassword", "").trim()
val rotationOldKeyAlias = localProps.getProperty("captiveguard.rotationOldKeyAlias", "").trim()
val rotationOldKeyPassword = localProps.getProperty("captiveguard.rotationOldKeyPassword", "").trim()
val rotationLineageFile = resolveLocalFile("captiveguard.rotationLineageFile")
val enableKeyRotation = (project.findProperty("enableKeyRotation")?.toString()
    ?: localProps.getProperty("captiveguard.enableKeyRotation", "false"))
    .trim()
    .equals("true", ignoreCase = true)
val hasKeyRotation = enableKeyRotation &&
    hasReleaseSigning &&
    rotationOldStoreFile != null &&
    rotationOldStoreFile.exists() &&
    rotationOldStorePassword.isNotEmpty() &&
    rotationOldKeyAlias.isNotEmpty() &&
    rotationOldKeyPassword.isNotEmpty() &&
    rotationLineageFile != null &&
    rotationLineageFile.exists()

android {
    namespace = "com.captiveguard.vpn"
    compileSdk = 35
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "com.captiveguard.vpn"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField("String", "CLOUD_CONFIG_URL", buildConfigString("captiveguard.cloudConfigUrl"))
        buildConfigField("String", "CLOUD_API_TOKEN", "\"\"")
        buildConfigField("String", "CLOUD_CERT_SHA256", buildConfigString("captiveguard.cloudCertSha256"))
        buildConfigField("String", "CLOUD_ACCOUNT_EMAIL", "\"\"")
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = releaseStoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    flavorDimensions += "mode"
    productFlavors {
        create("deviceOwner") {
            dimension = "mode"
            buildConfigField("boolean", "IS_DEVICE_OWNER_FLAVOR", "true")
        }
        create("standard") {
            dimension = "mode"
            buildConfigField("boolean", "IS_DEVICE_OWNER_FLAVOR", "false")
        }
    }

    buildTypes {
        debug {
            // Convenience fallback for local development only; never embedded in release APKs.
            buildConfigField("String", "CLOUD_API_TOKEN", buildConfigString("captiveguard.cloudApiToken"))
            buildConfigField("String", "CLOUD_ACCOUNT_EMAIL", buildConfigString("captiveguard.cloudAccountEmail"))
        }
        release {
            isDebuggable = false
            isMinifyEnabled = false
            buildConfigField("String", "CLOUD_API_TOKEN", "\"\"")
            buildConfigField("String", "CLOUD_ACCOUNT_EMAIL", "\"\"")
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
    implementation("com.wireguard.android:tunnel:1.0.20260102")

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-service:2.8.7")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.work:work-runtime-ktx:2.10.0")

    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    testImplementation("org.json:json:20240303")
}

val rotateReleaseApkSignature by tasks.registering {
    onlyIf { hasKeyRotation }
    doLast {
        val apksigner = File(android.sdkDirectory, "build-tools/${android.buildToolsVersion}/apksigner")
        if (!apksigner.exists()) {
            throw GradleException("apksigner not found at ${apksigner.absolutePath}")
        }
        val releaseApk = layout.buildDirectory.file("outputs/apk/deviceOwner/release/app-deviceOwner-release.apk").get().asFile
        if (!releaseApk.exists()) {
            throw GradleException("Release APK not found at ${releaseApk.absolutePath}")
        }
        val tempApk = File(releaseApk.parentFile, "app-release.rotated.apk")
        tempApk.delete()

        val signProcess = ProcessBuilder(
            apksigner.absolutePath, "sign",
            "--v4-signing-enabled", "false",
            "--debuggable-apk-permitted", "false",
            "--ks", rotationOldStoreFile!!.absolutePath,
            "--ks-key-alias", rotationOldKeyAlias,
            "--ks-pass", "env:OLD_KS_PASS",
            "--key-pass", "env:OLD_KEY_PASS",
            "--next-signer",
            "--ks", releaseStoreFile!!.absolutePath,
            "--ks-key-alias", releaseKeyAlias,
            "--ks-pass", "env:NEW_KS_PASS",
            "--key-pass", "env:NEW_KEY_PASS",
            "--lineage", rotationLineageFile!!.absolutePath,
            "--out", tempApk.absolutePath,
            releaseApk.absolutePath
        ).redirectErrorStream(true).apply {
            environment()["OLD_KS_PASS"] = rotationOldStorePassword
            environment()["OLD_KEY_PASS"] = rotationOldKeyPassword
            environment()["NEW_KS_PASS"] = releaseStorePassword
            environment()["NEW_KEY_PASS"] = releaseKeyPassword
        }.start()

        val signOutput = signProcess.inputStream.bufferedReader().readText()
        val signExit = signProcess.waitFor()
        if (signExit != 0) {
            tempApk.delete()
            throw GradleException("apksigner sign (v3.1 rotation) failed (exit $signExit):\n$signOutput")
        }

        val verifyProcess = ProcessBuilder(
            apksigner.absolutePath, "verify",
            "--print-certs",
            tempApk.absolutePath
        ).redirectErrorStream(true).start()

        val verifyOutput = verifyProcess.inputStream.bufferedReader().readText()
        val verifyExit = verifyProcess.waitFor()
        if (verifyExit != 0) {
            tempApk.delete()
            throw GradleException("apksigner verify failed (exit $verifyExit):\n$verifyOutput")
        }

        Files.move(
            tempApk.toPath(),
            releaseApk.toPath(),
            StandardCopyOption.REPLACE_EXISTING,
            StandardCopyOption.ATOMIC_MOVE
        )
        logger.lifecycle("Rotated release APK signature using v3.1 lineage: ${releaseApk.absolutePath}")
    }
}

tasks.matching { it.name == "assembleDeviceOwnerRelease" }.configureEach {
    finalizedBy(rotateReleaseApkSignature)
}
