package app.mpvnova.player.library

import android.util.Base64
import java.net.*
import java.io.*
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

internal object LibraryDevicePairing {

    private const val PREFIX = "RZPAIR:1:"
    private const val LIMIT = 1024 * 1024
    private val random = SecureRandom()

    private fun encode(b: ByteArray): String =
        Base64.encodeToString(
            b, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )

    private fun decode(s: String): ByteArray =
        Base64.decode(s, Base64.URL_SAFE or Base64.NO_WRAP)

    private fun encrypt(key: ByteArray, data: ByteArray): ByteArray {
        val iv = ByteArray(12).also { random.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(key, "AES"),
            GCMParameterSpec(128, iv)
        )
        return iv + cipher.doFinal(data)
    }

    private fun decrypt(key: ByteArray, data: ByteArray): ByteArray {
        require(data.size >= 28)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(key, "AES"),
            GCMParameterSpec(128, data.copyOfRange(0, 12))
        )
        return cipher.doFinal(data.copyOfRange(12, data.size))
    }

    private fun localAddress(): InetAddress {
        val interfaces = NetworkInterface.getNetworkInterfaces()
        while (interfaces.hasMoreElements()) {
            val iface = interfaces.nextElement()
            if (!iface.isUp || iface.isLoopback) continue
            val addresses = iface.inetAddresses
            while (addresses.hasMoreElements()) {
                val address = addresses.nextElement()
                if (address is Inet4Address &&
                    address.isSiteLocalAddress) return address
            }
        }
        throw IOException("No local network")
    }

    class Receiver(
        private val callback: (ByteArray?) -> Unit
    ) {
        private val address = localAddress()
        private val key = ByteArray(32).also { random.nextBytes(it) }
        private val server = ServerSocket(0, 4, address)
        private val closed = AtomicBoolean(false)
        private val expires = android.os.SystemClock.elapsedRealtime() + 120000L

        val qr: String = PREFIX +
            address.hostAddress + ":" +
            server.localPort + ":" + encode(key)

        fun start() {
            Thread({
                var result: ByteArray? = null
                try {
                    while (!closed.get()) {
                        val remaining = expires -
                            android.os.SystemClock.elapsedRealtime()
                        if (remaining <= 0) break
                        server.soTimeout = remaining.toInt()
                        server.accept().use { socket ->
                            socket.soTimeout = minOf(
                                5000,
                                remaining.toInt()
                            )
                            try {
                                val input = DataInputStream(
                                    socket.getInputStream()
                                )
                                val size = input.readInt()
                                require(size in 28..(LIMIT + 28))
                                val packet = ByteArray(size)
                                input.readFully(packet)
                                val data = decrypt(key, packet)
                                require(data.size <= LIMIT)
                                if (closed.get() ||
                                    android.os.SystemClock.elapsedRealtime() >= expires
                                ) throw IOException("Expired")
                                result = data
                            } catch (_: Exception) {
                            }
                        }
                        if (result != null) break
                    }
                } catch (_: Exception) {
                } finally {
                    if (closed.compareAndSet(false, true)) {
                        runCatching { server.close() }
                        key.fill(0)
                        callback(result)
                    }
                }
            }, "rz-pair-receiver").start()
        }

        fun close() {
            if (closed.compareAndSet(false, true)) {
                runCatching { server.close() }
                key.fill(0)
            }
        }
    }

    fun send(qr: String, data: ByteArray) {
        require(qr.startsWith(PREFIX))
        require(data.size <= LIMIT)
        val parts = qr.removePrefix(PREFIX).split(":")
        require(parts.size == 3)
        require(parts[0].matches(Regex("[0-9.]{7,15}")))
        val address = InetAddress.getByName(parts[0])
        require(address is Inet4Address && address.isSiteLocalAddress)
        val port = parts[1].toInt()
        require(port in 1024..65535)
        val key = decode(parts[2])
        require(key.size == 32)
        try {
            val packet = encrypt(key, data)
            Socket().use { socket ->
                socket.connect(InetSocketAddress(address, port), 5000)
                socket.soTimeout = 5000
                val output = DataOutputStream(socket.getOutputStream())
                output.writeInt(packet.size)
                output.write(packet)
                output.flush()
            }
        } finally {
            key.fill(0)
        }
    }
}
