import java.util.Properties

val localKeys = Properties().apply {
    val f = rootProject.file("vole_keys.local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun keyProp(name: String): String =
    (localKeys.getProperty(name) ?: "").trim().replace("\\", "\\\\").replace("\"", "\\\"")

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

android {
    sourceSets {
        // Room schema JSONs go in debug assets: Robolectric unit tests read the app's merged
        // assets (not test assets), and debug-only keeps them out of release APKs.
        getByName("debug").assets.srcDir("$projectDir/schemas")
    }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
    namespace = "com.aarush.vole"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.aarush.vole"
        minSdk = 26
        targetSdk = 35
        versionCode = (System.getenv("VOLE_VERSION_CODE")?.toIntOrNull()?.coerceAtLeast(1) ?: 4)
        versionName = (System.getenv("VOLE_VERSION_NAME")?.trim()?.ifBlank { null } ?: "0.3.1")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        debug {
            buildConfigField("String", "DEFAULT_GEMINI_KEY", "\"${keyProp("GEMINI_API_KEY")}\"")
            buildConfigField("String", "DEFAULT_OPENROUTER_KEY", "\"${keyProp("OPENROUTER_API_KEY")}\"")
            buildConfigField("String", "DEFAULT_GROQ_KEY", "\"${keyProp("GROQ_API_KEY")}\"")
            buildConfigField("String", "DEFAULT_MISTRAL_KEY", "\"${keyProp("MISTRAL_API_KEY")}\"")
            buildConfigField("String", "DEFAULT_CHUTES_KEY", "\"${keyProp("CHUTES_API_KEY")}\"")
            buildConfigField("String", "DEFAULT_COHERE_KEY", "\"${keyProp("COHERE_API_KEY")}\"")
            buildConfigField("String", "DEFAULT_CLOUDFLARE_TOKEN", "\"${keyProp("CLOUDFLARE_API_TOKEN")}\"")
            buildConfigField("String", "DEFAULT_CLOUDFLARE_ACCOUNT_ID", "\"${keyProp("CLOUDFLARE_ACCOUNT_ID")}\"")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            buildConfigField("String", "DEFAULT_GEMINI_KEY", "\"\"")
            buildConfigField("String", "DEFAULT_OPENROUTER_KEY", "\"\"")
            buildConfigField("String", "DEFAULT_GROQ_KEY", "\"\"")
            buildConfigField("String", "DEFAULT_MISTRAL_KEY", "\"\"")
            buildConfigField("String", "DEFAULT_CHUTES_KEY", "\"\"")
            buildConfigField("String", "DEFAULT_COHERE_KEY", "\"\"")
            buildConfigField("String", "DEFAULT_CLOUDFLARE_TOKEN", "\"\"")
            buildConfigField("String", "DEFAULT_CLOUDFLARE_ACCOUNT_ID", "\"\"")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

ksp {
    // Export Room schemas so every database version is recorded in git and
    // migrations can be written and tested against it. Commit app/schemas/.
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.navigation:navigation-compose:2.8.4")

    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    // Robolectric + Room tests for reboot, restore, upgrade and approval paths
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core-ktx:1.6.1")
    testImplementation("androidx.test.ext:junit-ktx:1.2.1")
    testImplementation("androidx.room:room-testing:2.6.1")
    // Headless Jetpack Compose screenshot rendering (Roborazzi)
    testImplementation(composeBom)
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation(composeBom)
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.39.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.39.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-junit-rule:1.39.0")
}
