plugins {
    id("com.android.application")
}

android {
    namespace = "dev.agentphone"
    compileSdk = 37

    defaultConfig {
        applicationId = "dev.agentphone"
        minSdk = 33
        targetSdk = 36
        versionCode = 16
        versionName = "0.12.1"
        // Real phones, plus the emulator.
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }
    buildTypes {
        release {
            // Same signature as earlier builds, so it installs over them. Losing this key means reinstalling.
            signingConfig = signingConfigs.getByName("debug")
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging {
        resources.excludes += setOf("META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/INDEX.LIST", "META-INF/io.netty.*")
    }
}

dependencies {
    implementation("com.anthropic:anthropic-java:3.27.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0") // The version the Anthropic library brings anyway.
    implementation("k2-fsa:sherpa-onnx-static-link-onnxruntime:2.0.4@aar")
    implementation("org.apache.commons:commons-compress:1.28.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
}
