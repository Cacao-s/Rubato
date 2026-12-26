package com.ruru.rubato.settings

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.os.Build
import androidx.annotation.RequiresApi
import com.ruru.rubato.play.PlayPicture
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.roundToInt

/** 把相片變成存起來的背景圖，再變成遊玩畫面要畫的圖 */
object PictureCodec {
    const val STORED_MAX_EDGE = 2560
    const val PREVIEW_MAX_EDGE = 960
    private const val QUALITY = 85
    private const val BLURRED_SIGMA = 4.0
    private const val ONE = 1 shl 16

    /** 轉正的 sRGB JPEG；[photo] 不是圖片就是 null */
    fun stored(photo: ByteArray): ByteArray? {
        val image = image(photo, STORED_MAX_EDGE) ?: return null
        val jpeg = ByteArrayOutputStream()
        return if (image.compress(Bitmap.CompressFormat.JPEG, QUALITY, jpeg)) jpeg.toByteArray() else null
    }

    fun image(data: ByteArray, maxEdge: Int): Bitmap? = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) decoded(data, maxEdge) else decodedBeforePie(data, maxEdge)
    } catch (_: IOException) {
        null
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private fun decoded(data: ByteArray, maxEdge: Int): Bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(data))) { decoder, info, _ ->
        val scale = minOf(1.0, maxEdge.toDouble() / maxOf(info.size.width, info.size.height))
        decoder.setTargetSize(scaled(info.size.width, scale), scaled(info.size.height, scale))
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
    }

    /** `ImageDecoder` 從 Android 9 才有 */
    @SuppressLint("ExifInterface")
    internal fun decodedBeforePie(data: ByteArray, maxEdge: Int): Bitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, options)
        val longest = maxOf(options.outWidth, options.outHeight)
        if (longest <= 0) return null
        options.inJustDecodeBounds = false
        options.inSampleSize = Integer.highestOneBit(maxOf(1, longest / maxEdge))
        options.inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB)
        val raw = BitmapFactory.decodeByteArray(data, 0, data.size, options) ?: return null
        val upright = Matrix()
        when (ExifInterface(ByteArrayInputStream(data)).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> upright.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> upright.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> upright.setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> upright.apply { setRotate(90f) }.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_90 -> upright.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> upright.apply { setRotate(-90f) }.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_270 -> upright.setRotate(-90f)
        }
        val scale = minOf(1f, maxEdge.toFloat() / maxOf(raw.width, raw.height))
        upright.postScale(scale, scale)
        return Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, upright, true)
    }

    /** 模糊的圖沒有細節，所以變小；0% 是原來那張 */
    fun blurred(image: Bitmap, percent: Int): Bitmap {
        val visibleWidth = minOf(image.width.toDouble(), image.height * 16.0 / 9)
        val sigma = percent / 100.0 * PlayPicture.MAX_BLUR * visibleWidth
        if (sigma < 0.5) return image
        val shrink = minOf(1.0, BLURRED_SIGMA / sigma)
        val small = shrunk(image, scaled(image.width, shrink), scaled(image.height, shrink))
        val width = small.width
        val height = small.height
        val pixels = IntArray(width * height)
        small.getPixels(pixels, 0, width, 0, 0, width, height)
        val kernel = kernel(sigma * shrink)
        val turned = IntArray(pixels.size)
        smoothRows(pixels, turned, width, height, kernel)
        smoothRows(turned, pixels, height, width, kernel)
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888).apply { setHasAlpha(false) }
    }

    private fun scaled(length: Int, scale: Double) = maxOf(1, (length * scale).roundToInt())

    private fun shrunk(image: Bitmap, width: Int, height: Int): Bitmap {
        var current = image
        while (current.width >= width * 2 && current.height >= height * 2) current = Bitmap.createScaledBitmap(current, current.width / 2, current.height / 2, true)
        return Bitmap.createScaledBitmap(current, width, height, true)
    }

    private fun kernel(sigma: Double): IntArray {
        val radius = ceil(sigma * 3).toInt()
        val weights = DoubleArray(radius * 2 + 1) { exp(-(it - radius) * (it - radius) / (2 * sigma * sigma)) }
        val sum = weights.sum()
        val kernel = IntArray(weights.size) { (weights[it] / sum * ONE).roundToInt() }
        kernel[radius] += ONE - kernel.sum()
        return kernel
    }

    /** Smooths every row and writes it as a column, so that running it twice does both directions */
    private fun smoothRows(from: IntArray, to: IntArray, width: Int, height: Int, kernel: IntArray) {
        val radius = kernel.size / 2
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                var red = ONE / 2
                var green = ONE / 2
                var blue = ONE / 2
                for (k in kernel.indices) {
                    val pixel = from[row + (x + k - radius).coerceIn(0, width - 1)]
                    val weight = kernel[k]
                    red += (pixel shr 16 and 0xFF) * weight
                    green += (pixel shr 8 and 0xFF) * weight
                    blue += (pixel and 0xFF) * weight
                }
                to[x * height + y] = 0xFF shl 24 or (red shr 16 shl 16) or (green shr 16 shl 8) or (blue shr 16)
            }
        }
    }
}
