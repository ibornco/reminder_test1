import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val keystoreProperties = Properties()
val keystorePropertiesFile = rootProject.file("keystore.properties")
if (keystorePropertiesFile.exists()) {
    keystorePropertiesFile.inputStream().use { keystoreProperties.load(it) }
}

// Environment variables (Codemagic secrets) win over Gradle properties, which win over keystore.properties.
val envOrGradle: (String, String) -> String? = { envName, gradleName ->
    System.getenv(envName)?.takeIf { it.isNotBlank() }
        ?: (findProperty(gradleName) as String?)?.takeIf { it.isNotBlank() }
}

val appId = envOrGradle("REMINDER_APPLICATION_ID", "reminderApplicationId") ?: "com.iborn.reminder"
val appVersionCode = envOrGradle("REMINDER_VERSION_CODE", "reminderVersionCode")?.toIntOrNull() ?: 15
val appVersionName = envOrGradle("REMINDER_VERSION_NAME", "reminderVersionName") ?: "3.0.1"

val releaseStorePath = envOrGradle("REMINDER_KEYSTORE_PATH", "reminderKeystorePath")
    ?: keystoreProperties.getProperty("storeFile")?.takeIf { it.isNotBlank() }
val releaseStorePassword = envOrGradle("REMINDER_STORE_PASSWORD", "reminderStorePassword")
    ?: keystoreProperties.getProperty("storePassword")?.takeIf { it.isNotBlank() }
val releaseKeyAlias = envOrGradle("REMINDER_KEY_ALIAS", "reminderKeyAlias")
    ?: keystoreProperties.getProperty("keyAlias")?.takeIf { it.isNotBlank() }
val releaseKeyPassword = envOrGradle("REMINDER_KEY_PASSWORD", "reminderKeyPassword")
    ?: keystoreProperties.getProperty("keyPassword")?.takeIf { it.isNotBlank() }

val hasReleaseSigning = listOf(
    releaseStorePath, releaseStorePassword, releaseKeyAlias, releaseKeyPassword
).all { it != null }

android {
    namespace = "com.iborn.reminder"
    compileSdk = 35

    defaultConfig {
        // Must match the package ID of the installed app, otherwise Android cannot update it.
        applicationId = appId
        minSdk = 26
        targetSdk = 34
        versionCode = appVersionCode
        versionName = appVersionName
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseStorePath!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                enableV1Signing = true
                enableV2Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        debug {
            // Local debug builds keep using the machine's debug key.
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    // Android System WebView renders the bundled offline HTML/CSS/JS.
}
