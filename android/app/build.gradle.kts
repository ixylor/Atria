plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "in.binkgo.atria"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "in.binkgo.atria"
        minSdk = 24
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Production by default, for every build type. The emulator alias
        // used to be the debug default, which meant a debug APK on a real
        // phone pointed at an address that device cannot reach. Override with
        // -Patria.serverUrl=... when deliberately testing another server.
        buildConfigField(
            "String",
            "DEFAULT_SERVER_URL",
            "\"${project.findProperty("atria.serverUrl") ?: "https://v-drive-eight.vercel.app"}\"",
        )

        // The onboarding copy has to name the bot the user is adding to their
        // channel. Defaults to the production bot so a plain build names it;
        // -Patria.telegramBotUsername=... points a build at another bot, and
        // an empty value makes the screen drop the name from its sentences.
        buildConfigField(
            "String",
            "TELEGRAM_BOT_USERNAME",
            "\"${project.findProperty("atria.telegramBotUsername") ?: "v1DriveBot"}\"",
        )
    }

    buildTypes {
        release {
            optimization {
                enable = false
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions {
        unitTests {
            // Robolectric boots a real Android runtime from the merged
            // manifest and resources; without them on the test classpath it
            // fails before a single test runs.
            isIncludeAndroidResources = true
        }
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.coil.compose)
    implementation(libs.coil.video)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.material)
    implementation(libs.okhttp)
    implementation(libs.androidx.work.runtime)
    implementation(libs.play.services.code.scanner)
    implementation(libs.androidx.biometric)
    implementation(libs.play.services.mlkit.document.scanner)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.datasource)
    implementation(libs.androidx.media3.ui)
    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.turbine)
    testImplementation(libs.robolectric)

    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
}
