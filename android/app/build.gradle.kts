plugins {
    alias(libs.plugins.android.app)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}
android {
    namespace = "ir.avayekar"
    sourceSets.getByName("androidTest").assets.srcDir(rootProject.file("schemas"))
    compileSdk = 36
    defaultConfig {
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        applicationId = "ir.avayekar"
        minSdk = 28
        targetSdk = 36
        resourceConfigurations += listOf("fa", "en")
        versionCode = 10000
        versionName = "1.0.0"
    }
    val signingFile = System.getenv("AVAYE_SIGNING_FILE")
    if (signingFile != null) {
        signingConfigs.create("production") {
            storeFile = file(signingFile)
            storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("ANDROID_KEY_ALIAS")
            keyPassword = System.getenv("ANDROID_KEY_PASSWORD")
        }
    }
    val previewStore = System.getenv("AVAYE_PREVIEW_STORE")
    if (previewStore != null) {
        signingConfigs.create("trial") {
            storeFile = file(previewStore)
            storePassword = System.getenv("AVAYE_PREVIEW_PASSWORD")
            keyAlias = "trial"
            keyPassword = storePassword
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (signingFile != null) signingConfig = signingConfigs.getByName("production")
        }
        create("preview") {
            initWith(getByName("release"))
            applicationIdSuffix = ".rc2"
            versionNameSuffix = "-rc.2"
            isDebuggable = false
            matchingFallbacks += listOf("release")
            signingConfig = signingConfigs.findByName("trial")
        }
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
    implementation(libs.work)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.icons)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.android.test)
    androidTestImplementation(libs.compose.test)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material)
    implementation(libs.activity)
    testImplementation(libs.junit)
    testImplementation(libs.json)
    testRuntimeOnly(libs.launcher)
}
ksp { arg("room.schemaLocation", rootProject.file("schemas").absolutePath) }
