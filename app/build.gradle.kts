plugins {
    id("com.android.application")
}

android {
    namespace = "com.lixh.device"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.lixh.device"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
    }
}

dependencies {
    implementation(project(":device-core"))
    implementation(project(":capability"))
    implementation(project(":accessibility"))
    implementation(project(":vision"))
    implementation(project(":ocr"))
    implementation(project(":automation"))
    implementation(project(":task-runtime"))
    implementation(project(":shizuku"))
}
