package com.nszconverter.link

import android.content.Context
import android.util.Base64
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * This device's identity for the device link: a P-256 key pair kept in the app's own storage. Its id is the first 8 bytes of the
 * public key's hash. Paired devices are remembered by their public key, so only they can talk to this one later.
 */
object Identity {
    private val kp = HashMap<String, KeyPair>()

    @Synchronized
    fun get(ctx: Context): KeyPair {
        val dir = File(ctx.filesDir, "link").apply { mkdirs() }
        kp[dir.absolutePath]?.let { return it }
        val priv = File(dir, "id.key"); val pub = File(dir, "id.pub")
        val kf = KeyFactory.getInstance("EC")
        val pair = runCatching {
            KeyPair(kf.generatePublic(X509EncodedKeySpec(pub.readBytes())), kf.generatePrivate(PKCS8EncodedKeySpec(priv.readBytes())))
        }.getOrElse {
            val g = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
            priv.writeBytes(g.private.encoded); pub.writeBytes(g.public.encoded); g
        }
        kp[dir.absolutePath] = pair
        return pair
    }

    fun id(ctx: Context): String = idOf(get(ctx).public.encoded)
    fun idOf(pub: ByteArray): String = sha(pub).copyOf(8).joinToString("") { "%02x".format(it) }
}

internal fun sha(vararg parts: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").run { parts.forEach { update(it) }; digest() }
internal fun b64(b: ByteArray): String = Base64.encodeToString(b, Base64.NO_WRAP)
internal fun unb64(s: String): ByteArray = Base64.decode(s, Base64.NO_WRAP)
/** Unsigned byte order (java.util.Arrays.compare needs a newer Android). */
internal fun cmp(a: ByteArray, b: ByteArray): Int {
    for (i in 0 until minOf(a.size, b.size)) { val d = (a[i].toInt() and 0xff) - (b[i].toInt() and 0xff); if (d != 0) return d }
    return a.size - b.size
}
internal fun pubOf(b: ByteArray): PublicKey = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(b))

private fun ecdh(priv: PrivateKey, pub: PublicKey): ByteArray = KeyAgreement.getInstance("ECDH").run { init(priv); doPhase(pub, true); generateSecret() }

private fun hmac(key: ByteArray, data: ByteArray): ByteArray = Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); doFinal(data) }

/** HKDF-SHA256 (RFC 5869). */
private fun hkdf(ikm: ByteArray, salt: ByteArray, info: ByteArray, len: Int): ByteArray {
    val prk = hmac(salt, ikm)
    val out = java.io.ByteArrayOutputStream(); var t = ByteArray(0); var i = 1
    while (out.size() < len) { t = hmac(prk, t + info + byteArrayOf(i.toByte())); out.write(t); i++ }
    return out.toByteArray().copyOf(len)
}

/** What the other side said about itself in the handshake. */
data class PeerHello(val id: String, val name: String, val pub: ByteArray, val pair: Boolean, val port: Int)

/**
 * One encrypted connection. Handshake: each side first sends a hash of its hello (so neither can pick its keys after seeing the
 * other's), then the hello (id, name, long-term and one-time public keys). Keys come from both the one-time and the long-term key
 * agreement, so only the device holding the paired key can read or write. The pairing code (6 digits) is taken from the same keys:
 * when both screens show the same code, no one sits in between. Frames: 4-byte length, AES-256-GCM, a counter as the nonce.
 */
