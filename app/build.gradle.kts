plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.androidx.room)
    alias(libs.plugins.ksp)
}

room {
    schemaDirectory("$projectDir/schemas")
}

android {
    namespace = "cc.onsei.yogurt"
    compileSdk = libs.versions.androidSdk.get().toInt()
    ndkVersion = libs.versions.ndk.get()
    externalNativeBuild.cmake {
        path = file("src/main/cpp/CMakeLists.txt")
        version = libs.versions.cmake.get()
    }

    defaultConfig {
        ndk.abiFilters += listOf("arm64-v8a", "x86_64")
        externalNativeBuild.cmake.arguments += listOf(
            "-DWHISPER_REV=${libs.versions.whisperCpp.get()}",
            "-DNCNN_RELEASE=${libs.versions.ncnn.get()}",
            "-DANDROID_STL=c++_static", "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON",
        )
        applicationId = "cc.onsei.yogurt"
        minSdk = 29
        targetSdk = libs.versions.androidSdk.get().toInt()
        val releaseVersion = providers.gradleProperty("yogurtVersion").getOrElse("0.1.6")
        require(releaseVersion.matches(Regex("""(0|[1-9]\d{0,2})(\.(0|[1-9]\d{0,2})){2}"""))) {
            "Expected a stable major.minor.patch version (each component 0–999)"
        }
        val (major, minor, patch) = releaseVersion.split('.').map(String::toInt)
        versionCode = major * 1_000_000 + minor * 1_000 + patch + 1
        versionName = releaseVersion

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Users can change the app language offline, including after a Play install.
    bundle.language.enableSplit = false

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        create("play") {
            initWith(getByName("release"))
            matchingFallbacks += "release"
        }
    }

    for (type in listOf("debug", "release")) {
        sourceSets.getByName("test" + type.replaceFirstChar(Char::uppercase)).kotlin.srcDir("src/githubTest/kotlin")
        sourceSets.getByName(type).apply {
            kotlin.srcDir("src/github/kotlin")
            res.directories.add("src/github/res")
            manifest.srcFile("src/github/AndroidManifest.xml")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }


    testOptions {
        unitTests {
            isReturnDefaultValues = true
        }
    }
}

dependencies {
    implementation(project(":whisper-i8mm"))
    // Core
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.kotlinx.coroutines.android)

    // Compose
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)
    implementation(libs.androidx.navigation.compose)

    // Media3 / ExoPlayer
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.session)
    implementation(libs.androidx.media3.ui)

    // Room
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    // DataStore
    implementation(libs.androidx.datastore.preferences)

    // WebKit
    implementation(libs.androidx.webkit)
    implementation(libs.androidx.documentfile)

    // Image loading
    implementation(libs.coil.compose)

    // Network
    implementation(libs.okhttp)

    // Testing
    testImplementation(libs.junit)
    testImplementation(libs.json)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.ui.test.junit4)
    debugImplementation(libs.androidx.ui.tooling)
    debugImplementation(libs.androidx.ui.test.manifest)
}
