package com.scanitall.app

import com.scanitall.app.core.Csv
import com.scanitall.app.core.JpegInfo
import com.scanitall.app.core.LinkCheck
import com.scanitall.app.core.OcrLine
import com.scanitall.app.core.Payload
import com.scanitall.app.core.PayloadBuilder
import com.scanitall.app.core.PayloadParser
import com.scanitall.app.core.PdfPage
import com.scanitall.app.core.PdfWriter
import com.scanitall.app.pdf.PageMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.time.Instant
import javax.imageio.ImageIO

class CoreTest {
    private fun parse(s: String, f: String = "QR code") = PayloadParser.parse(s, f)

    @Test fun wifiRoundTripsSpecialCharacters() {
        val made = PayloadBuilder.wifi("Cafe; \"5G\"", "p:a;s,s\\w", "WPA", true)
        assertEquals(Payload.Wifi("Cafe; \"5G\"", "p:a;s,s\\w", "WPA", true), parse(made))
        assertEquals(Payload.Wifi("Guest", "", "", false), parse(PayloadBuilder.wifi("Guest", "", "WPA", false)))
    }

    @Test fun contactRoundTrip() {
        val c = parse(PayloadBuilder.contact("Asha Rao, PhD", "+911234567890", "a@b.in", "Acme; Co", "https://a.in")) as Payload.Contact
        assertEquals("Asha Rao, PhD", c.name)
        assertEquals(listOf("+911234567890"), c.phones)
        assertEquals(listOf("a@b.in"), c.emails)
        assertEquals("https://a.in", c.url)
    }

    @Test fun vCardWithParamsGroupsAndFolding() {
        val c = parse("BEGIN:VCARD\r\nVERSION:3.0\r\nN:Doe;Jane;;Dr\r\nitem1.TEL;TYPE=CELL:+1 555\r\nTEL;TYPE=WORK:777\r\nTITLE:Lead En\r\n gineer\r\nEND:VCARD") as Payload.Contact
        assertEquals("Dr Jane Doe", c.name)
        assertEquals(listOf("+1 555", "777"), c.phones)
        assertEquals("Lead Engineer", c.jobTitle)
    }

    @Test fun meCard() {
        val c = parse("MECARD:N:Doe,Jane;TEL:123;TEL:456;EMAIL:j@d.com;;") as Payload.Contact
        assertEquals("Jane Doe", c.name)
        assertEquals(listOf("123", "456"), c.phones)
    }

    @Test fun messagesAndMail() {
        assertEquals(Payload.Email("a+b@c.com", "Hi & bye", "1+1"), parse(PayloadBuilder.email("a+b@c.com", "Hi & bye", "1+1")))
        assertEquals(Payload.Sms("+91999", "see you at 5:30?"), parse(PayloadBuilder.sms("+91999", "see you at 5:30?")))
        assertEquals(Payload.Sms("123", "hello there"), parse("sms:123?body=hello%20there"))
        assertEquals(Payload.Phone("+91 99"), parse("tel:+91%2099"))
    }

    @Test fun upiRoundTrip() {
        val p = parse(PayloadBuilder.upi("shop@okbank", "Tea & Co", "120.50", "2 cups")) as Payload.Payment
        assertEquals("shop@okbank", p.payeeId)
        assertEquals("Tea & Co", p.payeeName)
        assertEquals("120.50", p.amount)
        assertEquals("2 cups", p.note)
    }

    @Test fun events() {
        val e = parse("BEGIN:VCALENDAR\nBEGIN:VEVENT\nSUMMARY:Launch\nDTSTART:20270105T093000Z\nDTEND;TZID=Asia/Kolkata:20270105T160000\nEND:VEVENT\nEND:VCALENDAR") as Payload.Event
        assertEquals(Instant.parse("2027-01-05T09:30:00Z").toEpochMilli(), e.startMillis)
        assertEquals(Instant.parse("2027-01-05T10:30:00Z").toEpochMilli(), e.endMillis)
        val day = parse("BEGIN:VEVENT\nSUMMARY:Holiday\nDTSTART:20270126\nEND:VEVENT") as Payload.Event
        assertTrue(day.allDay)
    }

