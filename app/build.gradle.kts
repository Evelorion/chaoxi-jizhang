import java.io.FileInputStream
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

val keystoreProperties = Properties()
val keystorePropertiesFile = listOf(
    rootProject.file("记账APP密钥/key.properties"),
    rootProject.file("ChaoxiRelease/key.properties"),
    rootProject.file("key.properties"),
).firstOrNull { it.exists() } ?: rootProject.file("记账APP密钥/key.properties")
if (keystorePropertiesFile.exists()) {
    val rawProps = keystorePropertiesFile.readText(Charsets.UTF_8).removePrefix("\uFEFF")
    keystoreProperties.load(rawProps.reader())
}

android {
    namespace = "com.aline.jier.jier"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.aline.jier.jier"
        minSdk = 26
        targetSdk = 36
        versionCode = 30902
        versionName = "3.9.2"

        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }

        externalNativeBuild {
            cmake {
                arguments += listOf("-DANDROID_STL=c++_shared")
            }
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        jniLibs {
            // Extract libggml-cpu-android_*.so to nativeLibraryDir so ggml_backend_load_all_from_path
            // can inspect HWCAP scores and load the optimal ARM64 SIMD backend at runtime.
            useLegacyPackaging = true
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
            optIn.add("androidx.compose.material3.ExperimentalMaterial3ExpressiveApi")
        }
    }

    signingConfigs {
        create("release") {
            val envStore = System.getenv("CHAOXI_KEYSTORE_FILE")?.takeIf { it.isNotBlank() }
            val propStore = (keystoreProperties["storeFile"] as? String)?.takeIf { it.isNotBlank() }
            val rawStore = envStore ?: propStore
            storeFile = rawStore?.let { path ->
                listOf(
                    keystorePropertiesFile.parentFile?.resolve(path),
                    file(path),
                    rootProject.file(path),
                ).firstOrNull { it != null && it.exists() } ?: file(path)
            }
            storePassword = System.getenv("CHAOXI_KEYSTORE_PASSWORD")?.takeIf { it.isNotBlank() }
                ?: (keystoreProperties["storePassword"] as String?)
            keyAlias = System.getenv("CHAOXI_KEY_ALIAS")?.takeIf { it.isNotBlank() }
                ?: (keystoreProperties["keyAlias"] as String?)
            keyPassword = System.getenv("CHAOXI_KEY_PASSWORD")?.takeIf { it.isNotBlank() }
                ?: (keystoreProperties["keyPassword"] as String?)
        }
        val projectDebugKeystore = file("../debug.keystore")
        if (projectDebugKeystore.exists()) {
            getByName("debug") {
                storeFile = projectDebugKeystore
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
    }

    buildTypes {
        release {
            val hasEnvSigning = !System.getenv("CHAOXI_KEYSTORE_FILE").isNullOrBlank()
            signingConfig = if (keystorePropertiesFile.exists() || hasEnvSigning) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    testOptions {
        unitTests {
            isReturnDefaultValues = true
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.fragment.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)
    debugImplementation(libs.androidx.ui.tooling)

    implementation(libs.androidx.biometric)
    implementation(libs.androidx.security.crypto)
    implementation(libs.androidx.documentfile)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.osmdroid.android)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.org.json)
}
