package io.github.omokdie.mutecamera

import java.awt.Color
import java.awt.GradientPaint
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageTypeSpecifier
import javax.imageio.ImageWriteParam
import javax.imageio.metadata.IIOMetadataNode
import javax.imageio.plugins.jpeg.JPEGImageWriteParam

/** 시험용 사진 만들기: 표본 비율 · 재시작 표시 · EXIF 를 마음대로 넣은 JPEG */
object TestJpeg {
    fun picture(w: Int, h: Int, noise: Int = 40): BufferedImage {
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        img.createGraphics().run {
            paint = GradientPaint(0f, 0f, Color(20, 90, 200), w.toFloat(), h.toFloat(), Color(250, 180, 40))
            fillRect(0, 0, w, h)
            color = Color.RED; fillOval(w / 10, h / 10, w / 4, h / 4)
            color = Color.WHITE; fillRect(w * 2 / 3, h / 2, w / 5, h / 3)
            dispose()
        }
        val r = Random(7)
        if (noise > 0) for (y in 0 until h) for (x in 0 until w) {
            val c = Color(img.getRGB(x, y))
            val n = r.nextInt(noise) - noise / 2
            img.setRGB(x, y, Color((c.red + n).coerceIn(0, 255), (c.green + n).coerceIn(0, 255), (c.blue + n).coerceIn(0, 255)).rgb)
        }
        return img
    }

    /** [sampling] 0x22 = 4:2:0, 0x21 = 4:2:2, 0x11 = 4:4:4 */
    fun jpeg(img: BufferedImage, quality: Float, sampling: Int = 0x22, restart: Int = 0, optimize: Boolean = false, progressive: Boolean = false): ByteArray {
        val writer = ImageIO.getImageWritersByFormatName("jpeg").next()
        val param = writer.defaultWriteParam
        param.compressionMode = ImageWriteParam.MODE_EXPLICIT
        param.compressionQuality = quality
        if (progressive) param.progressiveMode = ImageWriteParam.MODE_DEFAULT
        (param as? JPEGImageWriteParam)?.optimizeHuffmanTables = optimize
        val meta = writer.getDefaultImageMetadata(ImageTypeSpecifier.createFromRenderedImage(img), param)
        val root = meta.getAsTree("javax_imageio_jpeg_image_1.0") as IIOMetadataNode
        val sof = root.getElementsByTagName("sof").item(0) as IIOMetadataNode
        (sof.getElementsByTagName("componentSpec").item(0) as IIOMetadataNode).run {
            setAttribute("HsamplingFactor", "${sampling shr 4}")
            setAttribute("VsamplingFactor", "${sampling and 15}")
        }
        if (restart > 0) root.getElementsByTagName("markerSequence").item(0).insertBefore(
            IIOMetadataNode("dri").apply { setAttribute("interval", "$restart") }, root.getElementsByTagName("sos").item(0),
        )
        meta.setFromTree("javax_imageio_jpeg_image_1.0", root)
        val out = ByteArrayOutputStream()
        ImageIO.createImageOutputStream(out).use { writer.output = it; writer.write(null, IIOImage(img, null, meta), param) }
        return out.toByteArray()
    }

    /** 카메라가 적는 것처럼 회전값 · 크기 · 작은 그림이 든 EXIF 를 끼워 넣는다. */
    fun withExif(src: ByteArray, orientation: Int, w: Int, h: Int, little: Boolean = true): ByteArray {
        val thumb = jpeg(picture(80, 60), 0.5f)
        val t = ByteBuffer.allocate(4096 + thumb.size)
            .order(if (little) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN)
        fun entry(tag: Int, type: Int, value: Int) {
            t.putShort(tag.toShort()).putShort(type.toShort()).putInt(1)
            if (type == 3) t.putShort(value.toShort()).putShort(0) else t.putInt(value)
        }
        t.put(if (little) "II".toByteArray() else "MM".toByteArray()).putShort(42).putInt(8)
        val exifAt = 8 + 2 + 2 * 12 + 4
        val firstAt = exifAt + 2 + 2 * 12 + 4
        val thumbAt = firstAt + 2 + 3 * 12 + 4
        t.putShort(2); entry(0x0112, 3, orientation); entry(0x8769, 4, exifAt); t.putInt(firstAt)
        t.putShort(2); entry(0xA002, 4, w); entry(0xA003, 3, h); t.putInt(0)
        t.putShort(3); entry(0x0103, 3, 6); entry(0x0201, 4, thumbAt); entry(0x0202, 4, thumb.size); t.putInt(0)
        t.put(thumb)
        val body = "Exif\u0000\u0000".toByteArray() + t.array().copyOf(t.position())
        val head = byteArrayOf(-1, 0xE1.toByte(), ((body.size + 2) shr 8).toByte(), (body.size + 2).toByte())
        return src.copyOf(2) + head + body + src.copyOfRange(2, src.size)
    }
}
