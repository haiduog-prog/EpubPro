import java.io.FileInputStream
import java.util.Properties

plugins {
    id("epubpro.android.application")
    id("epubpro.android.compose")
    id("epubpro.android.hilt")
}

val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties()
if (keystorePropertiesFile.exists()) {
    keystoreProperties.load(FileInputStream(keystorePropertiesFile))
}

android {
    namespace = "com.epubpro.app"

    defaultConfig {
        applicationId = "com.epubpro.app"
        targetSdk = 34
        versionCode = 23
        versionName = "1.7.1"
    }

    // Tách APK theo kiến trúc để máy 64-bit (~25 MB) không phải gánh thư viện 32-bit (~16 MB) và ngược lại.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a")
            isUniversalApk = false
        }
    }

    signingConfigs {
        val sharedKeystore = rootProject.file("keystore/tester.jks")

        getByName("debug") {
            if (sharedKeystore.exists()) {
                storeFile = sharedKeystore
                storePassword = "epubpro_shared_key"
                keyAlias = "epubpro"
                keyPassword = "epubpro_shared_key"
            }
            enableV1Signing = true
            enableV2Signing = true
        }

        create("release") {
            val storeFileProp = keystoreProperties.getProperty("STORE_FILE")
            if (!storeFileProp.isNullOrEmpty()) {
                storeFile = file(storeFileProp)
                storePassword = keystoreProperties.getProperty("STORE_PASSWORD")
                keyAlias = keystoreProperties.getProperty("KEY_ALIAS")
                keyPassword = keystoreProperties.getProperty("KEY_PASSWORD")
            } else if (sharedKeystore.exists()) {
                storeFile = sharedKeystore
                storePassword = "epubpro_shared_key"
                keyAlias = "epubpro"
                keyPassword = "epubpro_shared_key"
            } else {
                val debugSigning = signingConfigs.getByName("debug")
                storeFile = debugSigning.storeFile
                storePassword = debugSigning.storePassword
                keyAlias = debugSigning.keyAlias
                keyPassword = debugSigning.keyPassword
            }
            enableV1Signing = true
            enableV2Signing = true
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("release")
        }
    }

    packaging {
        jniLibs {
            // sherpa-onnx (TTS) và onnxruntime-android (VietOCR) cùng mang libonnxruntime.so bản 1.27.0.
            pickFirsts += "lib/*/libonnxruntime.so"
        }
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = true
        // Quét cả các module app dùng, nên chỉ cần chạy :app:lintDebug và giữ một file baseline.
        checkDependencies = true
        // Chỉ ghi lỗi (Error/Fatal) có từ trước; cảnh báo không chặn build nên không đưa vào.
        // Lint tạo lại file sẽ ghi cả cảnh báo: xóa bớt, chỉ giữ lỗi đã xem.
        baseline = file("lint-baseline.xml")
    }
}

dependencies {
    implementation(project(":domain"))
    implementation(project(":core:common"))
    implementation(project(":core:designsystem"))
    implementation(project(":core:database"))
    implementation(project(":core:storage"))
    implementation(project(":core:security"))
    implementation(project(":core:book-converter"))
    implementation(project(":core:playback"))
    implementation(project(":core:ai"))

    implementation(project(":feature:library"))
    implementation(project(":feature:reader"))
    implementation(project(":feature:bookmark"))
    implementation(project(":feature:search"))
    implementation(project(":feature:profile"))
    implementation(project(":feature:bookbible"))
    implementation(project(":feature:comic"))
    implementation(project(":feature:browser"))
    implementation(project(":core:tts"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.media)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.androidx.hilt.work)
    implementation(libs.coil.compose)
    implementation(libs.okhttp)
    kapt(libs.androidx.hilt.compiler)

    testImplementation(libs.junit4)
    testImplementation(libs.mockito.core)
    testImplementation(libs.mockito.kotlin)
}
