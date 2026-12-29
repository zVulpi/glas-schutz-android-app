// Spielt im Emulator den Launcher „Glas“ und eine beliebige andere App. Wird nicht ausgeliefert.
plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "pruef"
    compileSdk = 36
    defaultConfig { minSdk = 34; targetSdk = 36; versionCode = 1; versionName = "1" }
    flavorDimensions += "rolle"
    productFlavors { create("glas") { applicationId = "io.github.zvulpi.glas" }; create("andere") { applicationId = "de.pruef.andere" }
        // Harmlose Attrappen für die App-Prüfung: ein interner Name aus der Liste und ein falsches „WhatsApp“
        create("spion") { applicationId = "com.thetruth" }; create("trojaner") { applicationId = "de.pruef.trojaner" } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
