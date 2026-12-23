import java.util.Properties

plugins {
    id("com.android.application")
}

// The signing key lives outside the repository; see README.md.
val signingFile = File(System.getProperty("user.home"), ".android-keys/nubia-fix-ipv6/keystore.properties")
val signing = Properties().apply {
    if (signingFile.exists()) signingFile.inputStream().use { load(it) }
}

android {
    namespace = "dev.memphyz.ipv6guard"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.memphyz.ipv6guard"
        minSdk = 34
        targetSdk = 36
        versionCode = 6
        versionName = "0.2.0"
    }

    signingConfigs {
        if (signingFile.exists()) {
            create("release") {
                storeFile = File(signingFile.parentFile, signing.getProperty("storeFile"))
                storePassword = signing.getProperty("storePassword")
                keyAlias = signing.getProperty("keyAlias")
                keyPassword = signing.getProperty("storePassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.findByName("release")
        }
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}
