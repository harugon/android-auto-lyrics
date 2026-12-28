plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Firebaseの設定ファイルは公開リポジトリに置かない。なくてもビルドでき、その場合Firebaseの機能は動かない。
if (file("google-services.json").exists()) {
    apply(plugin = libs.plugins.google.services.get().pluginId)
    apply(plugin = libs.plugins.firebase.crashlytics.get().pluginId)
}

val signingStore = providers.environmentVariable("SIGNING_STORE_FILE")

android {
    namespace = "com.harugon.autolyrics"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "com.harugon.autolyrics"
        minSdk = 37
        targetSdk = 37
        // mainへのマージごとに、CIが増えていく番号を渡す。
        val build = providers.gradleProperty("autolyrics.build").getOrElse("1").toInt()
        versionCode = build
        versionName = "0.2.$build"
        val contact = providers.gradleProperty("autolyrics.contact").getOrElse("").trim()
        require(contact.none { it == '"' || it == '\\' || it.code !in 0x20..0x7e }) {
            "autolyrics.contactにはASCIIのURLまたは連絡先を指定してください"
        }
        buildConfigField("String", "CONTACT", "\"$contact\"")
        // 車に接続中の歌詞表示を試せるビルドか。配布するビルドでは有効にしない。
        buildConfigField("boolean", "CAR_LYRICS_TEST", "false")
        // Firebase App Distributionの更新確認を組み込んだビルドか。Google Playの規約により、公開版には入れない。
        buildConfigField("boolean", "IN_APP_UPDATE", "false")
    }

    signingConfigs {
        if (signingStore.isPresent) {
            create("release") {
                storeFile = file(signingStore.get())
                storePassword = providers.environmentVariable("SIGNING_PASSWORD").get()
                keyAlias = "release"
                keyPassword = storePassword
            }
        }
    }

    buildTypes {
        debug {
            buildConfigField("boolean", "CAR_LYRICS_TEST", "true")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.findByName("release")
        }
        // mainへのマージでFirebase App Distributionに配信する版。車載のテスト機能と更新機能を含む。
        create("beta") {
            initWith(getByName("release"))
            matchingFallbacks += "release"
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
            buildConfigField("boolean", "CAR_LYRICS_TEST", "true")
            buildConfigField("boolean", "IN_APP_UPDATE", "true")
        }
    }

    sourceSets {
        for (name in listOf("debug", "beta")) {
            getByName(name) {
                manifest.srcFile("src/car/AndroidManifest.xml")
                kotlin.directories += "src/car/kotlin"
                res.directories += "src/car/res"
            }
        }
        for (name in listOf("beta", "release")) {
            getByName(name).kotlin.directories += "src/playIntegrity/kotlin"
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
    implementation(libs.palette)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.glance.appwidget)
    implementation(libs.glance.material3)
    implementation(libs.remote.creation)

    implementation(libs.okhttp)
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.analytics)
    implementation(libs.firebase.crashlytics)
    implementation(libs.firebase.config)
    implementation(libs.firebase.messaging)
    implementation(libs.firebase.perf)
    implementation(libs.firebase.inappmessaging.display)
    implementation(libs.firebase.appcheck)
    implementation(libs.firebase.appdistribution.api)
    debugImplementation(libs.firebase.appcheck.debug)
    releaseImplementation(libs.firebase.appcheck.playintegrity)
    "betaImplementation"(libs.firebase.appcheck.playintegrity)
    "betaImplementation"(libs.firebase.appdistribution)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.glance.appwidget.testing)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
}
