package xyz.znix.xftl.coop.server

import xyz.znix.xftl.Datafile
import xyz.znix.xftl.FTLFile
import xyz.znix.xftl.IVanillaDatafile
import xyz.znix.xftl.rendering.Colour
import xyz.znix.xftl.rendering.Image
import xyz.znix.xftl.rendering.Texture
import xyz.znix.xftl.sys.ResourceContext
import java.io.IOException
import java.nio.ByteBuffer

internal class HeadlessDatafile(vanilla: IVanillaDatafile) :
    Datafile(vanilla, emptyList(), xmlCacheDirectory = null) {

    override fun readImage(context: ResourceContext, file: FTLFile): Image {
        val header = open(file).use { it.readNBytes(PNG_HEADER_BYTES) }
        if (header.size < PNG_HEADER_BYTES || !header.copyOfRange(0, PNG_SIGNATURE.size).contentEquals(PNG_SIGNATURE))
            throw IOException("Expected PNG image at '${file.name}'")

        val dimensions = ByteBuffer.wrap(header, 16, 8)
        val width = dimensions.int
        val height = dimensions.int
        if (width <= 0 || height <= 0)
            throw IOException("Invalid PNG dimensions at '${file.name}'")

        // Server simulation uses image dimensions for geometry, but never uploads pixels.
        return Image(0, 0, width, height, Texture(width, height, width, height, 0))
    }

    override fun readRecolouredImage(context: ResourceContext, file: FTLFile, colour: Colour): Image {
        return readImage(context, file)
    }

    private companion object {
        const val PNG_HEADER_BYTES = 24
        val PNG_SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)
    }
}
