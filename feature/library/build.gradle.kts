plugins {
    id("epubpro.android.library")
    id("epubpro.android.compose")
    id("epubpro.android.hilt")
}

android {
    namespace = "com.epubpro.feature.library"

    // Bắt buộc khi bật tài nguyên cho unit test, vì :core:playback và :core:epub cần desugaring.
    compileOptions {
        isCoreLibraryDesugaringEnabled = true
    }

    testOptions {
        // Test giao diện chạy trên JVM bằng Robolectric nên cần chuỗi và theme thật.
        unitTests.isIncludeAndroidResources = true
    }
}

dependencies {
    coreLibraryDesugaring(libs.desugar.jdk.libs)

    implementation(project(":domain"))
    implementation(project(":core:common"))
    implementation(project(":core:designsystem"))
    implementation(project(":core:storage"))
    implementation(project(":core:book-converter"))
    implementation(project(":core:epub"))
    implementation(project(":core:webnovel"))
    implementation(project(":core:playback"))

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)

    implementation(libs.coil.compose)
    implementation(libs.androidx.work.runtime.ktx)
    // Màn hình quét tài liệu của Google Play services: tự cắt viền/nắn trang, không cần quyền camera.
    implementation(libs.mlkit.document.scanner)

    testImplementation(libs.junit4)
    testImplementation(libs.mockito.core)
    testImplementation(libs.mockito.kotlin)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.robolectric)
    // Khai báo Activity trống mà createComposeRule mở; chỉ có trong bản debug.
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
