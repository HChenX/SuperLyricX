plugins {
    alias(libs.plugins.android.library)
    `maven-publish`
}

android {
    namespace = "com.hchen.superlyricx.plugin.api"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        minSdk = 30
        consumerProguardFiles("consumer-rules.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    publishing {
        singleVariant("release") {
            withSourcesJar()
        }
    }

    testOptions {
        unitTests.all {
            it.useJUnitPlatform()
        }
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    compileOnly(libs.api)
    compileOnly(libs.dexkit)
    compileOnly(libs.hooktool.kt)
    compileOnly(libs.hooktool.xposed)
    implementation(libs.annotation)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.json)
    testRuntimeOnly(libs.junit.platform.launcher)
}

val publishVersion = providers.gradleProperty("VERSION")
    .orElse(providers.environmentVariable("VERSION"))
    .map { it.trim() }
    .filter { it.isNotEmpty() }
    .orElse("1.0.0")

publishing {
    publications {
        register<MavenPublication>("release") {
            groupId = "com.github.HChenX.SuperLyricX"
            artifactId = "plugin-api"
            version = publishVersion.get()

            afterEvaluate {
                from(components["release"])
            }

            pom {
                name.set("SuperLyricX Plugin API")
                description.set("Public plugin SDK contract for SuperLyricX (.slxp) plugins.")
                url.set("https://github.com/HChenX/SuperLyricX")
                licenses {
                    license {
                        name.set("GNU Lesser General Public License v2.1 or later")
                        url.set("https://www.gnu.org/licenses/old-licenses/lgpl-2.1.txt")
                        distribution.set("repo")
                    }
                }
            }
        }
    }
}
