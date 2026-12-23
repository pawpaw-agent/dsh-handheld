package com.dshhandheld.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

/** 拍照图片上限（与粘贴/相册一致 4MB）与最长边上限（手机端压缩到 2400px 内）。 */
internal const val MAX_CAMERA_IMAGE_BYTES = 4 * 1024 * 1024
internal const val MAX_CAMERA_IMAGE_SIDE = 2400

/** 拍照解码采样倍率：二次幂，使解码后的最长边不超过 maxSide（非法尺寸/maxSide 返回 1）。 */
internal fun cameraImageSampleSize(width: Int, height: Int, maxSide: Int): Int {
    if (width <= 0 || height <= 0 || maxSide <= 0) return 1
    var sample = 1
    while (width / sample > maxSide || height / sample > maxSide) sample *= 2
    return sample
}

/** 按最长边 maxSide 等比缩小后的目标宽高（非法但正数 clamp 到 1）。 */
internal fun cameraImageFitSize(width: Int, height: Int, maxSide: Int): Pair<Int, Int> {
    if (width <= 0 || height <= 0) return 0 to 0
    if (maxSide <= 0) return width to height
    if (width <= maxSide && height <= maxSide) return width to height
    return if (width >= height) {
        maxSide to maxOf(1, (height.toLong() * maxSide / width).toInt())
    } else {
        maxOf(1, (width.toLong() * maxSide / height).toInt()) to maxSide
    }
}

/** 读取系统相机产出的 JPG：按 EXIF 纠正方向、最长边压缩到 2400px，循环降质/缩小直到 ≤4MB；失败/超限抛 IllegalArgumentException。 */
internal fun readCameraPhoto(file: File): ByteArray {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IllegalArgumentException("无法解析拍照结果")
    val sample = cameraImageSampleSize(bounds.outWidth, bounds.outHeight, MAX_CAMERA_IMAGE_SIDE)
    val decoded = BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
        ?: throw IllegalArgumentException("无法解码拍照结果")
    val orientation = exifOrientationFromFile(file)
    val oriented = applyExifOrientation(decoded, orientation)
    if (oriented !== decoded) decoded.recycle()
    var maxSide = MAX_CAMERA_IMAGE_SIDE
    var quality = 86
    try {
        repeat(8) {
            val (w, h) = cameraImageFitSize(oriented.width, oriented.height, maxSide)
            val scaled = if (w == oriented.width && h == oriented.height) oriented else Bitmap.createScaledBitmap(oriented, w, h, true)
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
            if (scaled !== oriented) scaled.recycle()
            val bytes = out.toByteArray()
            if (bytes.isNotEmpty() && bytes.size <= MAX_CAMERA_IMAGE_BYTES) return bytes
            if (quality > 60) quality -= 12 else maxSide = maxOf(1, maxSide * 3 / 4)
        }
    } finally {
        oriented.recycle()
    }
    throw IllegalArgumentException("图片压缩后仍超过 4MB 上限")
}

/** 读取文件 EXIF 方向；读取失败或缺失返回 ORIENTATION_NORMAL。 */
internal fun exifOrientationFromFile(file: File): Int = runCatching {
    ExifInterface(file.absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
}.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

/** 读取字节流 EXIF 方向（聊天附件/远程 Markdown 图片）；读取失败返回 ORIENTATION_NORMAL。 */
internal fun exifOrientationFromBytes(bytes: ByteArray): Int = runCatching {
    ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
}.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

/** EXIF 方向是否交换宽高（90/270 度旋转与转置）；纯逻辑便于单测。 */
internal fun exifOrientationSwapsDimensions(orientation: Int): Boolean = orientation == ExifInterface.ORIENTATION_ROTATE_90 ||
    orientation == ExifInterface.ORIENTATION_ROTATE_270 ||
    orientation == ExifInterface.ORIENTATION_TRANSPOSE ||
    orientation == ExifInterface.ORIENTATION_TRANSVERSE

/** 按 EXIF 方向旋转/翻转 Bitmap；无方向直接返回原对象。 */
internal fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
    val matrix = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.postRotate(90f); matrix.postScale(-1f, 1f) }
        ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.postRotate(270f); matrix.postScale(-1f, 1f) }
        else -> return bitmap
    }
    val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    return if (rotated === bitmap) bitmap else rotated
}

/** 从字节解码 Bitmap 并应用 EXIF 方向（调用方负责保留原 Bitmap 或使用返回值）。 */
internal fun decodeBitmapBytesWithExif(bytes: ByteArray): Bitmap? {
    val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
    val oriented = applyExifOrientation(decoded, exifOrientationFromBytes(bytes))
    if (oriented !== decoded) decoded.recycle()
    return oriented
}

/** 从文件解码 Bitmap 并应用 EXIF 方向。 */
internal fun decodeBitmapFileWithExif(file: File): Bitmap? {
    val decoded = BitmapFactory.decodeFile(file.absolutePath) ?: return null
    val oriented = applyExifOrientation(decoded, exifOrientationFromFile(file))
    if (oriented !== decoded) decoded.recycle()
    return oriented
}