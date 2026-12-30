import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// The release key lives outside the repo (docs/RELEASING.md): ~/.lumen-keys/keystore.properties, or the file named by
// -Plumen.signing=<path>. Without it a release build is signed with the debug key and can't update a real install.
val releaseSigning: Properties? = providers.gradleProperty("lumen.signing")
    .orElse(providers.systemProperty("user.home").map { "$it/.lumen-keys/keystore.properties" })
    .get()
    .let(::file)
    .takeIf { it.isFile }
    ?.let { f -> Properties().apply { f.inputStream().use { load(it) } } }

android {
    namespace = "dev.odinportal.lumen.home"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "dev.odinportal.lumen.home"
        minSdk = 33
        targetSdk = 35
        versionCode = 5
        versionName = "2.1.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // the deployed artwork server (server/art-proxy), e.g. -Plumen.artServerUrl=https://lumen-art.<account>.workers.dev;
        // empty = off until the user sets one in Settings
        val artServerUrl = providers.gradleProperty("lumen.artServerUrl").getOrElse("").trim()
        require(artServerUrl.isEmpty() || Regex("^https://[A-Za-z0-9.-]+(:[0-9]{1,5})?(/[A-Za-z0-9._~/-]*)?$").matches(artServerUrl)) {
            "lumen.artServerUrl must be an https:// address"
        }
        buildConfigField("String", "ART_SERVER_URL", "\"$artServerUrl\"")
        // the deployed game-info relay (server/game-info: IGDB via Playnite's service, RAWG fallback behind a Worker secret), e.g.
        // -Plumen.gameInfoServerUrl=https://lumen-game-info.<account>.workers.dev; empty = no game info outside Steam
        val gameInfoServerUrl = providers.gradleProperty("lumen.gameInfoServerUrl").getOrElse("").trim()
        require(gameInfoServerUrl.isEmpty() || Regex("^https://[A-Za-z0-9.-]+(:[0-9]{1,5})?(/[A-Za-z0-9._~/-]*)?$").matches(gameInfoServerUrl)) {
            "lumen.gameInfoServerUrl must be an https:// address"
        }
        buildConfigField("String", "GAME_INFO_SERVER_URL", "\"$gameInfoServerUrl\"")
    }

    signingConfigs {
        if (releaseSigning != null) {
            create("lumenRelease") {
                storeFile = file(releaseSigning.getProperty("storeFile"))
                storePassword = releaseSigning.getProperty("storePassword")
                keyAlias = releaseSigning.getProperty("keyAlias")
                keyPassword = releaseSigning.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".dev"
            // LumenDo: the fork build's run number, so an app store (Obtainium) sees each build as newer
            versionNameSuffix = "-dev" + (providers.gradleProperty("lumenDoBuild").orNull?.let { ".$it" } ?: "")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("lumenRelease") ?: signingConfigs.getByName("debug")
        }
        // LumenDo: what Obtainium installs. Release's R8 and no debugging (a debug build runs Compose several times
        // slower: the home stuttered on L1 / R1, user 2026-12-13), with debug's app id, version suffix and the stable debug
        // key, so it installs over the earlier debug builds and keeps their data.
        create("fork") {
            initWith(getByName("release"))
            applicationIdSuffix = ".dev"
            versionNameSuffix = "-dev" + (providers.gradleProperty("lumenDoBuild").orNull?.let { ".$it" } ?: "")
            matchingFallbacks += listOf("release")
            isDebuggable = false
            signingConfig = signingConfigs.getByName("debug")
        }
        create("benchmark") {
            initWith(getByName("release"))
            applicationIdSuffix = ".bench"
            matchingFallbacks += listOf("release")
            isDebuggable = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // LumenDo: the controller seat is a program, unpacked at install so it can be run
    packaging {
        jniLibs.useLegacyPackaging = true
    }

    androidResources {
        noCompress += listOf("wav", "ogg")
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":privileged"))

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.foundation)
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.coroutines.android)
    implementation(libs.coil.compose)
    implementation(libs.coil.gif)
    implementation(libs.haze)
    implementation(libs.haze.blur)
    implementation(libs.profileinstaller)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.exoplayer.dash)
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.media3.datasource)
    implementation(libs.media3.ui.compose)
    implementation(libs.zxing.core)
    // LumenDo: the Google sign-in for saves on Google Drive
    implementation(libs.play.services.auth)
    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.compose.ui.test.manifest)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.coroutines.test)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
}
