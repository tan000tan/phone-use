import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.phoneuse.agent"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.phoneuse.agent"
        minSdk = 26
        targetSdk = 36
        versionCode = 2
        versionName = "0.1.2-p0-mchat-ui"
    }

    buildFeatures {
        compose = true
    }

    val localResDir = file("src/local/res")
    if (localResDir.exists()) {
        sourceSets.getByName("debug").res.srcDir(localResDir)
        sourceSets.getByName("release").res.srcDir(localResDir)
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":core-contract"))
    implementation(project(":engine-safety"))
    implementation(project(":engine-agent"))
    implementation(project(":engine-control"))
    implementation(project(":engine-perception"))
    implementation(project(":engine-llm"))
    implementation(project(":engine-tools"))
    implementation(project(":engine-memory"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
