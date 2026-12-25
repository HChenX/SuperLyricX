plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.hchen.superlyricx.plugin"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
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
    api(project(":plugin-api"))
    implementation(project(":core-kernel"))
    implementation(project(":core-network"))

    compileOnly(libs.api)
    implementation(libs.dexkit)
    implementation(libs.okhttp)
    implementation(libs.annotation)
    implementation(libs.hooktool.utils)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.json)
    testRuntimeOnly(libs.junit.platform.launcher)
}
