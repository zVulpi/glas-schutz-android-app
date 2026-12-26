import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// keystore.properties liegt nie im Repo: storeFile, storePassword, keyAlias, keyPassword
val schluessel = Properties().apply {
    rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

android {
    namespace = "io.github.zvulpi.glasschutz"
    compileSdk = 36
    defaultConfig {
        applicationId = "io.github.zvulpi.glasschutz"
        minSdk = 34
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
        // SHA-256 des Zertifikats, mit dem der Launcher „Glas“ signiert ist
        buildConfigField("String", "LAUNCHER_ZERTIFIKAT", "\"9c5b5234267c3561a74059ad7984ad98570081033ca74481fddd0bfe81e3ebbd\"")
    }
    signingConfigs {
        if (schluessel.isNotEmpty()) create("update") {
            storeFile = rootProject.file(schluessel.getProperty("storeFile"))
            storePassword = schluessel.getProperty("storePassword")
            keyAlias = schluessel.getProperty("keyAlias")
            keyPassword = schluessel.getProperty("keyPassword")
        }
    }
    buildTypes {
        debug {
            // Für Tests mit der Prüf-App: -PpruefZertifikat=<sha256>
            (findProperty("pruefZertifikat") as String?)?.let { buildConfigField("String", "LAUNCHER_ZERTIFIKAT", "\"$it\"") }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("update")
        }
    }
    buildFeatures { compose = true; aidl = true; buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions.unitTests {
        isIncludeAndroidResources = true
        all {
            it.maxHeapSize = "2g"
            it.maxParallelForks = 2
            it.testLogging.showStandardStreams = true
            it.systemProperty("robolectric.pixelCopyRenderMode", "hardware")
            it.systemProperty("roborazzi.test.record", "true")
        }
    }
    dependenciesInfo { includeInApk = false; includeInBundle = false }
    packaging.resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        optIn.addAll("androidx.compose.ui.text.ExperimentalTextApi", "androidx.compose.animation.ExperimentalAnimationApi")
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.12.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.activity:activity-compose:1.12.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("com.squareup.okhttp3:okhttp:5.3.2")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.16")
    testImplementation(platform("androidx.compose:compose-bom:2025.12.00"))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.52.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.52.0")
}
