import java.util.Properties

plugins {
    id("com.android.application")
}

// 서명 키는 저장소에 없다(.gitignore). 있으면 서명한 APK, 없으면(GitHub Actions) 서명 안 한 APK 가 나온다.
val signing = rootProject.file("keystore/keystore.properties").takeIf { it.exists() }
    ?.let { f -> Properties().apply { f.inputStream().use(::load) } }

android {
    namespace = "io.github.omokdie.mutecamera"
    compileSdk = 37

    defaultConfig {
        applicationId = "io.github.omokdie.mutecamera"
        minSdk = 26
        targetSdk = 37
        versionCode = 1          // 낼 때마다 1씩 올림 (안 올리면 업데이트로 알려지지 않음)
        versionName = "1.0.0"
        androidResources.localeFilters += "ko"

        // 새 버전 확인 (Updater.kt). 시험할 때만 -PupdateUrl=… 로 바꿈
        val updateUrl = providers.gradleProperty("updateUrl")
            .getOrElse("https://raw.githubusercontent.com/omokdie/mute-camera/main/update/latest.json")
        buildConfigField("String", "UPDATE_URL", "\"$updateUrl\"")
        buildConfigField("String", "RELEASES", "\"https://github.com/omokdie/mute-camera/releases\"")
    }

    signingConfigs {
        if (signing != null) create("release") {
            storeFile = rootProject.file("keystore/" + signing.getProperty("storeFile"))
            storePassword = signing.getProperty("storePassword")
            keyAlias = signing.getProperty("keyAlias")
            keyPassword = signing.getProperty("keyPassword")
            enableV3Signing = true          // 언젠가 열쇠를 바꿔야 할 때 이어 갈 수 있게
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // -PciSign: 가상 기기 시험용. 아무 데서나 만들어지는 시험 열쇠로 서명해 깔아 볼 수 있게
            vcsInfo.include = false             // 커밋마다 APK 가 달라지지 않게 (GitHub 에서 다시 만들어 같은지 견줘 본다)
            signingConfig = signingConfigs.findByName(if (providers.gradleProperty("ciSign").isPresent) "debug" else "release")
        }
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.systemProperty("robolectric.pixelCopyRenderMode", "hardware")      // 화면 그림에 둥근 자르기 · 그림자까지
            it.systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2")
            it.maxHeapSize = "2g"
        }
    }

    dependenciesInfo {
        includeInApk = false     // 구글 플레이용 암호화된 의존성 목록 — 여기서는 쓸모없음
    }

    lint {
        abortOnError = true
        warningsAsErrors = false
        checkReleaseBuilds = false
    }
}

dependencies {
    val camerax = "1.7.0"
    implementation("androidx.camera:camera-core:$camerax")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-view:$camerax")
    implementation("androidx.camera:camera-extensions:$camerax")     // 야간 (휴대폰 회사가 넣어 둔 처리)
    implementation("androidx.activity:activity-ktx:1.13.1")
    implementation("androidx.core:core-ktx:1.20.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.1")
    implementation("androidx.exifinterface:exifinterface:1.4.2")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
}
