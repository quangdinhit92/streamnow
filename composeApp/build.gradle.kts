import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    kotlin("plugin.serialization") version "2.1.10"
}

kotlin {
    androidTarget {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_11)
        }
    }
    
    sourceSets {
        androidMain.dependencies {
            implementation(compose.preview)
            implementation(libs.androidx.activity.compose)

            // CameraX
            implementation("androidx.camera:camera-core:1.2.3")
            implementation("androidx.camera:camera-camera2:1.2.3")
            implementation("androidx.camera:camera-lifecycle:1.2.3")

            implementation("io.github.webrtc-sdk:android:125.6422.06.1")

            implementation("androidx.compose.material:material:1.5.1")
            implementation("com.squareup.moshi:moshi:1.15.0")  // Replace with the latest version
            implementation("com.squareup.moshi:moshi-kotlin:1.15.0")  // For Kotlin support
            implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.6.0")  // For Kotlin support

//            implementation("io.insert-koin:koin-androidx-viewmodel:3.5.6")
//            implementation("io.insert-koin:koin-androidx-compose:3.5.6")
            val koin_version ="4.0.0"
            implementation("io.insert-koin:koin-core:${koin_version}")
            implementation("io.insert-koin:koin-compose:${koin_version}")
            implementation("io.insert-koin:koin-compose-viewmodel:${koin_version}")
            implementation("io.insert-koin:koin-compose-viewmodel-navigation:${koin_version}")
            implementation("io.insert-koin:koin-android:${koin_version}")
            implementation(libs.socketio)

            implementation(files("libs/ffmpeg-kit-full-gpl-6.0-2.LTS.aar"))
            implementation(files("libs/smart-exception-common-0.2.1.jar"))
            implementation(files("libs/smart-exception-java-0.2.1.jar"))
        }
        commonMain.dependencies {
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.material3)
            implementation(compose.ui)
            implementation(compose.components.resources)
            implementation(compose.components.uiToolingPreview)
            implementation(libs.androidx.lifecycle.viewmodelCompose)
            implementation(libs.androidx.lifecycle.runtimeCompose)
            implementation(projects.shared)

//            implementation("io.socket:socket.io-client:2.0.0")
//            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0")

//            implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.6.0")
//            implementation("io.github.webrtc-sdk:android:125.6422.06.1")
//

        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
        }
    }
}

android {
    namespace = "com.tqd.streamnow"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "com.tqd.streamnow"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = 1
        versionName = "1.0"
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

}

dependencies {
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.activity)
    debugImplementation(compose.uiTooling)
}
