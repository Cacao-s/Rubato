package com.ruru.rubato.audio

/** Which files the app takes, by what the system and the name say. What is inside is checked by [SongFile]. */
object SongTypes {
    /** For the file picker: some systems do not count Ogg as audio, and WebM and MP4 are video even with sound only. */
    val PICKER = arrayOf("audio/*", "application/ogg", "video/webm", "video/mp4")

    private val EXTENSIONS = setOf("mp3", "m4a", "m4b", "mp4", "aac", "wav", "wave", "flac", "ogg", "oga", "opus", "webm")

    private val MIME_TYPES = setOf(
        "audio/mpeg", "audio/mp3", "audio/mpeg3", "audio/x-mpeg-3",
        "audio/mp4", "audio/m4a", "audio/x-m4a", "audio/x-m4b", "audio/mp4a-latm", "audio/alac", "video/mp4",
        "audio/aac", "audio/aacp", "audio/x-aac", "audio/aac-adts",
        "audio/wav", "audio/x-wav", "audio/wave", "audio/vnd.wave",
        "audio/flac", "audio/x-flac",
        "audio/ogg", "application/ogg", "audio/vorbis", "audio/opus",
        "audio/webm", "video/webm",
    )

    fun isPlayable(mimeType: String?, fileName: String?): Boolean =
        !isProtected(fileName) && (mimeType?.lowercase() in MIME_TYPES || extension(fileName) in EXTENSIONS)

    /** Songs bought in the iTunes Store before 2009. */
    fun isProtected(fileName: String?): Boolean = extension(fileName) == "m4p"

    private fun extension(fileName: String?): String? = fileName?.substringAfterLast('.', "")?.lowercase()
}
