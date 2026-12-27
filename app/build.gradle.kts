plugins {
    id("com.android.application")
}

val arm64Only = providers.gradleProperty("arm64Only")
    .map { it.equals("true", ignoreCase = true) }
    .orElse(false)

android {
    namespace = "dev.tqmane.apkanaly"
    compileSdk = 37

    defaultConfig {
        applicationId = "dev.tqmane.apkanaly"
        minSdk = 29
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        if (arm64Only.get()) {
            ndk {
                abiFilters.add("arm64-v8a")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    // Mandatory: libxposed API 102 and DexKit for dynamic symbol resolution.
    compileOnly("io.github.libxposed:api:102.0.0")
    implementation("org.luckypray:dexkit:2.3.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("io.github.libxposed:api:102.0.0")

    androidTestImplementation("io.github.libxposed:api:102.0.0")
    androidTestImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:core:1.6.1")
}
