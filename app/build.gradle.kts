import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    val properties = Properties()
    val localPropertiesFile = rootProject.file("local.properties")
    if (localPropertiesFile.exists()) {
        localPropertiesFile.inputStream().use { properties.load(it) }
    }

    val signingKeys = listOf("keyStoreFile", "keyStorePassword", "keyAlias", "keyAliasPassword")
    val hasReleaseSigning = signingKeys.all { !properties.getProperty(it).isNullOrBlank() }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(properties.getProperty("keyStoreFile"))
                storePassword = properties.getProperty("keyStorePassword")
                keyAlias = properties.getProperty("keyAlias")
                keyPassword = properties.getProperty("keyAliasPassword")
                enableV1Signing = false
                enableV2Signing = true
                enableV3Signing = true
                enableV4Signing = true
            }
        }
    }

    namespace = "com.hchen.superlyricx"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "com.hchen.superlyricx"
        minSdk = 30
        targetSdk = 37
        versionCode = 100
        versionName = "1.0.0"

        ndk {
            @Suppress("ChromeOsAbiSupport")
            abiFilters.add("arm64-v8a")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = if (hasReleaseSigning) signingConfigs.getByName("release") else null
        }

        debug {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    androidResources {
        generateLocaleConfig = true
        localeFilters.addAll(listOf("zh-rCN", "zh-rHK", "zh-rTW"))
        ignoreAssetsPatterns.addAll(listOf("PublicSuffixDatabase.list", "baseline.prof", "baseline.profm"))
    }

    packaging {
        resources {
            excludes += listOf(
                "/DebugProbesKt.bin",
                "/kotlin/**",
                "assets/dexopt/baseline.prof",
                "assets/dexopt/baseline.profm",
                "META-INF/version-control-info.textproto",
            )
        }
    }

    lint {
        abortOnError = true
        checkReleaseBuilds = true
        warningsAsErrors = true
        disable += listOf("IconLocation", "AndroidGradlePluginVersion")
    }

    testOptions {
        unitTests.all {
            it.useJUnitPlatform()
        }
        unitTests.isReturnDefaultValues = true
    }
}

androidComponents {
    onVariants(selector()) { variant ->
        val buildType = variant.buildType
        variant.outputs.forEach { output ->
            val vName = output.versionName.get()
            val vCode = output.versionCode.get()
            (output as? com.android.build.api.variant.impl.VariantOutputImpl)?.outputFileName?.set(
                "SuperLyricX-v${vName}-${vCode}-${buildType}.apk"
            )
        }
    }
}

dependencies {
    implementation(libs.appcompat)
    implementation(libs.annotation)

    implementation(platform(libs.compose.bom))
    implementation(libs.foundation.android)
    implementation(libs.activity.compose)
    implementation(libs.ui.graphics)
    implementation(libs.lifecycle.viewmodel.ktx)

    implementation(libs.miuix.core.android)
    implementation(libs.miuix.ui.android)
    implementation(libs.miuix.preference.android)
    implementation(libs.miuix.blur.android)
    implementation(libs.miuix.glass.android)
    implementation(libs.miuix.icons.symbol.android)
    implementation(libs.miuix.material.android)
    implementation(libs.miuix.squircle.android)

    compileOnly(libs.api)
    implementation(libs.service)
    implementation(libs.hooktool.kt)
    implementation(libs.hooktool.xposed)
    implementation(libs.hooktool.utils)
    implementation(libs.superlyricapi)
    implementation(libs.xxpermissions)
    implementation(libs.mmkv)
    implementation(libs.okhttp)

    implementation(project(":core-kernel"))
    implementation(project(":core-fingerprint"))
    implementation(project(":core-network"))
    implementation(project(":core-audio"))
    implementation(project(":core-plugin"))
    implementation(project(":core-service"))

    testImplementation(libs.api)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}
