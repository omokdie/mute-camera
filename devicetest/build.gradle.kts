plugins {
    id("com.android.test")
}

// 완성된 APK(줄이기까지 끝난 릴리스)를 밖에서 눌러 보는 시험. 앱과 따로 깔려 자기 자신만 계측한다.
android {
    namespace = "io.github.omokdie.mutecamera.devicetest"
    compileSdk = 37

    defaultConfig {
        minSdk = 26
        targetSdk = 37
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    targetProjectPath = ":app"
    experimentalProperties["android.experimental.self-instrumenting"] = true

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("junit:junit:4.13.2")
    implementation("androidx.test:runner:1.7.0")
    implementation("androidx.test:rules:1.7.0")
    implementation("androidx.test.ext:junit:1.3.0")
    implementation("androidx.test.uiautomator:uiautomator:2.4.1")
    implementation("androidx.exifinterface:exifinterface:1.4.2")
}
