package io.github.ibralyam.sbhider

import android.content.Context
import android.util.Base64
import java.io.DataInputStream
import java.io.File
import java.io.OutputStream
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.Signature
import java.security.interfaces.RSAPrivateCrtKey
import java.security.spec.PKCS8EncodedKeySpec

/**
 * Talks to the device's own adbd over classic TCP on 127.0.0.1. It needs adbd listening once, for
 * example after `adb tcpip 5555` from a computer. The TLS protocol of Android 11 wireless debugging
 * is not implemented. Commands run as the shell user (uid 2000).
 */
internal object AdbExecutor : Executor {
    override val mode = ExecMode.ADB

    const val DEFAULT_PORT = 5555

    @Volatile var context: Context? = null
    @Volatile var port: Int = DEFAULT_PORT

    private const val CNXN = 0x4e584e43
    private const val AUTH = 0x48545541
    private const val OPEN = 0x4e45504f
    private const val OKAY = 0x59414b4f
    private const val WRTE = 0x45545257
    private const val CLSE = 0x45534c43
    private const val VERSION = 0x01000001
    private const val MAX_DATA = 256 * 1024
    private const val AUTH_TOKEN = 1
    private const val AUTH_SIGNATURE = 2
    private const val AUTH_RSAPUBLICKEY = 3
    private const val MARK = "__SBH_RC="
    private val SHA1_PREFIX = byteArrayOf(
        0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14,
    )

    private class Msg(val cmd: Int, val arg0: Int, val arg1: Int, val data: ByteArray)

    override fun run(command: String, timeoutMs: Long): ExecResult {
        val ctx = context ?: return ExecResult.unavailable("ADB backend has no context")
        val deadline = System.currentTimeMillis() + timeoutMs
        return try {
            Socket().use { socket ->
                try {
                    socket.connect(InetSocketAddress("127.0.0.1", port), 3000)
                } catch (t: Throwable) {
                    return ExecResult.unavailable("adbd is not listening on port $port")
                }
                socket.soTimeout = 2000
                val input = DataInputStream(socket.getInputStream())
                val output = socket.getOutputStream()
                val key = loadKey(ctx)
                if (!handshake(input, output, key, deadline)) {
                    return ExecResult.unavailable("adbd did not accept the key")
                }
                shell(input, output, command, deadline)
            }
        } catch (t: Throwable) {
            ExecResult.unavailable(t.message ?: "adb failed")
        }
    }

    private fun send(out: OutputStream, cmd: Int, arg0: Int, arg1: Int, data: ByteArray = ByteArray(0)) {
        val header = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
        header.putInt(cmd).putInt(arg0).putInt(arg1).putInt(data.size).putInt(0).putInt(cmd xor -1)
        out.write(header.array())
        if (data.isNotEmpty()) out.write(data)
        out.flush()
    }

    private fun read(input: DataInputStream, deadline: Long): Msg {
        while (true) {
            try {
                val raw = ByteArray(24)
                input.readFully(raw)
                val h = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
                val cmd = h.int
                val a0 = h.int
                val a1 = h.int
                val len = h.int
                if (len < 0 || len > MAX_DATA) throw IllegalStateException("bad adb frame")
                val data = ByteArray(len)
                if (len > 0) input.readFully(data)
                return Msg(cmd, a0, a1, data)
            } catch (_: java.net.SocketTimeoutException) {
                if (System.currentTimeMillis() > deadline) throw IllegalStateException("adb timed out")
            }
        }
    }

    private fun handshake(input: DataInputStream, out: OutputStream, key: PrivateKey, deadline: Long): Boolean {
        send(out, CNXN, VERSION, MAX_DATA, "host::sbhider\u0000".toByteArray())
        var sentKey = false
        var signed = false
        val authDeadline = maxOf(deadline, System.currentTimeMillis() + 30_000L)
        while (true) {
            val m = read(input, authDeadline)
            when (m.cmd) {
                CNXN -> return true
                AUTH -> {
                    if (m.arg0 != AUTH_TOKEN) continue
                    if (!signed) {
                        signed = true
                        val sig = Signature.getInstance("NONEwithRSA")
                        sig.initSign(key)
                        sig.update(SHA1_PREFIX)
                        sig.update(m.data)
                        send(out, AUTH, AUTH_SIGNATURE, 0, sig.sign())
                    } else if (!sentKey) {
                        sentKey = true
                        send(out, AUTH, AUTH_RSAPUBLICKEY, 0, publicBlob(key as RSAPrivateCrtKey))
                    } else {
                        return false
                    }
                }
            }
        }
    }

    private fun shell(input: DataInputStream, out: OutputStream, command: String, deadline: Long): ExecResult {
        val wrapped = "($command) 2>&1; echo $MARK\$?"
        send(out, OPEN, 1, 0, ("shell:$wrapped\u0000").toByteArray())
        val text = StringBuilder()
        var remote = 0
        while (true) {
            val m = read(input, deadline)
            when (m.cmd) {
                OKAY -> remote = m.arg0
                WRTE -> {
                    text.append(String(m.data))
                    send(out, OKAY, 1, m.arg0)
                }
                CLSE -> break
            }
            if (System.currentTimeMillis() > deadline) {
                return ExecResult(false, -1, text.toString())
            }
        }
        val body = text.toString()
        val at = body.lastIndexOf(MARK)
        if (at < 0) return ExecResult(false, -1, body)
        val code = body.substring(at + MARK.length).trim().toIntOrNull() ?: -1
        return ExecResult(code == 0, code, body.substring(0, at))
    }

    private fun loadKey(ctx: Context): PrivateKey {
        val file = File(ctx.filesDir, "adbkey")
        if (file.exists()) {
            try {
                return KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(file.readBytes()))
            } catch (_: Throwable) {
                file.delete()
            }
        }
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        file.writeBytes(pair.private.encoded)
        return pair.private
    }

    private fun publicBlob(key: RSAPrivateCrtKey): ByteArray {
        val n = key.modulus
        val words = 64
        val two32 = BigInteger.ONE.shiftLeft(32)
        val n0inv = n.mod(two32).modInverse(two32).negate().mod(two32).toLong().toInt()
        val rr = BigInteger.ONE.shiftLeft(2048).pow(2).mod(n)
        val buf = ByteBuffer.allocate(4 + 4 + 256 + 256 + 4).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(words).putInt(n0inv)
        buf.put(littleEndian(n, 256)).put(littleEndian(rr, 256))
        buf.putInt(key.publicExponent.toInt())
        val encoded = Base64.encode(buf.array(), Base64.NO_WRAP)
        return encoded + " sbhider@device\u0000".toByteArray()
    }

    private fun littleEndian(value: BigInteger, size: Int): ByteArray {
        val be = value.toByteArray()
        val out = ByteArray(size)
        for (i in 0 until size) {
            val j = be.size - 1 - i
            out[i] = if (j >= 0) be[j] else 0
        }
        return out
    }
}
