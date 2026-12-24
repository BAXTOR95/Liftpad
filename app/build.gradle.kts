plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "io.baxtor.liftpad"
    compileSdk = 35
    testOptions.unitTests.isIncludeAndroidResources = true
    defaultConfig {
        applicationId = "io.baxtor.liftpad.lab"
        minSdk = 26
        targetSdk = 35
        versionCode = 22
        versionName = "0.11.0"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
}

tasks.withType<Test>().configureEach {
    System.getenv("LIFTPAD_ANDROID_JARS")?.let { systemProperty("robolectric.dependency.dir", it) }
    System.getenv("LIFTPAD_SCREENSHOTS")?.let { systemProperty("liftpad.screenshots", it) }
}
