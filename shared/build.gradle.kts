import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidLibrary)
    kotlin("plugin.serialization") version "2.1.10"
}

kotlin {
    androidTarget {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_11)
        }
    }

    listOf(
        iosArm64(),
        iosSimulatorArm64()
    ).forEach { iosTarget ->
        iosTarget.binaries.framework {
            baseName = "shared"
            isStatic = true
        }
    }


    sourceSets {
        commonMain.dependencies {
            val koin_version ="4.0.0"
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0")
            implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.6.0")
            implementation("io.insert-koin:koin-core:${koin_version}")
            implementation(libs.socketio)
        }

        commonTest.dependencies{      implementation(libs.kotlin.test)}

        androidMain.dependencies {
            val koin_version ="4.0.0"
            implementation("com.squareup.moshi:moshi:1.15.0")
            implementation("com.squareup.moshi:moshi-kotlin:1.15.0")
            implementation("io.insert-koin:koin-core:3.5.6")
            implementation("io.insert-koin:koin-android:${koin_version}")
            implementation(libs.socketio)
        }

    }
}

android {
    namespace = "com.tqd.streamnow.shared"
    compileSdk = libs.versions.android.compileSdk.get().toInt()
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    defaultConfig {
        minSdk = libs.versions.android.minSdk.get().toInt()
    }
}
