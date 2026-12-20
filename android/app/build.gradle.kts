plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.sqldelight)
}

val sharedDir = rootProject.projectDir.resolve("../shared")

// shared/db/001_*.sql 是初始 schema，之後的 NNN_*.sql 是 migration；轉成 SQLDelight 要的檔名（照 Dandori）
val syncSharedSchema = tasks.register<Sync>("syncSharedSchema") {
    from(sharedDir.resolve("db")) {
        include("*.sql")
        rename { name ->
            val number = name.substringBefore("_").toInt()
            if (number == 1) "Schema.sq" else "${number - 1}.sqm"
        }
    }
    into(layout.buildDirectory.dir("generated/sharedSchema/com/ruru/rubato/db"))
}

android {
    namespace = "com.ruru.rubato"
    compileSdk = 36
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "com.ruru.rubato"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }
}

sqldelight {
    databases {
        create("RubatoDatabase") {
            packageName.set("com.ruru.rubato.db")
            srcDirs.setFrom(
                "src/main/sqldelight",
                layout.buildDirectory.dir("generated/sharedSchema"),
            )
        }
    }
}

tasks.matching { it.name.startsWith("generate") && it.name.contains("RubatoDatabase") }.configureEach {
    dependsOn(syncSharedSchema)
}
tasks.matching { it.name.startsWith("verify") && it.name.contains("RubatoDatabase") }.configureEach {
    dependsOn(syncSharedSchema)
}

dependencies {
    implementation(project(":core"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    // Basic Pitch、YAMNet 的執行環境（D-42）
    implementation(libs.litert)

    testImplementation(libs.junit)
    testImplementation(libs.sqldelight.jvm)

    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
}
