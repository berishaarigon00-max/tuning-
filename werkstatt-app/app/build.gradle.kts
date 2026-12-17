import java.util.Properties

plugins { id("com.android.application") }

// Upload-Schlüssel: keystore.properties (nicht im Git) mit storeFile, storePassword, keyAlias, keyPassword
val keyProps = Properties().apply {
    val f = rootProject.file("keystore.properties"); if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "de.werkstattidle.app"
    compileSdk = 36
    defaultConfig {
        applicationId = "de.werkstattidle.app"
        minSdk = 24
        targetSdk = 36
        versionCode = 2
        versionName = "1.1"
    }
    signingConfigs {
        if (keyProps.isNotEmpty()) create("upload") {
            storeFile = rootProject.file(keyProps.getProperty("storeFile"))
            storePassword = keyProps.getProperty("storePassword")
            keyAlias = keyProps.getProperty("keyAlias")
            keyPassword = keyProps.getProperty("keyPassword")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (keyProps.isNotEmpty()) signingConfig = signingConfigs.getByName("upload")
        }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}

// Das Spiel (werkstatt-idle/dist/app) wird vor jedem Build in die App kopiert.
val copyGame by tasks.registering(Copy::class) {
    from(rootProject.file("../werkstatt-idle/dist/app"))
    into(layout.projectDirectory.dir("src/main/assets"))
}
tasks.named("preBuild") { dependsOn(copyGame) }

dependencies {
    implementation("com.android.billingclient:billing:8.3.0")
}
