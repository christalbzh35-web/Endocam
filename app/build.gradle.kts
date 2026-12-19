plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "fr.chris.endocam"
    compileSdk = 34
    defaultConfig {
        applicationId = "fr.chris.endocam"
        minSdk = 24
        targetSdk = 33
        versionCode = 1
        versionName = "1.0"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("com.github.ernestp.AndroidUSBCamera:libausbc:3.6.0")
    implementation("com.github.ernestp.AndroidUSBCamera:libuvc:3.6.0")
}
configurations.all {
    resolutionStrategy.eachDependency {
        if (requested.group == "com.github.jiangdongguo") {
            useTarget("com.github.jiangdongguo.AndroidUSBCamera:${requested.name}:${requested.version}")
        }
    }
}
