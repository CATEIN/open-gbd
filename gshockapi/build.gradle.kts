// Vendored copy of https://github.com/izivkov/GShockAPI (MIT, see LICENSE in this folder),
// taken at commit 7039913. Local changes are marked with "OpenGBD:" comments.
plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "org.avmedia.gshockapi.api"
    compileSdk = 36

    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    api(libs.kotlinx.coroutines.android)
    implementation(libs.nordic.ble)
    implementation(libs.timber)
    implementation(libs.gson)
}
