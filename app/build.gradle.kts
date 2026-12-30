import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Firebaseの設定ファイルは公開リポジトリに置かない。なくてもビルドでき、その場合Firebaseの機能は動かない。
if (file("google-services.json").exists()) {
    apply(plugin = libs.plugins.google.services.get().pluginId)
    apply(plugin = libs.plugins.firebase.crashlytics.get().pluginId)
    // carNavはapplicationIdSuffixにより別IDになるため、google-services.jsonに未登録でもビルドできるよう除外する。
    tasks.configureEach {
        if (name.contains("CarNav", ignoreCase = true) &&
            (name.contains("GoogleServices") || name.contains("Crashlytics"))
        ) {
            enabled = false
        }
    }
}

val signingStore = providers.environmentVariable("SIGNING_STORE_FILE")

val localProperties = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}
val givenUpdateBaseUrl: String = (
    localProperties.getProperty("update.baseUrl")
        ?: providers.environmentVariable("AUTOLYRICS_UPDATE_BASE_URL").orNull
        ?: ""
).trim()
// 独自アップデータ（:updater）をアプリに入れるか。配信サーバーのURLを渡したときだけ入れる（-Pautolyrics.updater=true/false でも選べる）。
// 入れなければ、処理も権限（REQUEST_INSTALL_PACKAGES など）もアプリに残らない。Google Play 向けビルドは必ず false で作る。
val updaterEnabled: Boolean = providers.gradleProperty("autolyrics.updater").orNull?.toBoolean()
    ?: givenUpdateBaseUrl.isNotEmpty()
val updateBaseUrl: String = if (updaterEnabled) givenUpdateBaseUrl else ""
require(updateBaseUrl.isEmpty() || updateBaseUrl.startsWith("https://")) {
    "update.baseUrl / AUTOLYRICS_UPDATE_BASE_URL には https:// で始まるURLを指定してください"
}
require(updateBaseUrl.none { it == '"' || it == '\\' }) {
    "update.baseUrl / AUTOLYRICS_UPDATE_BASE_URL に引用符やバックスラッシュは使えません"
}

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
        // 独自アップデータの配信先。URLが空または -Pautolyrics.updater=false のビルドでは動かない。
        buildConfigField("String", "UPDATE_BASE_URL", "\"$updateBaseUrl\"")
        buildConfigField("String", "UPDATE_APP_ID", "\"autolyrics\"")
        // 車に接続中の歌詞表示を試せるビルドか。配布するビルドでは有効にしない。
        buildConfigField("boolean", "CAR_LYRICS_TEST", "false")
        // Firebase App Distributionの更新確認を組み込んだビルドか。Google Playの規約により、公開版には入れない。
        buildConfigField("boolean", "IN_APP_UPDATE", "false")
        // Firebaseの初期化を有効にするか。applicationIdが異なるcarNavでは無効化する。
        buildConfigField("boolean", "FIREBASE_ENABLED", "true")
        // 車載画面に歌詞を出すナビ版か。スマートフォン側は操作だけの画面にする。
        buildConfigField("boolean", "NAV_APP", "false")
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

    flavorDimensions += "carMode"
    productFlavors {
        // 停車中のゲーム枠としてAndroid Autoに表示する現行版。
        create("carGame") {
            dimension = "carMode"
            isDefault = true
        }
        // 走行中も表示できるNavigation SurfaceCallback枠として共存させる別アプリ版。
        create("carNav") {
            dimension = "carMode"
            applicationIdSuffix = ".nav"
            buildConfigField("boolean", "CAR_LYRICS_TEST", "true")
            buildConfigField("boolean", "FIREBASE_ENABLED", "false")
            buildConfigField("boolean", "NAV_APP", "true")
        }
    }

    sourceSets {
        getByName("main") {
            kotlin.directories += if (updaterEnabled) "src/updater/kotlin" else "src/noupdater/kotlin"
            if (updaterEnabled) res.directories += "src/updater/res"
        }
        for (name in listOf("carGameDebug", "carGameBeta")) {
            maybeCreate(name).apply {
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
    if (updaterEnabled) implementation(project(":updater"))
    implementation(libs.coroutines.android)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.palette)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.glance.appwidget)
    implementation(libs.glance.material3)
    implementation(libs.remote.creation)
    "carNavImplementation"(libs.car.app)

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
    "testCarNavImplementation"(libs.car.app.testing)
}

// firebase-appdistribution の実装は REQUEST_INSTALL_PACKAGES を含むため、Google Play 向けの carNav からは除外する。
configurations.configureEach {
    if (name.startsWith("carNav", ignoreCase = true)) {
        exclude(group = "com.google.firebase", module = "firebase-appdistribution")
    }
}
