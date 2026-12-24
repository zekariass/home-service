package com.homeservice.api.shared.storage;

import static com.homeservice.api.shared.storage.TestFiles.ascii;
import static com.homeservice.api.shared.storage.TestFiles.concat;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.util.Arrays;

import org.junit.jupiter.api.Test;

import com.homeservice.api.shared.storage.UploadRejectedException.Reason;

class ContentInspectorTests {

	@Test
	void detectsWellFormedFilesFromTheirBytes() {
		assertThat(ContentInspector.inspect(TestFiles.jpeg())).isEqualTo(FileContentType.JPEG);
		assertThat(ContentInspector.inspect(TestFiles.png())).isEqualTo(FileContentType.PNG);
		assertThat(ContentInspector.inspect(TestFiles.pdf())).isEqualTo(FileContentType.PDF);
	}

	@Test
	void rejectsExecutablesMarkupAndArchivesAsUnrecognised() {
		assertRejected(TestFiles.windowsExecutable(), Reason.UNRECOGNISED_CONTENT);
		assertRejected(TestFiles.html(), Reason.UNRECOGNISED_CONTENT);
		assertRejected(TestFiles.zip(), Reason.UNRECOGNISED_CONTENT);
		assertRejected(new byte[] { 0x7F, 'E', 'L', 'F', 2, 1, 1, 0 }, Reason.UNRECOGNISED_CONTENT);
	}

	@Test
	void rejectsAnImageWithAnArchiveAppended() {
		assertRejected(concat(TestFiles.jpeg(), TestFiles.zip()), Reason.SUSPICIOUS_CONTENT);
		assertRejected(concat(TestFiles.png(), TestFiles.zip()), Reason.SUSPICIOUS_CONTENT);
	}

	@Test
	void rejectsAnyDataAfterThePngEnd() {
		assertRejected(concat(TestFiles.png(), ascii("trailing")), Reason.SUSPICIOUS_CONTENT);
	}

	@Test
	void rejectsAnArchiveHiddenInsideAPngChunk() {
		// Structurally valid PNG (correct CRCs, IEND last) whose ancillary chunk holds a ZIP.
		byte[] polyglot = TestFiles.pngWithChunk("zzIP", TestFiles.zip());

		assertRejected(polyglot, Reason.SUSPICIOUS_CONTENT);
	}

	@Test
	void acceptsAPngWithAHarmlessAncillaryChunk() {
		assertThat(ContentInspector.inspect(TestFiles.pngWithChunk("tEXt", ascii("Comment\0fake test image"))))
			.isEqualTo(FileContentType.PNG);
	}

	@Test
	void rejectsAPngWithACorruptChunk() {
		byte[] png = TestFiles.png();
		png[png.length - 20] ^= 0x01;

		assertRejected(png, Reason.SUSPICIOUS_CONTENT);
	}

	@Test
	void rejectsATruncatedJpeg() {
		byte[] jpeg = TestFiles.jpeg();

		assertRejected(Arrays.copyOf(jpeg, jpeg.length - 2), Reason.SUSPICIOUS_CONTENT);
	}

	@Test
	void rejectsScriptInsideAnImage() {
		byte[] script = TestFiles.pngWithChunk("tEXt", ascii("Comment\0<SCRIPT>alert(1)</SCRIPT>"));

		assertRejected(script, Reason.SUSPICIOUS_CONTENT);
	}

	@Test
	void rejectsPdfWithJavaScriptOrLaunchActions() {
		assertRejected(pdfWith("/OpenAction << /S /JavaScript /JS (app.alert(1)) >>"), Reason.SUSPICIOUS_CONTENT);
		assertRejected(pdfWith("/OpenAction << /S /Launch /F (cmd.exe) >>"), Reason.SUSPICIOUS_CONTENT);
		assertRejected(pdfWith("/Names << /EmbeddedFiles 5 0 R >>"), Reason.SUSPICIOUS_CONTENT);
	}

	@Test
	void rejectsPdfJavaScriptHiddenBehindNameEscapes() {
		assertRejected(pdfWith("/OpenAction << /S /J#61vaScript >>"), Reason.SUSPICIOUS_CONTENT);
	}

	@Test
	void ignoresActiveContentNamesInsideStreamData() {
		// Stream data is binary; a chance "/JS" byte sequence there must not reject the file.
		byte[] pdf = ascii("""
				%PDF-1.4
				1 0 obj << /Length 8 >>
				stream
				/JS (x)
				endstream
				endobj
				trailer << /Root 1 0 R >>
				%%EOF
				""");

		assertThat(ContentInspector.inspect(pdf)).isEqualTo(FileContentType.PDF);
	}

	@Test
	void rejectsPdfWithDataAfterTheEnd() {
		assertRejected(concat(TestFiles.pdf(), ascii("<script>")), Reason.SUSPICIOUS_CONTENT);
		assertRejected(concat(TestFiles.pdf(), TestFiles.zip()), Reason.SUSPICIOUS_CONTENT);
	}

	private static byte[] pdfWith(String catalogEntry) {
		return ascii("%PDF-1.4\n1 0 obj << /Type /Catalog " + catalogEntry + " >> endobj\ntrailer << /Root 1 0 R >>\n%%EOF\n");
	}

	private static void assertRejected(byte[] content, Reason reason) {
		assertThatExceptionOfType(UploadRejectedException.class).isThrownBy(() -> ContentInspector.inspect(content))
			.satisfies(ex -> assertThat(ex.reason()).isEqualTo(reason));
	}

}
