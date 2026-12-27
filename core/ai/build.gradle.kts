plugins {
    id("epubpro.android.library")
    id("epubpro.android.hilt")
}

android {
    namespace = "com.epubpro.core.ai"
}

dependencies {
    implementation(project(":domain"))
    implementation(project(":core:storage"))

    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.jsoup)

    testImplementation(libs.junit4)
    // org.json trong android.jar chỉ là stub khi chạy unit test.
    testImplementation(libs.json)
}
