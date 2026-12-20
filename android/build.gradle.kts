plugins {
    alias(libs.plugins.android.application) apply false
    // AGP 9 內建 Kotlin；在根專案宣告 Kotlin 外掛，讓 :app 與 :core 用同一個 Kotlin 版本
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.sqldelight) apply false
}
