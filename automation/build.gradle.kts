plugins {
    id("com.android.library")
}

android {
    namespace = "com.lixh.device.automation"
    compileSdk = 36

    defaultConfig {
        minSdk = 26
    }
}

dependencies {
    implementation(project(":task-runtime"))
    implementation(project(":accessibility"))
    implementation(project(":vision"))
    implementation(project(":ocr"))
    testImplementation("junit:junit:4.13.2")
}
