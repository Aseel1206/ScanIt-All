package com.scanitall.app.core

import java.net.URLDecoder
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

enum class PayloadType(val label: String) {
    LINK("Link"), WIFI("Wi-Fi"), CONTACT("Contact"), PHONE("Phone"), EMAIL("Email"), SMS("Message"),
    LOCATION("Location"), EVENT("Event"), PAYMENT("Payment"), PRODUCT("Product"), TEXT("Text"),
}

private fun shown(vararg f: Pair<String, String>) = f.filter { it.second.isNotBlank() }

/** What a scanned string means. [fields] is the human-readable breakdown shown in the UI. */
sealed class Payload(val type: PayloadType) {
    abstract val title: String
    abstract val fields: List<Pair<String, String>>

    data class Link(val url: String) : Payload(PayloadType.LINK) {
        val host = LinkCheck.host(url)
        override val title get() = host.ifEmpty { url }
        override val fields get() = shown("Website" to host, "Full address" to url)
    }

    data class Wifi(val ssid: String, val password: String, val security: String, val hidden: Boolean) :
        Payload(PayloadType.WIFI) {
        override val title get() = ssid
        override val fields
            get() = shown("Network" to ssid, "Password" to password, "Security" to security.ifEmpty { "Open" })
    }

    data class Contact(
        val name: String, val phones: List<String> = emptyList(), val emails: List<String> = emptyList(),
        val org: String = "", val jobTitle: String = "", val address: String = "", val url: String = "",
    ) : Payload(PayloadType.CONTACT) {
        override val title get() = name.ifEmpty { org.ifEmpty { phones.firstOrNull() ?: "Contact" } }
        override val fields
            get() = shown(
                "Name" to name, "Phone" to phones.joinToString("\n"), "Email" to emails.joinToString("\n"),
                "Company" to org, "Job title" to jobTitle, "Address" to address, "Website" to url,
            )
    }

    data class Phone(val number: String) : Payload(PayloadType.PHONE) {
        override val title get() = number
        override val fields get() = shown("Number" to number)
    }

    data class Email(val to: String, val subject: String = "", val body: String = "") : Payload(PayloadType.EMAIL) {
        override val title get() = to.ifEmpty { "Email" }
        override val fields get() = shown("To" to to, "Subject" to subject, "Message" to body)
    }

    data class Sms(val number: String, val body: String = "") : Payload(PayloadType.SMS) {
        override val title get() = number.ifEmpty { "Message" }
        override val fields get() = shown("To" to number, "Message" to body)
    }

    data class Location(val lat: Double, val lon: Double, val query: String = "") : Payload(PayloadType.LOCATION) {
        override val title get() = query.ifEmpty { "$lat, $lon" }
        override val fields get() = shown("Place" to query, "Coordinates" to "$lat, $lon")
    }

    data class Event(
        val name: String, val startMillis: Long?, val endMillis: Long?, val allDay: Boolean,
        val location: String = "", val description: String = "",
    ) : Payload(PayloadType.EVENT) {
        override val title get() = name.ifEmpty { "Event" }
        override val fields
            get() = shown(
                "Event" to name, "Starts" to format(startMillis), "Ends" to format(endMillis),
                "Where" to location, "Details" to description,
            )

        private fun format(ms: Long?): String {
            if (ms == null) return ""
            val instant = Instant.ofEpochMilli(ms)
            return if (allDay) instant.atZone(ZoneOffset.UTC).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
            else instant.atZone(ZoneId.systemDefault())
                .format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT))
        }
    }

    data class Payment(val uri: String, val payeeId: String, val payeeName: String, val amount: String, val note: String) :
        Payload(PayloadType.PAYMENT) {
        override val title get() = payeeName.ifEmpty { payeeId }
        override val fields
            get() = shown(
                "Pay to" to payeeName, "UPI ID" to payeeId,
                "Amount" to if (amount.isEmpty()) "" else "₹$amount", "Note" to note,
            )
    }

    data class Product(val code: String) : Payload(PayloadType.PRODUCT) {
        override val title get() = code
        override val fields get() = shown("Barcode number" to code)
    }

    data class Text(val text: String) : Payload(PayloadType.TEXT) {
        override val title get() = text.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(120) ?: "Empty"
        override val fields get() = shown("Text" to text)
    }
}

