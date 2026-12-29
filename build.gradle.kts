import org.gradle.api.tasks.compile.JavaCompile
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
}

subprojects {
    tasks.withType<JavaCompile>().configureEach {
        val xlint = if (
            JavaVersion.current().majorVersion.toInt() >= 23 &&
            (project.plugins.hasPlugin("com.android.application") || project.plugins.hasPlugin("com.android.library"))
        ) {
            "-Xlint:all,-classfile,-auxiliaryclass,-processing,-dangling-doc-comments"
        } else {
            "-Xlint:all,-classfile,-auxiliaryclass,-processing"
        }
        options.compilerArgs.addAll(listOf(xlint, "-Werror"))
    }
    tasks.withType<KotlinCompile>().configureEach {
        compilerOptions {
            allWarningsAsErrors.set(true)
        }
    }
}

apply(from = "gradle/license-header.gradle.kts")
