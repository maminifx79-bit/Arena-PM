plugins {
    alias(libs.plugins.android.app)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}
android {
    namespace = "ir.avayekar"
    compileSdk = 36
    defaultConfig {
        applicationId = "ir.avayekar"
        minSdk = 28
        targetSdk = 36
        versionCode = 10000
        versionName = "1.0.0"
    }
    buildFeatures { compose = true }
    testOptions.unitTests.all {
        it.useJUnitPlatform()
        it.systemProperty("testData", rootProject.file("../test-data").absolutePath)
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
kotlin { jvmToolchain(17) }
dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material)
    implementation(libs.activity)
    testImplementation(libs.junit)
    testImplementation(libs.json)
    testRuntimeOnly(libs.launcher)
}
