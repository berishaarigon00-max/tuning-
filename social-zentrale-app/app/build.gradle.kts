plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.chaquo.python")
}

android {
    namespace = "de.socialzentrale"
    compileSdk = 34

    defaultConfig {
        applicationId = "de.socialzentrale"
        minSdk = 29
        targetSdk = 34
        versionCode = 1
        versionName = "0.3.0"
        ndk { abiFilters += listOf("arm64-v8a") } // Galaxy S22 und fast alle aktuellen Handys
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
}

// Der Python-Teil ist derselbe wie in der Laptop-Version (Ordner social-zentrale/agent).
val copyZentrale by tasks.registering(Sync::class) {
    from("../../social-zentrale/agent") { exclude("**/__pycache__/**") }
    into(layout.buildDirectory.dir("zentrale-py/agent"))
}
tasks.named("preBuild") { dependsOn(copyZentrale) }
tasks.matching { it.name.startsWith("merge") && it.name.endsWith("PythonSources") }.configureEach { dependsOn(copyZentrale) }

chaquopy {
    defaultConfig {
        version = "3.13"
        buildPython("python3")
        pip { install("certifi") }
        extractPackages("agent") // index.html muss als echte Datei lesbar sein
    }
    sourceSets {
        getByName("main") { srcDir(layout.buildDirectory.dir("zentrale-py")) }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
}
