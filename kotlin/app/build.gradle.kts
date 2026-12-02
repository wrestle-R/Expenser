import groovy.json.JsonSlurper

plugins {
    id("com.android.application") version "8.12.1"
    id("org.jetbrains.kotlin.android") version "2.1.20"
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.20"
}

val publicSettings = JsonSlurper().parse(rootProject.file("android-config.json")) as Map<*, *>
fun publicSetting(key: String, fallback: String = "") =
    (providers.environmentVariable(key).orNull ?: publicSettings[key]?.toString() ?: fallback)
        .replace("\\", "\\\\").replace("\"", "\\\"")

val emulatorFixture = providers.environmentVariable("EXPENSER_EMULATOR_FIXTURE").orNull
val fixtureRoot = "http://127.0.0.1:8875"

android {
    namespace = "com.rdp.expenser"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.rdp.expenser"
        minSdk = 28
        targetSdk = 36
        versionCode = if (emulatorFixture == "upgrade") 101 else if (emulatorFixture == "base") 100 else (publicSettings["versionCode"] as Number).toInt()
        versionName = if (emulatorFixture == "upgrade") "2.0.1" else if (emulatorFixture == "base") "2.0.0" else publicSettings["version"] as String
        buildConfigField("boolean", "EMULATOR_FIXTURE", (emulatorFixture != null).toString())
        buildConfigField("String", "API_URL", "\"${if (emulatorFixture != null) fixtureRoot else publicSetting("API_URL", "https://expenser-rdp.vercel.app")}\"")
        buildConfigField("String", "SUPABASE_URL", "\"${if (emulatorFixture != null) fixtureRoot else publicSetting("SUPABASE_URL")}\"")
        buildConfigField("String", "SUPABASE_KEY", "\"${if (emulatorFixture != null) "emulator-fixture" else publicSetting("SUPABASE_ANON_KEY", publicSettings["SUPABASE_PUBLISHABLE_KEY"]?.toString().orEmpty())}\"")
        buildConfigField("String", "UPDATE_URL", "\"${if (emulatorFixture != null) "$fixtureRoot/update.json" else publicSetting("EXPENSER_NATIVE_UPDATE_URL", "https://github.com/wrestle-R/Expenser/releases/latest/download/expenser-android.json")}\"")
    }
    buildTypes.named("debug") { applicationIdSuffix = ".debug" }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    if (emulatorFixture != null) sourceSets.named("debug") {
        manifest.srcFile("src/emulatorFixture/AndroidManifest.xml")
        res.srcDir("src/emulatorFixture/res")
    }
}

androidComponents {
    beforeVariants(selector().withBuildType("release")) {
        if (emulatorFixture != null) it.enable = false
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.05.01"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.work:work-runtime-ktx:2.10.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    testImplementation("junit:junit:4.13.2")
}
