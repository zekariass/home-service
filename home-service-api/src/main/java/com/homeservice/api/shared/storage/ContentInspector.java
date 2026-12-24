package com.homeservice.api.shared.storage;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.CRC32;

import com.homeservice.api.shared.storage.UploadRejectedException.Reason;

/**
 * Detects a file's content type from its bytes and rejects content that carries more than that
 * format. An allow-list, not a blocklist: anything that is not a well-formed JPEG, PNG or PDF is
 * refused, which covers executables, scripts, archives and office documents.
 * <p>
 * On top of the magic numbers it checks, to catch polyglots (one file that is valid as two
 * formats):
 * <ul>
 * <li><b>Nothing after the end of the format.</b> A JPEG must end with its end-of-image marker, a
 * PNG with its {@code IEND} chunk (every chunk's CRC is checked on the way), and a PDF with
 * {@code %%EOF}. Appending a ZIP, JAR or script to an image is the classic polyglot.</li>
 * <li><b>No ZIP archive.</b> A ZIP is read from its end-of-central-directory record, which sits in
 * the last 64 KiB of the file, so that tail is searched for it.</li>
 * <li><b>No markup or script</b> anywhere ({@code <script}, {@code <html}, {@code <?php},
 * {@code <!doctype}), which a browser could otherwise render if the file was ever served
 * inline.</li>
 * <li><b>No active PDF content</b>: JavaScript, launch actions, embedded files, rich media or XFA
 * forms. Names are decoded from PDF's {@code #xx} escapes before comparing.</li>
 * </ul>
 * Limits: content inside compressed PDF object streams is not inflated, so this is a filter, not
 * a malware scanner. Files are always downloaded as attachments with a fixed content type, never
 * rendered by the API. A malware scan is listed as a follow-up.
 */
final class ContentInspector {

