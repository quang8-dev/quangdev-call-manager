package com.quangdev.callmanager

import java.io.ByteArrayOutputStream
import java.util.Calendar
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object Report {
    data class Row(val label: String, val calls: Int, val seconds: Long)

    fun byEmployee(records: List<CallRecord>): List<Row> = group(records) { it.employeeName.ifEmpty { "Chưa gán" } }
    fun byApp(records: List<CallRecord>): List<Row> = group(records) { it.app }
    fun byDay(records: List<CallRecord>, days: Int = 14): List<Row> {
        val cal = Calendar.getInstance()
        val out = mutableListOf<Row>()
        for (i in days - 1 downTo 0) {
            val c = cal.clone() as Calendar
            c.add(Calendar.DAY_OF_YEAR, -i)
            val y = c.get(Calendar.YEAR); val d = c.get(Calendar.DAY_OF_YEAR)
            val list = records.filter {
                val rc = Calendar.getInstance().apply { timeInMillis = it.startedAt }
                rc.get(Calendar.YEAR) == y && rc.get(Calendar.DAY_OF_YEAR) == d
            }
            out.add(Row("%02d/%02d".format(c.get(Calendar.DAY_OF_MONTH), c.get(Calendar.MONTH) + 1),
                list.size, list.sumOf { it.durationSec }))
        }
        return out
    }
    private fun group(records: List<CallRecord>, key: (CallRecord) -> String): List<Row> =
        records.groupBy(key).map { (k, v) -> Row(k, v.size, v.sumOf { it.durationSec }) }
            .sortedByDescending { it.calls }

    fun filterPeriod(records: List<CallRecord>, period: String): List<CallRecord> {
        val now = System.currentTimeMillis()
        val span = when (period) {
            "today" -> { val c = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0) }
                now - c.timeInMillis }
            "week" -> 7L * 86400000
            "month" -> 30L * 86400000
            else -> Long.MAX_VALUE
        }
        return records.filter { now - it.startedAt <= span }
    }

    fun csv(records: List<CallRecord>): String {
        val sb = StringBuilder("﻿")
        sb.append("Ngày giờ;Nhân viên;Ứng dụng;Liên hệ;Số;Chiều;Thời lượng (giây);Loại;Thẻ;Quan trọng;Trạng thái Drive;Ghi chú;Tóm tắt\n")
        for (r in records) {
            val cells = listOf(Fmt.dateTime(r.startedAt), r.employeeName, r.app, r.contact, r.number,
                r.direction, r.durationSec.toString(), r.kind, r.tag, if (r.important) "Có" else "",
                r.uploadState, r.note, r.summary)
            sb.append(cells.joinToString(";") { "\"" + it.replace("\"", "\"\"").replace("\n", " ") + "\"" }).append("\n")
        }
        return sb.toString()
    }

    /** File .xlsx tối giản (OOXML) không cần thư viện ngoài. */
    fun xlsx(records: List<CallRecord>): ByteArray {
        fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            .replace("\"", "&quot;")
        val headers = listOf("Ngày giờ", "Nhân viên", "Ứng dụng", "Liên hệ", "Số", "Chiều",
            "Thời lượng (giây)", "Loại", "Thẻ", "Quan trọng", "Trạng thái Drive", "Ghi chú", "Tóm tắt")
        val rows = mutableListOf(headers)
        for (r in records) rows.add(listOf(Fmt.dateTime(r.startedAt), r.employeeName, r.app, r.contact,
            r.number, r.direction, r.durationSec.toString(), r.kind, r.tag,
            if (r.important) "Có" else "", r.uploadState, r.note, r.summary))
        val sheet = StringBuilder()
        sheet.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>""")
        rows.forEachIndexed { ri, row ->
            sheet.append("<row r=\"${ri + 1}\">")
            row.forEachIndexed { ci, cell ->
                val col = generateSequence(ci) { it / 26 - 1 }.takeWhile { it >= 0 }
                    .map { ('A' + it % 26) }.toList().reversed().joinToString("")
                sheet.append("<c r=\"$col${ri + 1}\" t=\"inlineStr\"><is><t>${esc(cell)}</t></is></c>")
            }
            sheet.append("</row>")
        }
        sheet.append("</sheetData></worksheet>")
        val files = mapOf(
            "[Content_Types].xml" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/><Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/></Types>""",
            "_rels/.rels" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/></Relationships>""",
            "xl/workbook.xml" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="Cuoc goi" sheetId="1" r:id="rId1"/></sheets></workbook>""",
            "xl/_rels/workbook.xml.rels" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/></Relationships>""",
            "xl/worksheets/sheet1.xml" to sheet.toString()
        )
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { zip ->
            for ((name, content) in files) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
        return bos.toByteArray()
    }
}