object PayloadParser {
    private val productFormats = setOf("EAN-13", "EAN-8", "UPC-A", "UPC-E")

    fun parse(raw: String, format: String = ""): Payload {
        val s = raw.trim()
        if (format in productFormats && s.isNotEmpty() && s.all(Char::isDigit)) return Payload.Product(s)
        return runCatching { parseStructured(s) }.getOrNull() ?: Payload.Text(raw)
    }

    private fun parseStructured(s: String): Payload? {
        fun has(prefix: String) = s.startsWith(prefix, ignoreCase = true)
        return when {
            has("http://") || has("https://") -> if (s.any(Char::isWhitespace)) null else Payload.Link(s)
            has("www.") && s.none(Char::isWhitespace) -> Payload.Link("https://$s")
            has("WIFI:") -> wifi(s)
            has("MECARD:") -> meCard(s)
            has("BEGIN:VCARD") -> vCard(s)
            has("BEGIN:VEVENT") || has("BEGIN:VCALENDAR") -> event(s)
            has("tel:") -> Payload.Phone(decode(s.drop(4)))
            has("mailto:") -> mailto(s.drop(7))
            has("MATMSG:") -> splitAll(s.drop(7)).toMap().let { f ->
                Payload.Email(f["TO"].orEmpty(), f["SUB"].orEmpty(), f["BODY"].orEmpty())
            }
            has("smsto:") || has("sms:") -> sms(s.substringAfter(':'))
            has("geo:") -> geo(s.drop(4))
            has("upi://pay") -> {
                val q = query(s.substringAfter('?', ""))
                if (q["pa"].isNullOrBlank()) null
                else Payload.Payment(s, q["pa"].orEmpty(), q["pn"].orEmpty(), q["am"].orEmpty(), q["tn"].orEmpty())
            }
            else -> null
        }
    }

    private fun wifi(s: String): Payload? {
        val f = splitAll(s.drop(5)).toMap()
        val ssid = f["S"] ?: return null
        val security = f["T"].orEmpty().let { if (it.equals("nopass", true)) "" else it }
        return Payload.Wifi(ssid, f["P"].orEmpty(), security, f["H"].equals("true", true))
    }

    private fun meCard(s: String): Payload {
        val all = splitAll(s.drop(7))
        fun one(k: String) = all.firstOrNull { it.first == k }?.second.orEmpty()
        val name = one("N").split(',').map(String::trim).filter(String::isNotEmpty).reversed().joinToString(" ")
        return Payload.Contact(
            name, all.filter { it.first == "TEL" }.map { it.second }, all.filter { it.first == "EMAIL" }.map { it.second },
            org = one("ORG"), address = one("ADR"), url = one("URL"),
        )
    }

    /** One "KEY;PARAM=X:value" line of a vCard or iCalendar file. */
    private class Line(val key: String, val params: String, val value: String)

    private fun lines(s: String): List<Line> =
        s.replace("\r\n", "\n").replace(Regex("\n[ \t]"), "").split('\n').mapNotNull { l ->
            val colon = l.indexOf(':')
            if (colon <= 0) return@mapNotNull null
            val head = l.substring(0, colon)
            // "item1.TEL" style group prefixes are dropped.
            Line(
                head.substringBefore(';').substringAfter('.').uppercase(),
                head.substringAfter(';', ""),
                unescape(l.substring(colon + 1).trim(), newlines = true),
            )
        }

