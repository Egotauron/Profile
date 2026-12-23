import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    // Lists every library and its licence in the app (Settings → Open-source licences).
    alias(libs.plugins.aboutlibraries.android)
}

// Optional keys from local.properties (never committed). They can also be typed in Settings.
val localProps = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

android {
    namespace = "app.waypoint"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.waypoint"
        minSdk = 29
        targetSdk = 36
        // CI passes increasing numbers so each new APK installs as an update.
        versionCode = (findProperty("waypoint.versionCode") as String?)?.toInt() ?: 1
        versionName = (findProperty("waypoint.versionName") as String?) ?: "0.1.0"
        // Built-in service keys: local.properties on your computer, or the STADIA_API_KEY / TFL_APP_KEY
        // environment variables (the GitHub workflow takes them from secrets). Users never need their own.
        buildConfigField("String", "STADIA_API_KEY", "\"${localProps.getProperty("stadia.apiKey") ?: System.getenv("STADIA_API_KEY").orEmpty()}\"")
        buildConfigField("String", "TFL_APP_KEY", "\"${localProps.getProperty("tfl.appKey") ?: System.getenv("TFL_APP_KEY").orEmpty()}\"")
        // Transit outside London (Transitous). A switch to turn it off in a build without code changes.
        buildConfigField("boolean", "TRANSIT_OUTSIDE_LONDON", "true")
        // True in the Play Store build (set by its product flavor): hides the key fields in Settings.
        buildConfigField("boolean", "STORE_BUILD", "false")
    }

    // Two versions of the app from one codebase:
    // - personal: yours, with everything. Installs as app.waypoint and updates from GitHub.
    // - play: the Google Play version. It leaves out what Play doesn't allow (the WhatsApp
    //   accessibility service, updating itself from GitHub, the call diagnostics) and has its own
    //   app ID, so both can sit on one phone.
    flavorDimensions += "store"
    productFlavors {
        create("personal") {
            dimension = "store"
            isDefault = true
            buildConfigField("boolean", "STORE_BUILD", "false")
        }
        create("play") {
            dimension = "store"
            // The Play listing's ID. It can't change once the app is published.
            applicationId = "app.waypoint.maps"
            buildConfigField("boolean", "STORE_BUILD", "true")
        }
    }

    // One APK per CPU: arm64-v8a for phones, x86_64 for the emulator. Keeps each APK about half the size.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "x86_64")
            isUniversalApk = false
        }
    }

    // Release APKs are signed with your own key when WAYPOINT_KEYSTORE points at it and
    // WAYPOINT_KEYSTORE_PASSWORD unlocks it (the GitHub workflow takes both from secrets), so every
    // new version installs over the previous one.
    val releaseKeystore = System.getenv("WAYPOINT_KEYSTORE")?.let { file(it) }?.takeIf { it.exists() }
    signingConfigs {
        if (releaseKeystore != null) {
            val password = System.getenv("WAYPOINT_KEYSTORE_PASSWORD")
                ?: throw GradleException("WAYPOINT_KEYSTORE is set but WAYPOINT_KEYSTORE_PASSWORD isn't")
            create("waypoint") {
                storeFile = releaseKeystore
                storePassword = password
                keyAlias = System.getenv("WAYPOINT_KEY_ALIAS") ?: "waypoint"
                keyPassword = System.getenv("WAYPOINT_KEY_PASSWORD") ?: password
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".dev"
        }
        release {
            isMinifyEnabled = false
            // Your key in CI; otherwise this computer's debug key, which can't update the app on your phone.
            signingConfig = signingConfigs.findByName("waypoint") ?: signingConfigs.getByName("debug")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // Ferrostar needs java.time desugaring on older Android versions.
        isCoreLibraryDesugaringEnabled = true
    }

    packaging {
        resources {
            excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/versions/9/OSGI-INF/MANIFEST.MF")
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
        // Robolectric screenshot tests render the real Compose screens on the JVM.
        unitTests.isIncludeAndroidResources = true
        // Several test classes at once: the suite takes a fraction of the time.
        unitTests.all { it.maxParallelForks = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(1, 3) }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        optIn.addAll(
            "androidx.compose.material3.ExperimentalMaterial3Api",
            "androidx.compose.foundation.layout.ExperimentalLayoutApi",
            "kotlin.time.ExperimentalTime",
        )
    }
}

dependencies {
    implementation(project(":providers"))

    // Navigation: Ferrostar (turn-by-turn, Android Auto) + MapLibre (OpenFreeMap tiles).
    implementation(libs.ferrostar.core)
    implementation(libs.ferrostar.ui.compose)
    implementation(libs.ferrostar.ui.maplibre)
    implementation(libs.ferrostar.ui.formatters)
    implementation(libs.ferrostar.car.app)
    implementation(libs.ferrostar.ui.maplibre.car.app)
    implementation(libs.maplibre.compose)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.navigation.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.car.app)
    implementation(libs.androidx.car.app.projected)
    implementation(libs.androidx.media)
    implementation(libs.kotlinx.coroutines.android)

    coreLibraryDesugaring(libs.desugar.jdk.libs)

    testImplementation(libs.junit)
    testImplementation(kotlin("test"))
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
