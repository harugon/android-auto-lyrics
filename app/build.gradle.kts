plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "io.github.harugon.autolyrics"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "io.github.harugon.autolyrics"
        minSdk = 37
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
        val contact = providers.gradleProperty("autolyrics.contact").getOrElse("").trim()
        require(contact.none { it == '"' || it == '\\' || it.code !in 0x20..0x7e }) {
            "autolyrics.contactにはASCIIのURLまたは連絡先を指定してください"
        }
        buildConfigField("String", "CONTACT", "\"$contact\"")
        // 車に接続中の歌詞表示を試せるビルドか。配布するビルドでは有効にしない。
        buildConfigField("boolean", "CAR_LYRICS_TEST", "false")
    }

    buildTypes {
        debug {
            buildConfigField("boolean", "CAR_LYRICS_TEST", "true")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions.unitTests.isIncludeAndroidResources = true
}

dependencies {
    implementation(project(":core:playback"))
    implementation(project(":core:storage"))
    implementation(libs.coroutines.android)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.glance.appwidget)
    implementation(libs.glance.material3)
    implementation(libs.remote.creation)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.glance.appwidget.testing)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
}