    private fun vCard(s: String): Payload {
        val l = lines(s)
        fun one(k: String) = l.firstOrNull { it.key == k }?.value.orEmpty()
        fun parts(v: String) = v.split(';').map(String::trim).filter(String::isNotEmpty)
        val n = one("N").split(';').map(String::trim)
        val name = one("FN").ifBlank {
            // Stored as family;given;middle;prefix
            listOf(3, 1, 2, 0).mapNotNull(n::getOrNull).filter(String::isNotEmpty).joinToString(" ")
        }
        return Payload.Contact(
            name = name,
            phones = l.filter { it.key == "TEL" }.map { it.value.removePrefix("tel:") },
            emails = l.filter { it.key == "EMAIL" }.map { it.value },
            org = parts(one("ORG")).joinToString(", "), jobTitle = one("TITLE"),
            address = parts(one("ADR")).joinToString(", "), url = one("URL"),
        )
    }

    private fun event(s: String): Payload {
        val l = lines(s)
        fun line(k: String) = l.firstOrNull { it.key == k }
        val start = line("DTSTART")
        return Payload.Event(
            name = line("SUMMARY")?.value.orEmpty(),
            startMillis = start?.let(::time), endMillis = line("DTEND")?.let(::time),
            allDay = start != null && 'T' !in start.value,
            location = line("LOCATION")?.value.orEmpty(), description = line("DESCRIPTION")?.value.orEmpty(),
        )
    }

    private fun time(l: Line): Long? = runCatching {
        val v = l.value
        if ('T' !in v) {
            LocalDate.parse(v, DateTimeFormatter.BASIC_ISO_DATE).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        } else {
            val tz = l.params.split(';').firstOrNull { it.startsWith("TZID=", true) }?.substringAfter('=')
            val zone: ZoneId = if (v.endsWith("Z")) ZoneOffset.UTC
            else tz?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: ZoneId.systemDefault()
            LocalDateTime.parse(v.removeSuffix("Z"), DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss"))
                .atZone(zone).toInstant().toEpochMilli()
        }
    }.getOrNull()

    private fun mailto(s: String): Payload {
        val q = query(s.substringAfter('?', "").replace("+", "%2B"))
        return Payload.Email(decode(s.substringBefore('?')), q["subject"].orEmpty(), q["body"].orEmpty())
    }

    private fun sms(s: String): Payload {
        val number = s.substringBefore('?').substringBefore(':')
        val body = if (':' in s) s.substringAfter(':')
        else query(s.substringAfter('?', "").replace("+", "%2B"))["body"].orEmpty()
        return Payload.Sms(number, body)
    }

    private fun geo(s: String): Payload? {
        val c = s.substringBefore('?').substringBefore(';').split(',')
        val lat = c.getOrNull(0)?.toDoubleOrNull() ?: return null
        val lon = c.getOrNull(1)?.toDoubleOrNull() ?: return null
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        return Payload.Location(lat, lon, query(s.substringAfter('?', ""))["q"].orEmpty())
    }

    /** Percent-decodes, keeping "+" literal (phone numbers, email addresses). */
    private fun decode(s: String) = runCatching { URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") }.getOrDefault(s)

    private fun query(q: String): Map<String, String> = q.split('&').filter { '=' in it }.associate {
        val v = it.substringAfter('=')
        it.substringBefore('=').lowercase() to runCatching { URLDecoder.decode(v, "UTF-8") }.getOrDefault(v)
    }

    /** Splits "K:V;K:V;;" on semicolons that are not backslash-escaped. */
    private fun splitAll(s: String): List<Pair<String, String>> {
        val parts = mutableListOf<String>()
        val cur = StringBuilder()
        var i = 0
        while (i < s.length) {
            when {
                s[i] == '\\' && i + 1 < s.length -> { cur.append(s[i]).append(s[i + 1]); i++ }
                s[i] == ';' -> { parts += cur.toString(); cur.clear() }
                else -> cur.append(s[i])
            }
            i++
        }
        if (cur.isNotEmpty()) parts += cur.toString()
        return parts.filter { ':' in it }
            .map { it.substringBefore(':').trim().uppercase() to unescape(it.substringAfter(':'), newlines = false) }
    }

    private fun unescape(s: String, newlines: Boolean): String {
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            if (s[i] == '\\' && i + 1 < s.length) {
                i++
                out.append(if (newlines && (s[i] == 'n' || s[i] == 'N')) '\n' else s[i])
            } else {
                out.append(s[i])
            }
            i++
        }
        return out.toString()
    }
}

/** Builds the strings that go inside generated codes. */
object PayloadBuilder {
    private fun esc(s: String) = buildString { s.forEach { if (it in "\\;,:\"") append('\\'); append(it) } }
    private fun vEsc(s: String) = s.replace("\\", "\\\\").replace("\n", "\\n").replace(",", "\\,").replace(";", "\\;")
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    fun wifi(ssid: String, password: String, security: String, hidden: Boolean) = buildString {
        append("WIFI:T:").append(if (password.isEmpty()) "nopass" else security).append(";S:").append(esc(ssid)).append(';')
        if (password.isNotEmpty()) append("P:").append(esc(password)).append(';')
        if (hidden) append("H:true;")
        append(';')
    }