    @Test fun fallsBackToText() {
        assertTrue(parse("hello") is Payload.Text)
        assertTrue(parse("geo:999,1") is Payload.Text)
        assertTrue(parse("WIFI:T:WPA;;") is Payload.Text)
        assertTrue(parse("intent://x#Intent;end") is Payload.Text)
        assertTrue(parse("javascript:alert(1)") is Payload.Text)
        assertTrue(parse("5901234123457", "EAN-13") is Payload.Product)
        assertTrue(parse("5901234123457", "Code 128") is Payload.Text)
    }

    @Test fun linkWarnings() {
        assertEquals("evil.com", LinkCheck.host("https://bank.com@evil.com:443/x"))
        assertEquals("evil.com", LinkCheck.host("https://evil.com\\@bank.com/"))
        assertTrue(LinkCheck.warnings("https://example.com/a@b").isEmpty())
        assertEquals(2, LinkCheck.warnings("http://192.168.1.1/login").size)
        assertEquals(1, LinkCheck.warnings("https://xn--pple-43d.com").size)
        assertEquals(1, LinkCheck.warnings("https://bit.ly/abc").size)
    }

    @Test fun pageSelection() {
        assertEquals(setOf(0, 2, 3, 4), PageMath.parse("1, 3-5", 9))
        listOf("", "0", "10", "5-3", "1-2-3", "a", "2-", "-2").forEach { assertEquals(it, null, PageMath.parse(it, 9)) }
        assertEquals(listOf(1, 2, 0, 3), PageMath.move(4, setOf(0), 3))
        assertEquals(listOf(1, 3, 0, 2), PageMath.move(4, setOf(1, 3), 1))
        assertEquals(listOf(0, 1, 2, 3), PageMath.move(4, setOf(3), 4))
    }

    @Test fun csvEscapesQuotesAndFormulas() {
        assertEquals("\"a\"\"b\",\"'=1+1\",\"x\ny\"", Csv.row(listOf("a\"b", "=1+1", "x\ny")))
    }

    @Test fun pdfOffsetsAreExact() {
        fun jpeg(w: Int, h: Int, type: Int) = ByteArrayOutputStream().also { ImageIO.write(BufferedImage(w, h, type), "jpg", it) }.toByteArray()
        val color = jpeg(300, 400, BufferedImage.TYPE_INT_RGB)
        val gray = jpeg(400, 300, BufferedImage.TYPE_BYTE_GRAY)
        assertEquals(listOf(400, 300, 1), JpegInfo.read(gray).let { listOf(it.width, it.height, it.components) })
        val out = ByteArrayOutputStream()
        PdfWriter(out).writeDocument(listOf(
            PdfPage(listOf(OcrLine("Invoice (42) \\ total", .1f, .1f, .5f, .05f), OcrLine("नमस्ते", .1f, .3f, .5f, .05f))) { color },
            PdfPage(emptyList()) { gray },
        ))
        val pdf = out.toString(Charsets.ISO_8859_1)
        val xref = pdf.substringAfter("startxref\n").substringBefore('\n').toInt()
        assertTrue(pdf.startsWith("xref", xref))
        val entries = Regex("(\\d{10}) 00000 n").findAll(pdf.substring(xref)).map { it.groupValues[1].toInt() }.toList()
        assertEquals(9, entries.size)
        entries.forEachIndexed { i, o -> assertTrue(pdf.startsWith("${i + 1} 0 obj", o)) }
        assertTrue("(Invoice \\(42\\) \\\\ total) Tj" in pdf)
        assertTrue("/DeviceGray" in pdf)
    }
}
