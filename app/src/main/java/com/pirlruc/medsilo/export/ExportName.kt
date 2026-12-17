package com.pirlruc.medsilo.export

/**
 * The only names a plaintext export file may have. They are fixed ASCII and say nothing about the content, so the
 * name a receiving app sees never carries a title, a date or an id. MS-060 adds its own values here.
 */
enum class ExportName(val fileName: String, val mimeType: String) {
    /** One appointment as an iCalendar file. */
    EVENT("event.ics", "text/calendar"),
}
