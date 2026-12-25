import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

/** Reads a file that is not in Git. Returns no properties when it does not exist. */
fun localProperties(name: String) = Properties().apply {
    val content = providers.fileContents(rootProject.layout.projectDirectory.file(name)).asText.orNull
    if (content != null) load(content.reader())
}

val local = localProperties("local.properties")
val people: String = local.getProperty("weightsync.people", "")
val homeyAddress: String = local.getProperty("weightsync.homeyAddress", "")
val signing = localProperties("keystore.properties")

android {
    namespace = "com.jssdevops.weightsync"
    compileSdk = 37 // Needed by Compose and OkHttp. Behaviour on the phone follows targetSdk.

    defaultConfig {
        applicationId = "com.jssdevops.weightsync"
        minSdk = 34 // Health Connect is part of Android from this version.
        targetSdk = 36 // 37 enforces the local network permission, which the app does not request yet.
        versionCode = 5
        versionName = "1.1.1"
        buildConfigField("String", "PEOPLE", "\"$people\"")
        buildConfigField("String", "HOMEY_ADDRESS", "\"$homeyAddress\"")
    }

    signingConfigs {
        if (!signing.isEmpty) {
            create("release") {
                storeFile = rootProject.file(signing.getProperty("storeFile"))
                storePassword = signing.getProperty("storePassword")
                keyAlias = signing.getProperty("keyAlias")
                keyPassword = signing.getProperty("keyPassword")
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

    buildFeatures {
        buildConfig = true
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    lint {
        warningsAsErrors = false
        disable += listOf("GradleDependency", "NewerVersionAvailable", "OldTargetApi")
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.health.connect)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.work.runtime)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)

    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.robolectric)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
