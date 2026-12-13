package dev.junta.firmamobile.pdfcompress

import java.io.DataInputStream
import java.io.InputStream

private const val HEADER = 0xFFD8
private const val PREFIX = 0xFF
private const val SOI = 0xD8
private const val EOI = 0xD9
private const val SOS = 0xDA
private const val SOF_BASELINE = 0xC0
private const val SOF_PROGRESSIVE = 0xC2
private const val FIRST_RESTART = 0xD0
private const val LAST_RESTART = 0xD7
private const val FRAME_HEADER = 6
private const val PRECISION = 8

/**
 * Android decodes truncated JPEGs too. Walk segments, not just the last two bytes: an APP thumbnail
 * may have its own EOI, and a second image after the real EOI must not pass as harmless padding.
 */
internal fun InputStream.requireSingleJpeg(channels: Int) {
    val input = DataInputStream(buffered())
    require(input.readUnsignedShort() == HEADER)
    var frame = false
    var scanned = false
    var marker = input.nextMarker(false)
    while (marker != EOI) {
        require(marker != 0 && marker !in FIRST_RESTART..SOI)
        var length = input.readUnsignedShort() - 2
        if (marker in SOF_BASELINE..SOF_PROGRESSIVE) {
            require(!frame && length >= FRAME_HEADER)
            input.readFrame(channels)
            length -= FRAME_HEADER
            frame = true
        }
        require(length >= 0 && input.skipBytes(length) == length)
        if (marker == SOS) {
            require(frame)
            scanned = true
        }
        marker = input.nextMarker(marker == SOS)
    }
    require(scanned)
    var tail = input.read()
    while (tail != -1) {
        require(tail.toChar() in PDF_WHITE)
        tail = input.read()
    }
}

private fun DataInputStream.readFrame(channels: Int) {
    require(readUnsignedByte() == PRECISION)
    readUnsignedShort() // BitmapFactory also verifies the frame dimensions against the PDF.
    readUnsignedShort()
    require(readUnsignedByte() == channels)
}

private fun DataInputStream.nextMarker(entropy: Boolean): Int {
    var code: Int
    do {
        var octet = readUnsignedByte()
        if (!entropy) require(octet == PREFIX)
        while (octet != PREFIX) octet = readUnsignedByte()
        do {
            code = readUnsignedByte()
        } while (code == PREFIX)
    } while (entropy && (code == 0 || code in FIRST_RESTART..LAST_RESTART))
    return code
}
