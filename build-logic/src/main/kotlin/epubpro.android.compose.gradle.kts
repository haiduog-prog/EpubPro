import com.android.build.gradle.LibraryExtension
import com.android.build.gradle.internal.dsl.BaseAppModuleExtension
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.withType
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

pluginManager.withPlugin("com.android.library") {
    extensions.configure<LibraryExtension> {
        buildFeatures {
            compose = true
        }
        composeOptions {
            kotlinCompilerExtensionVersion = "1.5.11"
        }
    }
}

// Báo cho Compose biết model của các module khác là bất biến, để composable nhận chúng được bỏ qua khi không đổi.
val stabilityConfig = rootProject.layout.projectDirectory.file("build-logic/compose-stability.conf").asFile
tasks.withType<KotlinCompile>().configureEach {
    inputs.file(stabilityConfig)
        .withPropertyName("composeStabilityConfig")
        .withPathSensitivity(PathSensitivity.NONE)
    compilerOptions.freeCompilerArgs.addAll(
        "-P",
        "plugin:androidx.compose.compiler.plugins.kotlin:stabilityConfigurationPath=$stabilityConfig"
    )
}

pluginManager.withPlugin("com.android.application") {
    extensions.configure<BaseAppModuleExtension> {
        buildFeatures {
            compose = true
        }
        composeOptions {
            kotlinCompilerExtensionVersion = "1.5.11"
        }
    }
}
