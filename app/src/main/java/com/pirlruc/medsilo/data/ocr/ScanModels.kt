package com.pirlruc.medsilo.data.ocr

import com.pirlruc.medsilo.domain.lab.parse.ParsedReport

/** How a scan ended. Nothing is persisted by a scan. */
sealed interface ScanResult {
    /** [report] is `truncated` when the file had more pages than were read. [text] is the searchable report text. */
    data class Read(val report: ParsedReport, val text: String) : ScanResult

    /** The file held no recognisable text. */
    data object NoText : ScanResult

    data class Failed(val reason: ScanFailure) : ScanResult
}

/** Why a scan produced nothing. */
enum class ScanFailure {
    /** The vault closed (lock, eviction, person switch) during the scan. */
    LOCKED,

    /** The file could not be decrypted, decoded, or rendered. */
    UNREADABLE,

    /** An image is too large to decode safely. */
    TOO_LARGE,

    /** The recogniser failed. */
    RECOGNIZER_ERROR,

    /** The recogniser, or the wait for the process-wide permit, took too long. */
    TIMEOUT,
}
