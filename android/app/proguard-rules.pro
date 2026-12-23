# 專案自己的 R8 規則；目前不需要補，release 版用 proguard-android-optimize.txt 的預設加上函式庫自帶的 consumer 規則。
# 已在 release 版逐項驗過（模擬器）：LiteRT（Basic Pitch、YAMNet、JNI，函式庫自帶 UsedByNative 規則）、
# SQLDelight、kotlinx.serialization（函式庫自帶規則）、assets 讀取（模型、授權、示範歌）、FileProvider、換語言重建 Activity。
# 專案沒有用 Lottie、沒有自己的反射或 JNI；以後新增這類東西時，先在 release 版驗過再補規則。