	private static final byte[] PNG_SIGNATURE = { (byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n' };

	private static final byte[] PDF_HEADER = "%PDF-".getBytes(StandardCharsets.US_ASCII);

	private static final byte[] PDF_EOF = "%%EOF".getBytes(StandardCharsets.US_ASCII);

	private static final byte[] PDF_STREAM = "stream".getBytes(StandardCharsets.US_ASCII);

	private static final byte[] PDF_END_STREAM = "endstream".getBytes(StandardCharsets.US_ASCII);

	private static final byte[] ZIP_END_OF_CENTRAL_DIRECTORY = { 'P', 'K', 0x05, 0x06 };

	/** The end-of-central-directory record (22 bytes) plus the longest possible ZIP comment. */
	private static final int ZIP_TAIL_SEARCH_BYTES = 22 + 0xFFFF;

	private static final List<byte[]> MARKUP_MARKERS = List.of(ascii("<script"), ascii("<html"), ascii("<?php"),
			ascii("<!doctype"));

	private static final Set<String> ACTIVE_PDF_NAMES = Set.of("JavaScript", "JS", "Launch", "EmbeddedFile",
			"EmbeddedFiles", "RichMedia", "XFA");

	private ContentInspector() {
	}

	/**
	 * The content type of {@code content}, after checking that it is well formed and carries
	 * nothing else.
	 * @throws UploadRejectedException if the type is not recognised or the content is suspicious
	 */
	static FileContentType inspect(byte[] content) {
		FileContentType type = detect(content);
		boolean wellFormed = switch (type) {
			case JPEG -> isCompleteJpeg(content);
			case PNG -> isCompletePng(content);
			case PDF -> isCompletePdf(content) && !hasActivePdfContent(content);
		};
		if (!wellFormed || hasZipArchive(content) || hasMarkup(content)) {
			throw new UploadRejectedException(Reason.SUSPICIOUS_CONTENT);
		}
		return type;
	}

	private static FileContentType detect(byte[] content) {
		if (content.length >= 4 && (content[0] & 0xFF) == 0xFF && (content[1] & 0xFF) == 0xD8
				&& (content[2] & 0xFF) == 0xFF) {
			return FileContentType.JPEG;
		}
		if (startsWith(content, PNG_SIGNATURE)) {
			return FileContentType.PNG;
		}
		if (startsWith(content, PDF_HEADER)) {
			return FileContentType.PDF;
		}
		throw new UploadRejectedException(Reason.UNRECOGNISED_CONTENT);
	}

	/** Ends with the end-of-image marker (FF D9); some encoders pad with zero bytes after it. */
	private static boolean isCompleteJpeg(byte[] content) {
		int end = content.length;
		while (end > 0 && content[end - 1] == 0) {
			end--;
		}
		return end >= 4 && (content[end - 2] & 0xFF) == 0xFF && (content[end - 1] & 0xFF) == 0xD9;
	}

	/** Walks every chunk: IHDR first, valid lengths and CRCs, and IEND exactly at the end. */
	private static boolean isCompletePng(byte[] content) {
		int position = PNG_SIGNATURE.length;
		boolean first = true;
		while (position + 12 <= content.length) {
			long length = readUnsignedInt(content, position);
			if (length > content.length - position - 12L) {
				return false;
			}
			int typeStart = position + 4;
			int dataLength = (int) length;
			String type = new String(content, typeStart, 4, StandardCharsets.US_ASCII);
			if (first && !type.equals("IHDR")) {
				return false;
			}
			first = false;
			CRC32 crc = new CRC32();
			crc.update(content, typeStart, 4 + dataLength);
			if (crc.getValue() != readUnsignedInt(content, typeStart + 4 + dataLength)) {
				return false;
			}
			position = typeStart + 4 + dataLength + 4;
			if (type.equals("IEND")) {
				return dataLength == 0 && position == content.length;
			}
		}
		return false;
	}

	/** Ends with {@code %%EOF}, optionally followed by whitespace. */
	private static boolean isCompletePdf(byte[] content) {
		int end = content.length;
		while (end > 0 && isPdfWhitespace(content[end - 1])) {
			end--;
		}
		if (end < PDF_EOF.length) {
			return false;
		}
		for (int i = 0; i < PDF_EOF.length; i++) {
			if (content[end - PDF_EOF.length + i] != PDF_EOF[i]) {
				return false;
			}
		}
		return true;
	}

	/**
	 * Scans every PDF name token ({@code /Name}) outside stream data, decoding {@code #xx}
	 * escapes. Stream data ({@code stream} to {@code endstream}) is binary, usually compressed, and
	 * skipped: scanning it would reject ordinary files on chance byte sequences.
	 */
	private static boolean hasActivePdfContent(byte[] content) {
		int i = 0;
		while (i < content.length) {
			if (isStreamStart(content, i)) {
				int end = indexOf(content, PDF_END_STREAM, i + PDF_STREAM.length, false);
				if (end < 0) {
					// An unterminated stream is malformed; refuse rather than guess.
					return true;
				}
				i = end + PDF_END_STREAM.length;
				continue;
			}
			if (content[i] != '/') {
				i++;
				continue;
			}
			StringBuilder name = new StringBuilder();
			int j = i + 1;
			while (j < content.length && !isPdfDelimiter(content[j]) && !isPdfWhitespace(content[j])) {
				if (content[j] == '#' && j + 2 < content.length && isHex(content[j + 1]) && isHex(content[j + 2])) {
					name.append((char) Integer.parseInt(new String(content, j + 1, 2, StandardCharsets.US_ASCII), 16));
					j += 3;
				}
				else {
					name.append((char) (content[j] & 0xFF));
					j++;
				}
				if (name.length() > 64) {
					break;
				}
			}
			if (ACTIVE_PDF_NAMES.contains(name.toString())) {
				return true;
			}
			i = Math.max(j, i + 1);
		}
		return false;
	}

	/** The {@code stream} keyword: not preceded by a letter, followed by an end of line. */
	private static boolean isStreamStart(byte[] content, int i) {
		if (content[i] != 's' || !matchesAt(content, PDF_STREAM, i)) {
			return false;
		}
		int after = i + PDF_STREAM.length;
		if (after >= content.length || (content[after] != '\r' && content[after] != '\n')) {
			return false;
		}
		return i == 0 || !Character.isLetter((char) (content[i - 1] & 0xFF));
	}

	private static boolean hasZipArchive(byte[] content) {
		int from = Math.max(0, content.length - ZIP_TAIL_SEARCH_BYTES);
		return indexOf(content, ZIP_END_OF_CENTRAL_DIRECTORY, from, false) >= 0;
	}

	private static boolean hasMarkup(byte[] content) {
		return MARKUP_MARKERS.stream().anyMatch(marker -> indexOf(content, marker, 0, true) >= 0);
	}

	/** Index of {@code pattern} in {@code content} from {@code from}, ASCII case-insensitive if asked. */
	private static int indexOf(byte[] content, byte[] pattern, int from, boolean ignoreCase) {
		outer: for (int i = from; i <= content.length - pattern.length; i++) {
			for (int j = 0; j < pattern.length; j++) {
				byte actual = ignoreCase ? toLowerAscii(content[i + j]) : content[i + j];
				if (actual != pattern[j]) {
					continue outer;
				}
			}
			return i;
		}
		return -1;
	}

	private static boolean startsWith(byte[] content, byte[] prefix) {
		return matchesAt(content, prefix, 0);
	}

	private static boolean matchesAt(byte[] content, byte[] pattern, int offset) {
		if (offset + pattern.length > content.length) {
			return false;
		}
		for (int i = 0; i < pattern.length; i++) {
			if (content[offset + i] != pattern[i]) {
				return false;
			}
		}
		return true;
	}

	private static long readUnsignedInt(byte[] content, int offset) {
		return ((content[offset] & 0xFFL) << 24) | ((content[offset + 1] & 0xFFL) << 16)
				| ((content[offset + 2] & 0xFFL) << 8) | (content[offset + 3] & 0xFFL);
	}

	private static byte toLowerAscii(byte value) {
		return (value >= 'A' && value <= 'Z') ? (byte) (value + ('a' - 'A')) : value;
	}

	private static boolean isPdfWhitespace(byte value) {
		return value == 0 || value == '\t' || value == '\n' || value == '\f' || value == '\r' || value == ' ';
	}

	private static boolean isPdfDelimiter(byte value) {
		return value == '(' || value == ')' || value == '<' || value == '>' || value == '[' || value == ']'
				|| value == '{' || value == '}' || value == '/' || value == '%';
	}

	private static boolean isHex(byte value) {
		return (value >= '0' && value <= '9') || (value >= 'a' && value <= 'f') || (value >= 'A' && value <= 'F');
	}

	private static byte[] ascii(String value) {
		return value.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.US_ASCII);
	}

}
