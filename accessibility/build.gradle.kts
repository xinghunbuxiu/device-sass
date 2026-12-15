plugins {
    id("com.android.library")
}

android {
    namespace = "com.lixh.device.accessibility"
    compileSdk = 36

    defaultConfig {
        minSdk = 26
    }
}

dependencies {
    implementation(project(":capability"))
    testImplementation("junit:junit:4.13.2")
}
