plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}

// Compile the same DLsite client as the Android app, using the JVM implementation of org.json.
kotlin.sourceSets.main {
    kotlin.srcDir(rootProject.file("app/src/main/java/cc/onsei/yogurt/dlsite/genres"))
}
dependencies {
    implementation(libs.okhttp)
    implementation(libs.json)
    implementation(libs.gson)
    testImplementation(libs.junit)
}

application { mainClass.set("UpdateBundledGenresKt") }
tasks.named<JavaExec>("run") {
    workingDir = rootProject.projectDir
}
