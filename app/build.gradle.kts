import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val ndkVer = "28.2.13676358"
val minSdkVer = 26

android {
    namespace = "nz.hearbeam.app"
    compileSdk = 36
    ndkVersion = ndkVer

    defaultConfig {
        applicationId = "nz.hearbeam.app"
        minSdk = minSdkVer
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0-mvp"
        externalNativeBuild { cmake { arguments += listOf("-DANDROID_STL=none") } }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Signed with the debug key so the MVP APK is installable; replace for Play release.
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.31.6" } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
    sourceSets["main"].jniLibs.srcDir(layout.buildDirectory.dir("rustJniLibs"))
    // The DeepFilterNet3 model ships as assets/models/deepfilternet3.tgz (.tgz so AAPT doesn't gunzip it).
    androidResources { noCompress += "tgz" }
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "x86_64")
            isUniversalApk = false
        }
    }
    packaging { jniLibs { useLegacyPackaging = false } }
}

// ---- Build the DeepFilterNet3 Rust wrapper (native/hbdf) for each ABI ----
val sdkDir: String = run {
    val p = Properties()
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { p.load(it) }
    p.getProperty("sdk.dir") ?: System.getenv("ANDROID_HOME") ?: error("Set sdk.dir or ANDROID_HOME")
}
val rustAbis = mapOf("arm64-v8a" to "aarch64-linux-android", "x86_64" to "x86_64-linux-android")
val hbdfDir = rootProject.file("native/hbdf")

val cargoBuild = tasks.register("cargoBuildHbdf") {
    group = "build"
    description = "Cross-compiles the DeepFilterNet3 JNI library with cargo."
    inputs.dir(hbdfDir.resolve("src"))
    inputs.file(hbdfDir.resolve("Cargo.toml"))
    inputs.dir(rootProject.file("third_party/libDF/src"))
    val outRoot = layout.buildDirectory.dir("rustJniLibs")
    outputs.dir(outRoot)
    doLast {
        val toolchain = "$sdkDir/ndk/$ndkVer/toolchains/llvm/prebuilt/linux-x86_64/bin"
        rustAbis.forEach { (abi, triple) ->
            val linker = "$toolchain/$triple$minSdkVer-clang"
            val envKey = triple.uppercase().replace('-', '_')
            providers.exec {
                workingDir = hbdfDir
                environment("CARGO_TARGET_${envKey}_LINKER", linker)
                environment("CC_${triple.replace('-', '_')}", linker)
                environment("AR_${triple.replace('-', '_')}", "$toolchain/llvm-ar")
                environment("RUSTFLAGS", "-C link-arg=-Wl,-z,max-page-size=16384")
                commandLine("cargo", "build", "--release", "--lib", "--target", triple)
            }.result.get().assertNormalExitValue()
            val so = hbdfDir.resolve("target/$triple/release/libhbdf.so")
            val dest = outRoot.get().dir(abi).asFile
            dest.mkdirs()
            so.copyTo(dest.resolve("libhbdf.so"), overwrite = true)
        }
    }
}
tasks.named("preBuild") { dependsOn(cargoBuild) }

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.12.00")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.compose.ui:ui-tooling-preview")

    testImplementation("junit:junit:4.13.2")
}
