plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.kapt) apply false
    alias(libs.plugins.hilt.android) apply false
}

// Chạy Detekt bằng CLI với classpath riêng để không kéo thêm plugin vào build Android.
val detektCli: Configuration by configurations.creating {
    isCanBeConsumed = false
}

dependencies {
    // Bản "all" đã gộp sẵn mọi thư viện Detekt cần.
    detektCli(variantOf(libs.detekt.cli) { classifier("all") }) { isTransitive = false }
}

tasks.register<JavaExec>("detekt") {
    group = "verification"
    description = "Chặn khối catch rỗng trong mã Kotlin của mọi module."
    classpath = detektCli
    mainClass.set("io.gitlab.arturbosch.detekt.cli.Main")
    val sources = subprojects.map { it.file("src/main") }.filter { it.isDirectory }
    args(
        "--input", sources.joinToString(","),
        "--config", file("config/detekt/detekt.yml").path,
        "--jvm-target", "17",
    )
}
