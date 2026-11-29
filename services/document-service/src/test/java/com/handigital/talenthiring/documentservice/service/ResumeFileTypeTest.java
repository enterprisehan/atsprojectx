package com.handigital.talenthiring.documentservice.service;

import com.handigital.talenthiring.documentservice.testsupport.ResumeSamples;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Arrays;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * F6a: byte-level structure checks for the internal resume upload — PDF and
 * DOCX only. Structural checks reject malformed and obviously active files;
 * they do not prove a file is safe (malware scanning is separate).
 */
class ResumeFileTypeTest {

    @Test
    void acceptsWellFormedPdfAndDocx_includingOrdinaryOpenActionAndHyperlinks() {
        assertThat(ResumeFileType.detect(ResumeSamples.pdf("x"))).contains(ResumeFileType.PDF);
        assertThat(ResumeFileType.detect(ResumeSamples.docx())).contains(ResumeFileType.DOCX);
        assertThat(ResumeFileType.detect(ResumeSamples.docxWithExternalHyperlink())).contains(ResumeFileType.DOCX);
    }

    @Test
    void legacyDocIsRefused() {
        assertThat(ResumeFileType.detect(ResumeSamples.doc())).isEmpty();
    }

    @Test
    void otherTypesAndMalformedFilesAreRefused() {
        for (byte[] data : new byte[][]{
                ResumeSamples.text(), ResumeSamples.png(), ResumeSamples.windowsExecutable(),
                ResumeSamples.truncatedPdf(), ResumeSamples.otherZip(),
                Arrays.copyOf(ResumeSamples.docx(), 40), new byte[0], {'P', 'K', 3, 4}}) {
            assertThat(ResumeFileType.detect(data)).isEmpty();
        }
        assertThat(ResumeFileType.detect(null)).isEmpty();
    }

    @Test
    void macroActiveXAndEmbeddedContentIsRefused_inAnyCaseOrPlace() {
        Map<String, byte[]> hostile = Map.of(
                "docm renamed docx", ResumeSamples.docm(),
                "macro content type only", ResumeSamples.docxDeclaringMacroContentType(),
                "case-variant VBA part elsewhere", ResumeSamples.docxWithCaseVariantVbaPart(),
                "ActiveX part", ResumeSamples.docxWithActiveX(),
                "embedded OLE object", ResumeSamples.docxWithEmbeddedOleObject(),
                "external template", ResumeSamples.docxWithExternalTemplate(),
                "macro-enabled main part", ResumeSamples.docxWithWrongMainType());
        hostile.forEach((what, data) -> assertThat(ResumeFileType.detect(data)).as(what).isEmpty());
    }

    @Test
    void zipConfusionAndBombsAreRefused() {
        assertThat(ResumeFileType.detect(ResumeSamples.docxWithMismatchedLocalHeader())).as("local != central").isEmpty();
        assertThat(ResumeFileType.detect(ResumeSamples.docxWithCaseCollidingNames())).as("case collision").isEmpty();
        assertThat(ResumeFileType.detect(ResumeSamples.docxWithBombDeclaration())).as("ratio").isEmpty();
        assertThat(ResumeFileType.detect(ResumeSamples.docxWithOversizedContentTypes())).as("inflate cap").isEmpty();
    }

    @Test
    void xmlWithADtdIsRefused_noEntityIsEverResolved() {
        assertThat(ResumeFileType.detect(ResumeSamples.docxWithDtd())).isEmpty();
    }

    @Test
    void corruptCentralDirectoryOffsets_areRejectedWithoutThrowing() {
        byte[] docx = ResumeSamples.docx();
        int eocd = docx.length - 22;
        for (int field : new int[]{10, 12, 16}) {
            byte[] corrupt = docx.clone();
            corrupt[eocd + field] = (byte) 0xFF;
            corrupt[eocd + field + 1] = (byte) 0x7F;
            assertThat(ResumeFileType.detect(corrupt)).isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"/JavaScript", "/JS", "/Launch", "/EmbeddedFile", "/EmbeddedFiles", "/RichMedia",
            "/XFA", "/GoToE", "/J#61vaScript", "/#4A#53", "/L#61unch", "/Embedded#46ile"})
    void pdfActiveContentNames_includingEscapedForms_areRefused(String name) {
        assertThat(ResumeFileType.detect(ResumeSamples.pdfWithName(name))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/JSON", "/Javascripts", "/OpenAction", "/URI", "/GoTo"})
    void similarButHarmlessNames_areNotFalsePositives(String name) {
        assertThat(ResumeFileType.detect(ResumeSamples.pdfWithName(name))).contains(ResumeFileType.PDF);
    }

    @ParameterizedTest
    @CsvSource({
            "cv.pdf, cv.pdf",
            "CV.PDF, CV.pdf",
            "cv, cv.pdf",
            "../../etc/cv.pdf, cv.pdf",
            "C:\\Users\\me\\cv.pdf, cv.pdf",
            ".pdf, resume.pdf",
            "'  ', resume.pdf",
            "my <script> cv.pdf, my script cv.pdf"
    })
    void safeFilename_stripsPathsAndUnsafeCharacters_andKeepsTheDetectedExtension(String requested, String expected) {
        assertThat(ResumeFileType.PDF.safeFilename(requested)).isEqualTo(expected);
    }

    @Test
    void safeFilename_stripsBidiOverrides() {
        assertThat(ResumeFileType.PDF.safeFilename("cv\u202Efdp.pdf")).isEqualTo("cvfdp.pdf");
    }

    @ParameterizedTest
    @ValueSource(strings = {"cv.docx", "cv.doc", "cv.exe", "cv.pdf.html", "cv.txt"})
    void safeFilename_refusesAnExtensionThatDoesNotMatchTheContent(String requested) {
        assertThat(ResumeFileType.PDF.safeFilename(requested)).isNull();
    }

    @Test
    void safeFilename_isBoundedTo255Characters() {
        assertThat(ResumeFileType.DOCX.safeFilename("a".repeat(400) + ".docx")).hasSizeLessThanOrEqualTo(255);
    }
}
