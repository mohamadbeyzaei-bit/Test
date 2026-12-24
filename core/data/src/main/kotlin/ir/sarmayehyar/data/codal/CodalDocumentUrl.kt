package ir.sarmayehyar.data.codal

import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/** Resolves Codal's relative report links while rejecting external or insecure destinations. */
object CodalDocumentUrl {
    private val base = URI("https://codal.ir/")

    fun resolve(value: String?): String? {
        val raw = value?.trim()?.takeIf { it.isNotEmpty() && it.length <= 4096 } ?: return null
        return try {
            val candidate = URI(raw)
            val resolved = if (candidate.isAbsolute) candidate else base.resolve(candidate)
            val host = resolved.host?.lowercase() ?: return null
            val path = resolved.rawPath ?: return null
            if (!resolved.scheme.equals("https", ignoreCase = true) ||
                (host != "codal.ir" && !host.endsWith(".codal.ir")) ||
                (resolved.port != -1 && resolved.port != 443) ||
                resolved.userInfo != null || resolved.fragment != null ||
                path.isBlank() || !path.startsWith("/")
            ) return null
            resolved.normalize().toASCIIString()
        } catch (_: Exception) {
            null
        }
    }

    /** Adds or replaces the sheetId query parameter on a validated report URL. */
    fun sheet(value: String?, sheetId: Int): String? {
        if (sheetId !in 0..1000) return null
        val safe = resolve(value) ?: return null
        return try {
            val uri = URI(safe)
            val parts = uri.rawQuery.orEmpty().split('&')
                .filter { it.isNotEmpty() && it.substringBefore('=').let { key ->
                    !key.equals("sheetId", ignoreCase = true)
                } }
            val query = (parts + "sheetId=$sheetId").joinToString("&")
            val baseUrl = safe.substringBefore('?')
            "$baseUrl?$query"
        } catch (_: Exception) {
            null
        }
    }

    fun reportPage(letterSerial: String, letterType: Int? = null): String? {
        val serial = encodeSerial(letterSerial) ?: return null
        val type = letterType?.takeIf { it > 0 }?.toString() ?: "0"
        return "https://www.codal.ir/Reports/Decision.aspx?LetterSerial=$serial&rt=0&let=$type&ct=0&ft=-1"
    }

    fun pdf(letterSerial: String, letterType: Int): String? {
        val serial = encodeSerial(letterSerial) ?: return null
        if (letterType <= 0) return null
        return "https://www.codal.ir/DownloadFile.aspx?hs=$serial&ft=1005&let=$letterType"
    }

    fun excel(letterSerial: String): String? {
        val serial = encodeSerial(letterSerial) ?: return null
        return "https://excel.codal.ir/service/Excel/GetAll/$serial/0"
    }

    fun attachments(letterSerial: String): String? {
        val serial = encodeSerial(letterSerial) ?: return null
        return "https://www.codal.ir/Reports/Attachment.aspx?LetterSerial=$serial"
    }

    private fun encodeSerial(value: String): String? {
        val serial = value.trim().takeIf { it.isNotEmpty() && it.length <= 256 } ?: return null
        if (serial.any { it.isWhitespace() || it.isISOControl() }) return null
        return URLEncoder.encode(serial, StandardCharsets.UTF_8)
    }
}
