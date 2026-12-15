plugins {
    id("com.android.library")
}

android {
    namespace = "com.lixh.device.capability"
    compileSdk = 37

    defaultConfig {
        minSdk = 26
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}
