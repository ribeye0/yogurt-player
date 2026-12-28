plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.androidx.room)
    alias(libs.plugins.ksp)
}

room {
    schemaDirectory("$projectDir/schemas")
}

val releaseName = providers.gradleProperty("yogurtReleaseName").get()
val releaseSequence = providers.gradleProperty("yogurtReleaseSequence").get().toInt()
require(releaseSequence in 1..209_999_999) { "The Play version code must not exceed 2,100,000,000." }
val githubCode = releaseSequence * 10
val playCode = githubCode + 1
val previousUploadedCode = providers.gradleProperty("yogurtPreviousUploadedCode").get().toInt()
require(githubCode > previousUploadedCode) { "Advance yogurtReleaseSequence beyond the previous Play upload." }
require(!providers.gradleProperty("yogurtReleaseCode").isPresent) {
    "Use yogurtReleaseSequence instead of overriding yogurtReleaseCode. The Play code is derived automatically."
}
val isolatedDeviceTest = providers.gradleProperty("yogurtIsolatedDeviceTest").orNull == "true"

val internalSampleAssets = providers.gradleProperty("yogurtInternalSampleAssets").orNull?.let(::file)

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
            "-DLIBARCHIVE_VERSION=${libs.versions.libarchive.get()}",
            "-DANDROID_STL=c++_static", "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON",
        )
        applicationId = "cc.onsei.yogurt"
        minSdk = 29
        targetSdk = libs.versions.androidSdk.get().toInt()
        val releaseVersion = providers.gradleProperty("yogurtVersion").getOrElse(releaseName)
        require(releaseVersion == releaseName) { "Release tag must match yogurtReleaseName in gradle.properties" }
        require(releaseVersion.matches(Regex("""(0|[1-9]\d{0,2})(\.(0|[1-9]\d{0,2})){2}"""))) {
            "Expected a stable major.minor.patch version (each component 0–999)"
        }
        versionCode = githubCode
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
        if (isolatedDeviceTest) {
            // Run device tests alongside an existing personal library.
            getByName("debug") { applicationIdSuffix = ".benchmark" }
        }
        create("play") {
            initWith(getByName("release"))
            matchingFallbacks += "release"
        }
        if (internalSampleAssets != null) {
            create("playInternal") {
                initWith(getByName("play"))
                matchingFallbacks += "release"
            }
        }
    }

    internalSampleAssets?.let { directory ->
        // Package only curated test media. yt-dlp's info JSON can contain signed URLs.
        val videos = listOf("Rs4tUNZ-GhQ", "iFJKoWjtDMI", "2k3rl7Bx66o")
        val expected = videos.flatMap { listOf("samples/$it/audio.m4a", "samples/$it/cover.jpg") }.toSet()
        require(directory.walkTopDown().filter { it.isFile }.map { it.relativeTo(directory).invariantSeparatorsPath }.toSet() == expected) {
            "yogurtInternalSampleAssets must contain exactly the three sample audio.m4a and cover.jpg pairs."
        }
        sourceSets.getByName("playInternal").apply {
            kotlin.srcDir("src/play/kotlin")
            assets.directories.add(directory.path)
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

androidComponents {
    onVariants(selector().withBuildType("play")) { variant ->
        variant.outputs.forEach { it.versionCode.set(playCode) }
    }

    onVariants(selector().withBuildType("playInternal")) { variant ->
        val internalCode = providers.gradleProperty("yogurtPlayInternalVersionCode")
            .map { it.toInt() }
            .orNull ?: error("Specify a fresh -PyogurtPlayInternalVersionCode for this AAB")
        // Reserve the previous release's GitHub and Play codes even if Play has not shipped yet.
        val firstInternalCode = maxOf(previousUploadedCode + 1, githubCode - 8)
        require(internalCode in firstInternalCode until githubCode) {
            "Use an unused Play internal code from $firstInternalCode to ${githubCode - 1}."
        }
        variant.outputs.forEach { it.versionCode.set(internalCode) }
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
