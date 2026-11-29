import groovy.json.JsonSlurper

plugins {
    id("com.android.application") version "8.12.1"
    id("org.jetbrains.kotlin.android") version "2.1.20"
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.20"
}

val expoBuilds = JsonSlurper().parse(rootProject.file("../expo/eas.json")) as Map<*, *>
val expoPreview = (expoBuilds["build"] as Map<*, *>)["preview"] as Map<*, *>
val publicSettings = expoPreview["env"] as Map<*, *>
fun publicSetting(key: String, fallback: String = "") =
    (providers.environmentVariable(key).orNull ?: publicSettings[key]?.toString() ?: fallback)
        .replace("\\", "\\\\").replace("\"", "\\\"")

android {
    namespace = "com.rdp.expenser.lite"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.rdp.expenser.lite"
        minSdk = 28
        targetSdk = 36
        versionCode = 100
        versionName = "2.0.0"
        buildConfigField("String", "API_URL", "\"${publicSetting("EXPO_PUBLIC_API_URL", "https://expenser-rdp.vercel.app")}\"")
        buildConfigField("String", "SUPABASE_URL", "\"${publicSetting("EXPO_PUBLIC_SUPABASE_URL")}\"")
        buildConfigField("String", "SUPABASE_KEY", "\"${publicSetting("EXPO_PUBLIC_SUPABASE_ANON_KEY", publicSettings["EXPO_PUBLIC_SUPABASE_PUBLISHABLE_KEY"]?.toString().orEmpty())}\"")
        buildConfigField("String", "UPDATE_URL", "\"${publicSetting("EXPENSER_NATIVE_UPDATE_URL", "https://github.com/wrestle-R/Expenser/releases/latest/download/expenser-kotlin-android.json")}\"")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    sourceSets.named("main") {
        java.srcDir(layout.buildDirectory.dir("generated/sms-policy"))
    }
}

val copySmsPolicy by tasks.registering(Copy::class) {
    from(rootProject.file("../expo/modules/expenser-bank-notifications/android/src/main/java/expo/modules/expenserbanknotifications/FinancialSmsCandidateDetector.kt"))
    into(layout.buildDirectory.dir("generated/sms-policy"))
}
tasks.named("preBuild") { dependsOn(copySmsPolicy) }

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.05.01"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.work:work-runtime-ktx:2.10.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    testImplementation("junit:junit:4.13.2")
}
