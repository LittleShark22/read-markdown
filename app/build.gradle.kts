plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.example.readmarkdown"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.example.readmarkdown"
        minSdk = 24
        targetSdk = 37
        versionCode = 11
        versionName = "1.3.2"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
        }
    }

    // 开启 ViewBinding：编译时会为每个布局 XML 生成一个绑定类，
    // MainActivity 里的 ActivityMainBinding 就是由 activity_main.xml 生成的。
    // 不开这个开关，代码里的 ActivityMainBinding 会编译报"未解析的引用"。
    buildFeatures {
        viewBinding = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.core.ktx)
    implementation(libs.material)
    implementation(libs.androidx.recyclerview)
    implementation(libs.androidx.drawerlayout)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
}
