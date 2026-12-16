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
    implementation(project(":vision"))
    testImplementation("junit:junit:4.13.2")
}
