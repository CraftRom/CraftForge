package com.craftforge.app.util

import android.content.Context
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/** @param host адреса сервера; є лише в режимі [Mode.HOST]. */
data class DnsChoice(val mode: Mode, val host: String? = null) {
    /** [AUTO] шифрує запити, якщо сервер мережі це вміє. */
    enum class Mode(internal val key: String) { AUTO("opportunistic"), OFF("off"), HOST("hostname") }
}

enum class DnsServer(val title: String, val host: String) {
    ADGUARD("AdGuard", "dns.adguard-dns.com"),
    ADGUARD_FAMILY("AdGuard Family", "family.adguard-dns.com"),
    CLOUDFLARE("Cloudflare", "one.one.one.one"),
    CLOUDFLARE_SECURITY("Cloudflare Security", "security.cloudflare-dns.com"),
    QUAD9("Quad9", "dns.quad9.net"),
    GOOGLE("Google", "dns.google")
}

enum class DnsResult { DONE, BAD_ADDRESS, NO_ANSWER, REFUSED }

/** Приватний DNS самого Android. Викликати поза головним потоком. */
class PrivateDns internal constructor(private val exec: (String) -> RootManager.CmdResult, private val answers: (String) -> Boolean) {

    /** @return null, якщо налаштування прочитати не вдалося. */
    fun read(): DnsChoice? {
        val result = exec("settings get global $MODE; settings get global $HOST")
        val lines = result.out.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (!result.ok || lines.size != 2) return null
        // Поки користувач нічого не вибирав, ключа немає, і Android діє автоматично.
        val mode = DnsChoice.Mode.entries.firstOrNull { it.key == lines[0] } ?: DnsChoice.Mode.AUTO
        return DnsChoice(mode, lines[1].takeIf { mode == DnsChoice.Mode.HOST && it != "null" })
    }

    fun set(choice: DnsChoice): DnsResult {
        val host = choice.host
        if (choice.mode == DnsChoice.Mode.HOST) {
            if (host == null || clean(host) != host) return DnsResult.BAD_ADDRESS
            // Із сервером, який не відповідає, Android лишає телефон без інтернету.
            if (!answers(host)) return DnsResult.NO_ANSWER
        }
        // Спершу адреса: режим без неї теж лишив би телефон без інтернету.
        val address = if (host != null) "settings put global $HOST ${RootManager.shellQuote(host)}; " else ""
        exec("${address}settings put global $MODE ${choice.mode.key}")
        return if (read() == choice) DnsResult.DONE else DnsResult.REFUSED
    }

    companion object {
        private const val MODE = "private_dns_mode"
        private const val HOST = "private_dns_specifier"
        private const val PORT = 853
        private const val TIMEOUT_MS = 5_000
        private val NAME = Regex("(?=.{4,253}$)(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+(?=[a-z0-9-]*[a-z])[a-z0-9-]{2,63}")

        fun open(context: Context) = PrivateDns(SettingsShell.open(context), ::connects)

        /** Android приймає лише назву сервера: ні IP, ні посилання. @return null, якщо [text] нею не є. */
        fun clean(text: String): String? = text.trim().lowercase().removePrefix("tls://").removeSuffix("/").takeIf(NAME::matches)

        /** Та сама перевірка, що й у Android: сертифікат має бути виданий саме на цю назву. */
        private fun connects(host: String): Boolean = runCatching {
            Socket().use { plain ->
                plain.connect(InetSocketAddress(host, PORT), TIMEOUT_MS)
                plain.soTimeout = TIMEOUT_MS
                (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(plain, host, PORT, true).use { socket ->
                    socket as SSLSocket
                    socket.sslParameters = socket.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
                    socket.startHandshake()
                }
            }
        }.isSuccess
    }
}
