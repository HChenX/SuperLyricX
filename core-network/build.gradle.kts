plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.hchen.superlyricx.network"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        minSdk = 30
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    testOptions {
        unitTests.all {
            it.useJUnitPlatform()
        }
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    api(project(":core-kernel"))
    api(project(":core-fingerprint"))
    implementation(libs.okhttp)
    implementation(libs.okhttp.brotli)
    implementation(libs.gson)
    implementation(libs.hooktool)
    implementation(libs.annotation)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.json)
    testRuntimeOnly(libs.junit.platform.launcher)
}