class Channel private constructor(
    private val inp: DataInputStream, private val out: DataOutputStream, private val socket: java.io.Closeable,
    val peer: PeerHello, val code: String, private val sendKey: ByteArray, private val recvKey: ByteArray,
) : java.io.Closeable {
    private var sendN = 0L; private var recvN = 0L
    private val sendLock = Any()
    // one cipher and one buffer per direction, reused for every frame (a new nonce each time)
    private val enc = Cipher.getInstance("AES/GCM/NoPadding"); private val dec = Cipher.getInstance("AES/GCM/NoPadding")
    private val sendSpec = SecretKeySpec(sendKey, "AES"); private val recvSpec = SecretKeySpec(recvKey, "AES")
    private var outBuf = ByteArray(0); private var inBuf = ByteArray(0)
    private val kindByte = ByteArray(1)

    private fun nonce(n: Long) = ByteArray(12).also { for (i in 0 until 8) it[4 + i] = (n ushr (56 - 8 * i)).toByte() }

    /** kind 1: a JSON message, kind 2: file data ([len] bytes of [body] from [off]). */
    fun send(kind: Int, body: ByteArray, off: Int = 0, len: Int = body.size) = synchronized(sendLock) {
        enc.init(Cipher.ENCRYPT_MODE, sendSpec, GCMParameterSpec(128, nonce(sendN++)))
        val need = enc.getOutputSize(len + 1)
        if (outBuf.size < need) outBuf = ByteArray(need)
        kindByte[0] = kind.toByte()
        var n = enc.update(kindByte, 0, 1, outBuf, 0)
        n += enc.doFinal(body, off, len, outBuf, n)
        out.writeInt(n); out.write(outBuf, 0, n); out.flush()
    }

    fun send(msg: JSONObject) = send(1, msg.toString().toByteArray())

    /** Max plaintext of one frame (file data is sent in 1 MB pieces). */
    val frameMax = (8 shl 20)

    /**
     * The next frame decrypted into [into] (no new buffers): returns its length; into[0] is the kind (1 message, 2 data), the rest
     * follows. [into] must hold the frame (a data piece: 1 MB + 1). Throws when the connection ends or a frame was changed.
     */
    fun recvInto(into: ByteArray): Int {
        val n = readFrame()
        require(into.size >= dec.getOutputSize(n)) { "frame larger than expected" }
        return dec.doFinal(inBuf, 0, n, into, 0)
    }

    /** Reads the next frame into inBuf and readies the cipher for it; returns its length. */
    private fun readFrame(): Int {
        val n = inp.readInt()
        require(n in 17..frameMax) { "bad frame" }
        if (inBuf.size < n) inBuf = ByteArray(n)
        inp.readFully(inBuf, 0, n)
        dec.init(Cipher.DECRYPT_MODE, recvSpec, GCMParameterSpec(128, nonce(recvN++)))
        return n
    }

    /** (kind, body) as new arrays, sized to the frame: for messages and small pieces. */
    fun recv(): Pair<Int, ByteArray> {
        val n = readFrame()   // first: it may give inBuf a bigger array
        val plain = dec.doFinal(inBuf, 0, n)
        return plain[0].toInt() to plain.copyOfRange(1, plain.size)
    }

    fun recvJson(): JSONObject {
        val (k, b) = recv()
        require(k == 1) { "expected a message" }
        return JSONObject(String(b))
    }

    override fun close() { runCatching { socket.close() } }

    /** Reads give up after [ms] with nothing arriving (0: wait for ever): a device that went to sleep or lost Wi-Fi sends no goodbye. */
    fun readTimeout(ms: Int) { (socket as? java.net.Socket)?.let { runCatching { it.soTimeout = ms } } }

    companion object {
        /**
         * Runs the handshake on a connected stream. [trusted] gives the remembered public key for a device id (null: not paired).
         * A connection from an unpaired device is only kept when one side asked to pair.
         */
        fun open(ctx: Context, input: java.io.InputStream, output: java.io.OutputStream, socket: java.io.Closeable,
                 myName: String, wantPair: Boolean, myPort: Int, trusted: (String) -> ByteArray?): Channel {
            val inp = DataInputStream(java.io.BufferedInputStream(input, 1 shl 16))
            val out = DataOutputStream(java.io.BufferedOutputStream(output, 1 shl 16))
            val me = Identity.get(ctx)
            val eph = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
            val hello = JSONObject().put("v", 1).put("id", Identity.idOf(me.public.encoded)).put("name", myName)
                .put("pub", b64(me.public.encoded)).put("eph", b64(eph.public.encoded)).put("pair", wantPair).put("port", myPort)
                .toString().toByteArray()
            fun w(b: ByteArray) { out.writeInt(b.size); out.write(b); out.flush() }
            fun r(): ByteArray { val n = inp.readInt(); require(n in 1..8192) { "bad hello" }; return ByteArray(n).also { inp.readFully(it) } }
            w(sha(hello)); val theirCommit = r()
            w(hello); val theirHello = r()
            require(sha(theirHello).contentEquals(theirCommit)) { "the other side changed its hello" }
            val h = JSONObject(String(theirHello))
            require(h.optInt("v") == 1) { "a different Kumquat version: update both" }
            val peerPub = unb64(h.getString("pub")); val peerEph = unb64(h.getString("eph"))
            val peerId = Identity.idOf(peerPub)
            require(peerId == h.optString("id")) { "the other side's id doesn't match its key" }
            val known = trusted(peerId)
            val pairing = wantPair || h.optBoolean("pair")
            if (known != null) require(known.contentEquals(peerPub)) { "this device's key changed: remove it from paired devices and pair again" }
            else require(pairing) { "not paired" }
            val ee = ecdh(eph.private, pubOf(peerEph))
            val ss = ecdh(me.private, pubOf(peerPub))
            val (lo, hi) = listOf(hello, theirHello).sortedWith { a, b -> cmp(a, b) }.let { it[0] to it[1] }
            val km = hkdf(ee + ss, sha(lo, hi), "kumquat link 1".toByteArray(), 64)
            val iAmLow = cmp(hello, theirHello) < 0
            val k1 = km.copyOfRange(0, 32); val k2 = km.copyOfRange(32, 64)
            val c = hmac(km, "code".toByteArray())
            val num = ((c[0].toLong() and 0xff) shl 24 or ((c[1].toLong() and 0xff) shl 16) or ((c[2].toLong() and 0xff) shl 8) or (c[3].toLong() and 0xff)) % 1_000_000
            val code = "%06d".format(num).let { it.substring(0, 3) + " " + it.substring(3) }
            val peer = PeerHello(peerId, h.optString("name").take(60), peerPub, h.optBoolean("pair"), h.optInt("port"))
            val ch = Channel(inp, out, socket, peer, code, if (iAmLow) k1 else k2, if (iAmLow) k2 else k1)
            // both sides prove they got the same keys before anything else is sent
            ch.send(JSONObject().put("t", "ok"))
            require(ch.recvJson().optString("t") == "ok") { "handshake failed" }
            return ch
        }
    }
}
