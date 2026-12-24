package com.homeservice.api.shared.storage;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;

import javax.imageio.ImageIO;

/** Small, synthetic test files. None contains personal data. */
final class TestFiles {

	private TestFiles() {
	}

	static byte[] png() {
		return image("png");
	}

	static byte[] jpeg() {
		return image("jpg");
	}

	static byte[] pdf() {
		return ascii("""
				%PDF-1.4
				1 0 obj << /Type /Catalog /Pages 2 0 R >> endobj
				2 0 obj << /Type /Pages /Kids [] /Count 0 >> endobj
				trailer << /Root 1 0 R >>
				%%EOF
				""");
	}

	/** A Windows executable header. */
	static byte[] windowsExecutable() {
		byte[] content = new byte[256];
		content[0] = 'M';
		content[1] = 'Z';
		return content;
	}

	static byte[] html() {
		return ascii("<!DOCTYPE html><html><body><script>alert(1)</script></body></html>");
	}

	/** An empty ZIP archive: just the end-of-central-directory record. */
	static byte[] zip() {
		byte[] eocd = new byte[22];
		eocd[0] = 'P';
		eocd[1] = 'K';
		eocd[2] = 0x05;
		eocd[3] = 0x06;
		return eocd;
	}

	static byte[] concat(byte[]... parts) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		for (byte[] part : parts) {
			out.writeBytes(part);
		}
		return out.toByteArray();
	}

	/** {@code png} with an extra ancillary chunk of {@code type} inserted before IEND. */
	static byte[] pngWithChunk(String type, byte[] data) {
		byte[] png = png();
		int iend = png.length - 12;
		ByteArrayOutputStream chunk = new ByteArrayOutputStream();
		writeInt(chunk, data.length);
		byte[] typeBytes = ascii(type);
		chunk.writeBytes(typeBytes);
		chunk.writeBytes(data);
		CRC32 crc = new CRC32();
		crc.update(typeBytes);
		crc.update(data);
		writeInt(chunk, (int) crc.getValue());
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		out.write(png, 0, iend);
		out.writeBytes(chunk.toByteArray());
		out.write(png, iend, 12);
		return out.toByteArray();
	}

	static byte[] ascii(String value) {
		return value.getBytes(StandardCharsets.US_ASCII);
	}

	private static void writeInt(ByteArrayOutputStream out, int value) {
		out.write(value >>> 24);
		out.write(value >>> 16);
		out.write(value >>> 8);
		out.write(value);
	}

	private static byte[] image(String format) {
		BufferedImage image = new BufferedImage(4, 4, BufferedImage.TYPE_INT_RGB);
		image.setRGB(1, 1, 0x336699);
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		try {
			if (!ImageIO.write(image, format, out)) {
				throw new IllegalStateException("No ImageIO writer for " + format);
			}
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		return out.toByteArray();
	}

}
