plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "com.famliy.child"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.famliy.child"
        minSdk = 26
        targetSdk = 35
        versionCode = 2
        versionName = "0.2.0"
        buildConfigField("String", "SUPABASE_URL", "\"${providers.gradleProperty("famliy.supabaseUrl").getOrElse("")}\"")
        buildConfigField("String", "SUPABASE_KEY", "\"${providers.gradleProperty("famliy.supabaseKey").getOrElse("")}\"")
    }
    buildTypes {
        // For e2e/run.py only: talks to e2e/server.py on the computer running the emulator.
        create("e2e") {
            initWith(getByName("debug"))
            buildConfigField("String", "SUPABASE_URL", "\"https://localhost:8443\"")
            buildConfigField("String", "SUPABASE_KEY", "\"e2e\"")
        }
    }
    sourceSets.getByName("e2e") {
        manifest.srcFile(rootProject.file("e2e/AndroidManifest.xml"))
        res.srcDir(rootProject.file("e2e/res"))
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation(project(":shared"))
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("com.google.android.gms:play-services-location:21.3.0")
    testImplementation("junit:junit:4.13.2")
}
