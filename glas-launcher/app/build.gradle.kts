plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "de.glas.launcher"
    compileSdk = 34

    defaultConfig {
        applicationId = "de.glas.launcher"
        minSdk = 31 // Android 12+: Unschärfe-Effekte (Galaxy S22 und neuer)
        targetSdk = 34
        versionCode = 12
        versionName = "2.0.1"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    testOptions { unitTests.isIncludeAndroidResources = true }
}

dependencies {
    implementation("com.android.tools.build:apksig:8.5.2") // Symbol-Paket auf dem Handy signieren
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("org.json:json:20240303") // echtes org.json für Tests außerhalb von Android
}

// Robolectric lädt sein Android-Abbild (android-all-instrumented) aus diesem Ordner, falls vorhanden
tasks.withType<Test>().configureEach {
    val dir = layout.buildDirectory.dir("robolectric-jars").get().asFile
    if (dir.isDirectory) {
        systemProperty("robolectric.offline", "true")
        systemProperty("robolectric.dependency.dir", dir.absolutePath)
    }
}
