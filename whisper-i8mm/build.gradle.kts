plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "cc.onsei.yogurt.whisper.i8mm"
    compileSdk = libs.versions.androidSdk.get().toInt()
    ndkVersion = libs.versions.ndk.get()
    defaultConfig {
        minSdk = 29
        ndk.abiFilters += "arm64-v8a"
        externalNativeBuild.cmake.arguments += listOf(
            "-DYOGURT_I8MM=ON", "-DWHISPER_REV=${libs.versions.whisperCpp.get()}",
            "-DANDROID_STL=c++_static", "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON",
        )
    }
    externalNativeBuild.cmake {
        path = rootProject.file("app/src/main/cpp/CMakeLists.txt")
        version = libs.versions.cmake.get()
    }
}
