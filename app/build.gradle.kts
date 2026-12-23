import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// The key for releases: from the environment on the build server, from keystore.properties (never in git) at home.
val signing = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
    mapOf("storeFile" to "KEYSTORE_FILE", "storePassword" to "KEYSTORE_PASSWORD", "keyAlias" to "KEY_ALIAS", "keyPassword" to "KEY_PASSWORD")
        .forEach { (key, name) -> System.getenv(name)?.takeIf { it.isNotEmpty() }?.let { setProperty(key, it) } }
}

/** Counts up with every push: ./gradlew -Pbuild=42 gives version 1.0.42. */
val build = providers.gradleProperty("build").map { it.toInt() }.getOrElse(1)

android {
    namespace = "com.riyadm.codeclyra"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    ndkVersion = "30.0.16248370"

    defaultConfig {
        applicationId = "com.riyadm.Codeclyra"
        minSdk = 24
        targetSdk = 37
        versionCode = build
        versionName = "1.0.$build"
        // Describes the newest release. Another address can be given to try out updates: -PupdateUrl=http://127.0.0.1:8000/update.json
        buildConfigField("String", "UPDATE_URL", "\"${providers.gradleProperty("updateUrl").getOrElse("https://github.com/riyadmondol2006/Codeclyra/releases/latest/download/update.json")}\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
        externalNativeBuild { cmake { arguments += "-DANDROID_STL=none" } }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "4.1.2"
        }
    }

    signingConfigs {
        if (signing.containsKey("storeFile")) create("release") {
            storeFile = rootProject.file(signing.getProperty("storeFile"))
            storePassword = signing.getProperty("storePassword")
            keyAlias = signing.getProperty("keyAlias")
            keyPassword = signing.getProperty("keyPassword")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    // One APK per CPU type plus a universal one.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = true
        }
    }

    packaging {
        // ffmpeg and ffprobe are executables shipped as lib*.so, so they must be extracted on install.
        jniLibs { useLegacyPackaging = true }
        resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    androidResources { generateLocaleConfig = true }

    lint { disable += setOf("MissingTranslation", "ExtraTranslation") }
}

dependencies {
    implementation(libs.androidx.core)
    implementation(libs.androidx.splash)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.compose)
    implementation(libs.androidx.lifecycle.viewmodel)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.lifecycle.nav3)
    implementation(libs.androidx.nav3.runtime)
    implementation(libs.androidx.nav3.ui)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.compose)
    implementation(libs.androidx.datastore)
    implementation(libs.androidx.documentfile)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.tooling.preview)
    debugImplementation(libs.compose.tooling)
    implementation(libs.kotlinx.serialization)
    implementation(libs.kotlinx.coroutines)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.runner)
}

// The tests write real videos, and /tmp is often small and shared.
tasks.withType<Test>().configureEach { doFirst { temporaryDir.mkdirs() }; systemProperty("java.io.tmpdir", temporaryDir.path) }
