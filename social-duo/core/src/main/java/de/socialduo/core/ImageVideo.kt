package de.socialduo.core

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.RectF
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import kotlin.math.max
import kotlin.math.min

/**
 * Bild → kurzes Hochkant-Video (1080×1920, 30 fps, H.264) mit dem Video-Encoder des Handys.
 * Ersetzt auf Android ffmpeg, damit Bilder auch auf TikTok und YouTube gehen.
 * Mehrere Bilder ergeben eine Diashow (je Bild [seconds] Sekunden), z. B. für TikTok.
 */
object ImageVideo {
    private const val W = 1080
    private const val H = 1920
    private const val FPS = 30

    fun make(srcs: List<File>, dst: File, seconds: Int) {
        val planes = srcs.map { f -> compose(decode(f)).let { b -> toYuv(b).also { b.recycle() } } }
        encode(planes, dst, max(1, seconds) * FPS)
    }

    private fun decode(file: File): Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { dec, info, _ ->
            dec.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val big = max(info.size.width, info.size.height)
            if (big > 2400) dec.setTargetSampleSize(big / 2400 + 1)
        }

    /** Unscharfer, abgedunkelter Hintergrund + Bild vollständig sichtbar in der Mitte. */
    private fun compose(img: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        val bw = img.width.toFloat()
        val bh = img.height.toFloat()
        val cover = max(W / bw, H / bh)
        val small = Bitmap.createScaledBitmap(img, max(1, (bw * cover / 40).toInt()), max(1, (bh * cover / 40).toInt()), true)
        val cw = bw * cover
        val ch = bh * cover
        c.drawBitmap(small, null, RectF((W - cw) / 2, (H - ch) / 2, (W + cw) / 2, (H + ch) / 2), paint)
        small.recycle()
        c.drawColor(Color.argb(90, 0, 0, 0))
        val fit = min(W / bw, H / bh)
        val fw = bw * fit
        val fh = bh * fit
        c.drawBitmap(img, null, RectF((W - fw) / 2, (H - fh) / 2, (W + fw) / 2, (H + fh) / 2), paint)
        img.recycle()
        return out
    }

    /** ARGB → YUV 4:2:0 (BT.601, eingeschränkter Bereich), einmal für alle Frames. */
    private fun toYuv(bmp: Bitmap): Triple<ByteArray, ByteArray, ByteArray> {
        val px = IntArray(W * H)
        bmp.getPixels(px, 0, W, 0, 0, W, H)
        val y = ByteArray(W * H)
        val u = ByteArray(W * H / 4)
        val v = ByteArray(W * H / 4)
        for (j in 0 until H) for (i in 0 until W) {
            val p = px[j * W + i]
            val r = (p shr 16) and 0xff
            val g = (p shr 8) and 0xff
            val b = p and 0xff
            y[j * W + i] = (((66 * r + 129 * g + 25 * b + 128) shr 8) + 16).toByte()
            if (j % 2 == 0 && i % 2 == 0) {
                val k = (j / 2) * (W / 2) + i / 2
                u[k] = (((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128).toByte()
                v[k] = (((112 * r - 94 * g - 18 * b + 128) shr 8) + 128).toByte()
            }
        }
        return Triple(y, u, v)
    }

    private fun encode(planes: List<Triple<ByteArray, ByteArray, ByteArray>>, out: File, framesEach: Int) {
        val frames = framesEach * planes.size
        val fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, W, H).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, 5_000_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var track = -1
        var queued = 0
        var eosSent = false
        val info = MediaCodec.BufferInfo()
        try {
            while (true) {
                if (!eosSent) {
                    val idx = codec.dequeueInputBuffer(10_000)
                    if (idx >= 0) {
                        val pts = queued * 1_000_000L / FPS
                        if (queued < frames) {
                            val img = codec.getInputImage(idx) ?: error("Encoder liefert kein Bild")
                            val (y, u, v) = planes[queued / framesEach]
                            fill(img.planes[0], y, W, H)
                            fill(img.planes[1], u, W / 2, H / 2)
                            fill(img.planes[2], v, W / 2, H / 2)
                            codec.queueInputBuffer(idx, 0, W * H * 3 / 2, pts, 0)
                            queued++
                        } else {
                            codec.queueInputBuffer(idx, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            eosSent = true
                        }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 10_000)
                when {
                    o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        track = muxer.addTrack(codec.outputFormat)
                        muxer.start()
                    }
                    o >= 0 -> {
                        val buf = codec.getOutputBuffer(o)!!
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                        if (info.size > 0 && track >= 0) {
                            buf.position(info.offset).limit(info.offset + info.size)
                            muxer.writeSampleData(track, buf, info)
                        }
                        codec.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    }
                }
            }
        } finally {
            codec.stop(); codec.release()
            if (track >= 0) muxer.stop()
            muxer.release()
        }
    }

    private fun fill(plane: android.media.Image.Plane, data: ByteArray, w: Int, h: Int) {
        val buf = plane.buffer
        val rs = plane.rowStride
        val ps = plane.pixelStride
        if (ps == 1) {
            if (rs == w) { buf.position(0); buf.put(data, 0, w * h); return }
            for (row in 0 until h) { buf.position(row * rs); buf.put(data, row * w, w) }
            return
        }
        for (row in 0 until h) {
            val base = row * rs
            val off = row * w
            for (col in 0 until w) buf.put(base + col * ps, data[off + col])
        }
    }
}