    fun contact(name: String, phone: String, email: String, org: String, url: String) = buildList {
        add("BEGIN:VCARD"); add("VERSION:3.0"); add("N:${vEsc(name)};;;"); add("FN:${vEsc(name)}")
        if (org.isNotBlank()) add("ORG:${vEsc(org)}")
        if (phone.isNotBlank()) add("TEL:${phone.trim()}")
        if (email.isNotBlank()) add("EMAIL:${email.trim()}")
        if (url.isNotBlank()) add("URL:${url.trim()}")
        add("END:VCARD")
    }.joinToString("\n")

    fun link(s: String) = s.trim().let {
        if (it.isEmpty() || Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://.*").matches(it)) it else "https://$it"
    }

    fun email(to: String, subject: String, body: String): String {
        val q = listOf("subject" to subject, "body" to body).filter { it.second.isNotEmpty() }
            .joinToString("&") { "${it.first}=${enc(it.second)}" }
        return "mailto:${to.trim()}" + if (q.isEmpty()) "" else "?$q"
    }

    fun sms(number: String, body: String) = "smsto:${number.trim()}" + if (body.isEmpty()) "" else ":$body"

    fun upi(id: String, name: String, amount: String, note: String) =
        "upi://pay?pa=${enc(id.trim()).replace("%40", "@")}" +
            listOf("pn" to name, "am" to amount, "tn" to note).filter { it.second.isNotBlank() }
                .joinToString("") { "&${it.first}=${enc(it.second.trim())}" } + "&cu=INR"
}

/** Offline checks for things that commonly make a scanned link untrustworthy. Not a malware verdict. */
object LinkCheck {
    private val shorteners = setOf(
        "bit.ly", "tinyurl.com", "t.co", "goo.gl", "is.gd", "ow.ly", "cutt.ly", "rb.gy", "shorturl.at", "t.ly",
        "buff.ly", "tiny.cc",
    )

    private fun authority(url: String) = url.substringAfter("://").takeWhile { it !in "/\\?#" }

    fun host(url: String): String {
        val h = authority(url).substringAfterLast('@')
        return (if (h.startsWith("[")) h.substringBefore(']') + "]" else h.substringBefore(':')).lowercase()
    }

    fun warnings(url: String): List<String> = buildList {
        val host = host(url)
        if (url.startsWith("http://", true)) add("Not encrypted (http). Don't enter passwords or card details here.")
        if ('@' in authority(url)) add("Written to look like another site. It really opens $host.")
        if (host.startsWith("[") || Regex("\\d{1,3}(\\.\\d{1,3}){3}").matches(host)) {
            add("Goes to a raw IP address instead of a named website.")
        }
        if (host.split('.').any { it.startsWith("xn--") } || host.any { it.code > 127 }) {
            add("Uses special characters that can imitate a well-known name.")
        }
        if (host.removePrefix("www.") in shorteners) {
            add("Shortened link: the real destination is hidden until you open it.")
        }
    }
}

object Csv {
    fun row(cells: List<String>) = cells.joinToString(",") { cell ->
        // Scanned text is untrusted: a leading = + - @ would run as a formula in a spreadsheet.
        val safe = if (cell.isNotEmpty() && cell[0] in "=+-@\t\r") "'$cell" else cell
        "\"" + safe.replace("\"", "\"\"") + "\""
    }
}
