plugins {
    id("com.android.library")
}

android {
    namespace = "com.lixh.device.transport"
    compileSdk = 36

    defaultConfig {
        minSdk = 26
    }
}

dependencies {
    implementation(project(":task-runtime"))
    implementation("com.google.code.gson:gson:2.11.0")
    testImplementation("junit:junit:4.13.2")
}
