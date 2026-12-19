import java.io.IOException
import java.security.MessageDigest
import java.net.URI
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

plugins {
    alias(libs.plugins.android.app)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}
// Release pipeline requests standalone installs per ABI, not dependent split APKs.
val perAbi = providers.gradleProperty("pmPerAbi").orNull == "true"
val supportedAbis = listOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64")

fun fileSha256(f: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    f.inputStream().buffered(65536).use { input ->
        val buf = ByteArray(65536)
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            digest.update(buf, 0, n)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

fun downloadVerified(urlStr: String, target: File, expectedSha256: String) {
    val tmp = target.resolveSibling("${target.name}.part")
    try {
        val url = URI(urlStr).toURL()
        for (attempt in 1..3) try {
            url.openConnection().apply { connectTimeout = 20000; readTimeout = 120000 }
                .getInputStream().use { src -> tmp.outputStream().use { src.copyTo(it) } }
            break
        } catch (e: IOException) { if (attempt == 3) throw e }
        check(fileSha256(tmp) == expectedSha256) { "Checksum mismatch for $urlStr" }
        tmp.copyTo(target, overwrite = true)
    } finally { tmp.delete() }
}

val sherpaAarFile = layout.buildDirectory.file("generated/libs/sherpa-onnx-static-link-onnxruntime-2.0.4.aar").get().asFile
val sherpaAarSha = "0a8a733aeec4da28f0a22375606ee1c7d8b9c7125babd707a9a0d4e3a3975087"
fun ensureSherpaAar(): File {
    if (sherpaAarFile.isFile && fileSha256(sherpaAarFile) == sherpaAarSha) return sherpaAarFile
    sherpaAarFile.parentFile.mkdirs()
    val envPath = providers.environmentVariable("PM_SHERPA_AAR").orNull?.let(::File)
    val cache = gradle.gradleUserHomeDir.resolve("caches/pm-models/sherpa-onnx-static-link-onnxruntime-2.0.4.aar")
    when {
        envPath != null && envPath.isFile && fileSha256(envPath) == sherpaAarSha -> envPath.copyTo(sherpaAarFile, overwrite = true)
        cache.isFile && fileSha256(cache) == sherpaAarSha -> cache.copyTo(sherpaAarFile, overwrite = true)
        else -> {
            check(!gradle.startParameter.isOffline) { "Set PM_SHERPA_AAR for a clean offline build" }
            cache.parentFile.mkdirs()
            downloadVerified(
                "https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.4/sherpa-onnx-static-link-onnxruntime-2.0.4.aar",
                cache,
                sherpaAarSha,
            )
            cache.copyTo(sherpaAarFile, overwrite = true)
        }
    }
    return sherpaAarFile
}

android {
    namespace = "ir.projectmanager"
    sourceSets.getByName("androidTest").assets.srcDir(rootProject.file("schemas"))
    compileSdk = 36
    // Ship a standalone APK. Let PackageInstaller extract only the device ABI.
    packaging {
        jniLibs { useLegacyPackaging = true }
        resources {
            excludes += listOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/*.version",
                "/META-INF/versions/**",
                "/DebugProbesKt.bin",
            )
        }
    }
    androidResources { noCompress += listOf("zip", "wav") }
    sourceSets.getByName("main").assets.srcDir(layout.buildDirectory.dir("generated/persian"))
    defaultConfig {
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        applicationId = "ir.projectmanager"
        minSdk = 28
        if (!perAbi) ndk { abiFilters += supportedAbis }
        targetSdk = 36
        resourceConfigurations += listOf("fa", "en")
        versionCode = 10000
        versionName = "1.0.0"
    }
    splits {
        abi {
            isEnable = perAbi
            reset()
            include(*supportedAbis.toTypedArray())
            isUniversalApk = false
        }
    }
    val signingFile = System.getenv("PM_SIGNING_FILE")
    if (signingFile != null) {
        signingConfigs.create("production") {
            enableV2Signing = true
            enableV3Signing = true
            storeFile = file(signingFile)
            storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("ANDROID_KEY_ALIAS")
            keyPassword = System.getenv("ANDROID_KEY_PASSWORD")
        }
    }
    val previewStore = System.getenv("PM_PREVIEW_STORE")
    if (previewStore != null) {
        signingConfigs.create("trial") {
            storeFile = file(previewStore)
            storePassword = System.getenv("PM_PREVIEW_PASSWORD")
            keyAlias = "trial"
            enableV2Signing = true
            enableV3Signing = true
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
            applicationIdSuffix = ".preview23"
            versionNameSuffix = "-preview.23"
            isDebuggable = false
            matchingFallbacks += listOf("release")
            signingConfig = signingConfigs.findByName("trial")
        }
    }
    buildFeatures { compose = true; buildConfig = true }
    testOptions.unitTests.all {
        it.useJUnitPlatform()
        it.systemProperty("testData", rootProject.file("../test-data").absolutePath)
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
androidComponents.onVariants(androidComponents.selector().withBuildType("preview")) { variant ->
    variant.outputs.forEach { it.versionCode.set(10022) }
}
kotlin { jvmToolchain(17) }
dependencies {
    implementation("com.alphacephei:vosk-android:0.3.75@aar")
    implementation("net.java.dev.jna:jna:5.18.1@aar")
    implementation(files(ensureSherpaAar()))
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

// Build-time dependency only. The phone never contacts a model server, even on first use.
val bundlePersian by tasks.registering {
    val archive = layout.buildDirectory.file("generated/persian/fa.zip").get().asFile
    val local = providers.environmentVariable("PM_FA_ZIP").orNull
    val offline = gradle.startParameter.isOffline
    val expected = "977cb5faa538f3a835ccfd35f5f6d8284b5c450b89c700b9bd4736b66536ad46"
    inputs.property("sha256", expected)
    outputs.file(archive)
    doLast {
        archive.parentFile.mkdirs()
        val tmp = archive.resolveSibling("fa.part")
        try {
            if (local != null) File(local).copyTo(tmp, overwrite = true)
            else {
                check(!offline) { "Set PM_FA_ZIP for a clean offline build" }
                val name = "vosk-" + "model-small-fa-0.42.zip"
                val url = URI("https://alphacephei.com/vosk/models/$name").toURL()
                for (attempt in 1..3) try {
                    url.openConnection().apply { connectTimeout = 20000; readTimeout = 90000 }
                        .getInputStream().use { src -> tmp.outputStream().use { src.copyTo(it) } }
                    break
                } catch (e: IOException) { if (attempt == 3) throw e }
            }
            check(fileSha256(tmp) == expected) { "Incorrect Persian model checksum" }
            tmp.copyTo(archive, overwrite = true)
        } finally { tmp.delete() }
    }
}

val bundleShenava by tasks.registering {
    val archive = layout.buildDirectory.file("generated/persian/shenava.zip").get().asFile
    val local = providers.environmentVariable("PM_SHENAVA_ZIP").orNull
    val offline = gradle.startParameter.isOffline
    val tarSha = "45847bbd09aa895770e94a1eedb0866e357b60679155ffd05dc21e480d5c4d3b"
    val modelSha = "9d487fc2aa8cdb742a6e2f000be4c25e6b620faf73c9a335fdb310cc7879182e"
    val tokensSha = "8e192963f6e666dfa5721e5cbd4710bc1ef592460a45f08cefc94b2db16a6954"
    val cachedZip = gradle.gradleUserHomeDir.resolve("caches/pm-models/shenava-l9-$modelSha.zip")
    inputs.property("modelSha", modelSha)
    inputs.property("tokensSha", tokensSha)
    outputs.file(archive)
    doLast {
        archive.parentFile.mkdirs()
        if (local != null && File(local).isFile) {
            File(local).copyTo(archive, overwrite = true)
            return@doLast
        }
        if (cachedZip.isFile) {
            cachedZip.copyTo(archive, overwrite = true)
            return@doLast
        }
        check(!offline) { "Set PM_SHENAVA_ZIP for a clean offline build" }
        val tmpTar = archive.resolveSibling("shenava.tar.bz2")
        val tmpDir = archive.resolveSibling("shenava-extract")
        val tmpZip = archive.resolveSibling("shenava.zip.part")
        try {
            downloadVerified(
                "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-nemo-ctc-fa-shenava-koochik-v1.0-non-streaming-int8-2026-06-26.tar.bz2",
                tmpTar,
                tarSha,
            )
            tmpDir.deleteRecursively()
            tmpDir.mkdirs()
            val proc = ProcessBuilder("tar", "-xjf", tmpTar.absolutePath, "-C", tmpDir.absolutePath)
                .redirectErrorStream(true).start()
            val tarOut = proc.inputStream.bufferedReader().readText()
            check(proc.waitFor() == 0) { "Failed to extract Shenava archive: $tarOut" }
            val modelFile = tmpDir.walkTopDown().first { it.isFile && it.name == "model.int8.onnx" }
            val tokensFile = tmpDir.walkTopDown().first { it.isFile && it.name == "tokens.txt" }
            check(fileSha256(modelFile) == modelSha) { "Incorrect Shenava model checksum" }
            check(fileSha256(tokensFile) == tokensSha) { "Incorrect Shenava tokens checksum" }
            ZipOutputStream(tmpZip.outputStream().buffered()).use { zos ->
                zos.setLevel(Deflater.BEST_COMPRESSION)
                listOf(modelFile, tokensFile).forEach { f ->
                    zos.putNextEntry(ZipEntry(f.name))
                    f.inputStream().buffered().use { it.copyTo(zos) }
                    zos.closeEntry()
                }
            }
            cachedZip.parentFile.mkdirs()
            tmpZip.copyTo(cachedZip, overwrite = true)
            tmpZip.copyTo(archive, overwrite = true)
        } finally {
            tmpTar.delete()
            tmpDir.deleteRecursively()
            tmpZip.delete()
        }
    }
}
tasks.named("preBuild") { dependsOn(bundlePersian, bundleShenava) }
