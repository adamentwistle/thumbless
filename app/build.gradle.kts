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
        versionCode = 4
        versionName = "0.4"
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
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
}
