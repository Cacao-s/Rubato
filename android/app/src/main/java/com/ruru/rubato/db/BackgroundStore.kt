package com.ruru.rubato.db

/** 玩家自己的背景圖（JPEG），所有遊戲共用一張 */
class BackgroundStore(private val db: RubatoDatabase) {
    fun load(): ByteArray? = db.backgroundImageQueries.pictureParts().executeAsList().ifEmpty { null }?.reduce(ByteArray::plus)

    fun save(jpeg: ByteArray) {
        db.backgroundImageQueries.savePicture(jpeg)
    }

    fun delete() {
        db.backgroundImageQueries.deletePicture()
    }
}
