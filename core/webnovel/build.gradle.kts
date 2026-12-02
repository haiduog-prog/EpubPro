plugins {
    id("epubpro.android.library")
}

android {
    namespace = "com.epubpro.core.webnovel"
}

dependencies {
    implementation(libs.jsoup)
    implementation(libs.javax.inject)
    implementation(libs.kotlinx.coroutines.core)

    testImplementation(libs.junit4)
    testImplementation(libs.kotlinx.coroutines.test)
    // org.json trong android.jar chỉ là stub khi chạy unit test.
    testImplementation(libs.json)
    testImplementation(project(":core:epub"))
}
