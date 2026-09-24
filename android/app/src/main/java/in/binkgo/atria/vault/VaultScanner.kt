package `in`.binkgo.atria.vault

import com.google.mlkit.vision.documentscanner.GmsDocumentScanner
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning

/**
 * Google's scanner, returning one JPEG per page.
 *
 * Pages rather than a PDF: each page fits the 4 MiB ceiling on its own and
 * gets its own preview, while a ten-page PDF would often be too large for the
 * vault to accept at all.
 */
object VaultScanner {
    const val PAGE_LIMIT = 10

    fun client(): GmsDocumentScanner =
        GmsDocumentScanning.getClient(
            GmsDocumentScannerOptions.Builder()
                .setGalleryImportAllowed(true)
                .setPageLimit(PAGE_LIMIT)
                .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
                .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
                .build()
        )
}
