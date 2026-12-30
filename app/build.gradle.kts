plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
// CI run numbers only grow, so every published build can update the previous one.
val runNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 0
val keyNames = listOf("XPL_API_KEY", "GEMINI_API_KEY", "ELEVENLABS_API_KEY")

/** An environment value as a Java string literal, keeping only characters a key can contain. */
fun keyLiteral(name: String) =
    "\"" + System.getenv(name).orEmpty().filter { it.code in 33..126 && it != '"' && it != '\\' } + "\""

android {
    namespace = "app.enol"
    compileSdk = 36
    defaultConfig { applicationId = "app.enol"; minSdk = 30; targetSdk = 36; versionCode = 2 + runNumber; versionName = "0.2.$runNumber" }
    buildFeatures { compose = true; resValues = true; buildConfig = true }
    // Keys go into debug builds only; release builds are the ones meant to be shared.
    buildTypes.getByName("debug") { keyNames.forEach { buildConfigField("String", it, keyLiteral(it)) } }
    buildTypes.getByName("release") { keyNames.forEach { buildConfigField("String", it, "\"\"") } }
    val repo = System.getenv("GITHUB_REPOSITORY").orEmpty()
    defaultConfig { resValue("string", "share_url", if (repo.isEmpty()) "" else "https://github.com/$repo/releases/latest") }
    System.getenv("KEYSTORE_FILE")?.takeIf { it.isNotEmpty() }?.let { path ->
        signingConfigs.create("release") {
            storeFile = file(path)
            storePassword = System.getenv("KEYSTORE_PASSWORD")
            keyAlias = System.getenv("KEY_ALIAS")
            keyPassword = System.getenv("KEY_PASSWORD")
        }
        // The same key for both types, so a new CI build installs over the old one.
        buildTypes.getByName("debug").signingConfig = signingConfigs.getByName("release")
        buildTypes.getByName("release").signingConfig = signingConfigs.getByName("release")
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}
kotlin { jvmToolchain(17) }
dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.06.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.lifecycle:lifecycle-service:2.9.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.1")
    implementation("androidx.savedstate:savedstate-ktx:1.3.0")
}
