/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.terminal.remote

import android.content.Context
import com.termux.terminal.RemoteTransport
import me.zhanghai.android.files.R
import me.zhanghai.android.files.provider.sftp.client.SecurityProviderHelper
import net.schmizz.keepalive.KeepAliveProvider
import net.schmizz.sshj.DefaultConfig
import net.schmizz.sshj.SSHClient
import net.schmizz.sshj.common.Buffer
import net.schmizz.sshj.common.Factory
import net.schmizz.sshj.common.KeyType
import net.schmizz.sshj.connection.channel.direct.Session
import net.schmizz.sshj.connection.channel.direct.SessionChannel
import net.schmizz.sshj.transport.verification.HostKeyVerifier
import net.schmizz.sshj.userauth.UserAuthException
import net.schmizz.sshj.userauth.keyprovider.FileKeyProvider
import net.schmizz.sshj.userauth.keyprovider.KeyProviderUtil
import net.schmizz.sshj.userauth.method.AuthKeyboardInteractive
import net.schmizz.sshj.userauth.method.AuthMethod
import net.schmizz.sshj.userauth.method.AuthPassword
import net.schmizz.sshj.userauth.method.AuthPublickey
import net.schmizz.sshj.userauth.method.PasswordResponseProvider
import net.schmizz.sshj.userauth.password.PasswordFinder
import net.schmizz.sshj.userauth.password.Resource
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.PublicKey

/** Interactive SSH shell over sshj with strict host key checking. */
class SshTransport(
    context: Context,
    override val profile: RemoteProfile
) : ProfileTransport {
    private val appContext = context.applicationContext
    private val host = profile.host.trim().removePrefix("[").removeSuffix("]")

    @Volatile
    private var client: SSHClient? = null

    @Volatile
    private var session: Session? = null

    @Volatile
    private var shell: Session.Shell? = null

    @Volatile
    private var closed = false

    // What the connection actually negotiated, shown in the connection sheet.
    @Volatile private var negotiated: net.schmizz.sshj.transport.NegotiatedAlgorithms? = null
    @Volatile private var hostKeyType: String? = null
    @Volatile private var hostKeyFingerprint: String? = null
    @Volatile private var hostKeyTrustedBefore = false
    @Volatile private var serverVersion: String? = null
    @Volatile private var connectedAtMs = 0L
    @Volatile private var authMethodUsed: String? = null

    override val isSecure: Boolean
        get() = shell != null && hostKeyFingerprint != null

    override fun connectionDetails(context: Context): List<Pair<String, String>> {
        val rows = mutableListOf<Pair<String, String>>()
        rows += context.getString(R.string.om_conn_protocol) to "SSH-2"
        rows += context.getString(R.string.om_conn_server) to profile.endpoint
        serverVersion?.let { rows += context.getString(R.string.om_conn_server_software) to it }
        authMethodUsed?.let { rows += context.getString(R.string.om_conn_auth) to it }
        hostKeyType?.let { rows += context.getString(R.string.om_conn_host_key) to it }
        hostKeyFingerprint?.let {
            rows += context.getString(R.string.om_conn_fingerprint) to it
            rows += context.getString(R.string.om_conn_identity) to context.getString(
                if (hostKeyTrustedBefore) R.string.om_conn_identity_known else R.string.om_conn_identity_new
            )
        }
        negotiated?.let { algs ->
            rows += context.getString(R.string.om_conn_kex) to algs.keyExchangeAlgorithm
            rows += context.getString(R.string.om_conn_cipher) to
                distinct(algs.client2ServerCipherAlgorithm, algs.server2ClientCipherAlgorithm)
            rows += context.getString(R.string.om_conn_mac) to
                distinct(algs.client2ServerMACAlgorithm, algs.server2ClientMACAlgorithm)
            rows += context.getString(R.string.om_conn_compression) to
                distinct(algs.client2ServerCompressionAlgorithm, algs.server2ClientCompressionAlgorithm)
        }
        activeForwards.takeIf { it.isNotEmpty() }?.let { forwards ->
            rows += context.getString(R.string.om_conn_forwards) to forwards.joinToString("\n") { it.label }
        }
        if (profile.keepAliveSeconds > 0) {
            rows += context.getString(R.string.om_conn_keepalive) to "${profile.keepAliveSeconds} s"
        }
        if (connectedAtMs > 0) {
            val seconds = (System.currentTimeMillis() - connectedAtMs) / 1000
            rows += context.getString(R.string.om_conn_uptime) to
                String.format(java.util.Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds % 3600 / 60, seconds % 60)
        }
        return rows
    }

    private fun distinct(a: String?, b: String?): String =
        if (a == b || b == null) a.orEmpty() else "$a / $b"

    override fun getDisplayName(): String = profile.endpoint

    override fun connect(
        columns: Int,
        rows: Int,
        cellWidthPixels: Int,
        cellHeightPixels: Int,
        sink: RemoteTransport.StatusSink
    ) {
        SecurityProviderHelper.ensureInitialized()
        sink.print(status(appContext.getString(R.string.om_remote_status_connecting, profile.endpoint)))

        // An automatic reconnect starts as soon as the phone has a network again, but the first
        // packets often still fail for a few seconds (Wi-Fi back on: "refused", no route, DNS not
        // ready): it keeps trying for about half a minute instead of ending the tab at once.
        val backoff = if (reconnecting) ReconnectBackoff() else null
        var attempt = 0
        var sshClient = newClient(sink)
        while (true) {
            try {
                sshClient.connect(host, profile.port)
                break
            } catch (e: IOException) {
                runCatching { sshClient.disconnect() }
                val wait = if (!closed && backoff != null && isRetryableConnectError(e)) backoff.nextWaitMs() else null
                if (wait != null) {
                    if (me.zhanghai.android.files.BuildConfig.DEBUG) {
                        android.util.Log.i("OMReconnect", "Connect attempt ${attempt + 1} failed (${rootMessage(e)}), retrying")
                    }
                    sink.print(status(appContext.getString(R.string.om_remote_waiting_network)))
                    attempt++
                    try {
                        Thread.sleep(wait)
                    } catch (interrupted: InterruptedException) {
                        throw IOException(appContext.getString(R.string.om_remote_error_cancelled), e)
                    }
                    if (closed) throw IOException(appContext.getString(R.string.om_remote_error_cancelled), e)
                    sshClient = newClient(sink)
                    continue
                }
                throw IOException(describeConnectError(e), e)
            }
        }
        serverVersion = runCatching { sshClient.transport.serverVersion }.getOrNull()
        // Each keystroke must leave immediately instead of waiting for Nagle's algorithm.
        runCatching { sshClient.socket?.tcpNoDelay = true }
        if (profile.keepAliveSeconds > 0) {
            sshClient.connection.keepAlive.keepAliveInterval = profile.keepAliveSeconds
        }

        authenticate(sshClient, sink)
        startForwards(sshClient, sink)

        val sshSession = sshClient.startSession()
        session = sshSession
        sshSession.allocatePTY(
            TERMINAL_TYPE, columns, rows, columns * cellWidthPixels, rows * cellHeightPixels, emptyMap()
        )
        shell = sshSession.startShell()
        connectedAtMs = System.currentTimeMillis()
        localAddress = runCatching { sshClient.socket?.localAddress }.getOrNull()
        sink.print(status(appContext.getString(R.string.om_remote_status_connected, profile.endpoint)))
    }

    /** Listening sockets of the -L tunnels, closed with the session. */
    private val forwardSockets = java.util.concurrent.CopyOnWriteArrayList<java.net.ServerSocket>()

    /** Live tunnels of this session, for the connection details. */
    @Volatile var activeForwards: List<PortForward> = emptyList()
        private set

    /**
     * Opens the profile's tunnels on the logged-in connection. A tunnel that cannot open (port in
     * use, refused by the server) is reported in the terminal and skipped; the shell still opens.
     */
    private fun startForwards(sshClient: SSHClient, sink: RemoteTransport.StatusSink) {
        val forwards = PortForward.parseAll(profile.portForwards)
        if (forwards.isEmpty()) return
        val opened = mutableListOf<PortForward>()
        for (forward in forwards) {
            try {
                if (forward.remote) {
                    sshClient.remotePortForwarder.bind(
                        net.schmizz.sshj.connection.channel.forwarded.RemotePortForwarder.Forward(
                            forward.bindHost, forward.bindPort
                        ),
                        net.schmizz.sshj.connection.channel.forwarded.SocketForwardingConnectListener(
                            java.net.InetSocketAddress(forward.targetHost, forward.targetPort)
                        )
                    )
                } else {
                    val socket = java.net.ServerSocket()
                    socket.reuseAddress = true
                    socket.bind(java.net.InetSocketAddress(forward.bindHost, forward.bindPort))
                    forwardSockets += socket
                    val forwarder = sshClient.newLocalPortForwarder(
                        net.schmizz.sshj.connection.channel.direct.Parameters(
                            forward.bindHost, forward.bindPort, forward.targetHost, forward.targetPort
                        ),
                        socket
                    )
                    Thread({
                        // Returns when the socket closes (session end) or the connection drops.
                        runCatching { forwarder.listen() }
                        runCatching { socket.close() }
                    }, "OMForward-${forward.bindPort}").apply { isDaemon = true }.start()
                }
                opened += forward
                sink.print(status(appContext.getString(R.string.om_remote_status_forward_open, forward.label)))
            } catch (e: Exception) {
                android.util.Log.w("OMForward", "Tunnel ${forward.label} failed", e)
                sink.print(
                    "\u001b[1;33m» " + appContext.getString(
                        R.string.om_remote_status_forward_failed, forward.label, e.message ?: e.javaClass.simpleName
                    ) + "\u001b[0m\r\n"
                )
            }
        }
        activeForwards = opened
        if (me.zhanghai.android.files.BuildConfig.DEBUG) {
            android.util.Log.i("OMForward", "Tunnels open: ${opened.joinToString { it.label }}")
        }
    }

    private fun authenticate(sshClient: SSHClient, sink: RemoteTransport.StatusSink) {
        val methods = mutableListOf<AuthMethod>()
        if (profile.authType == RemoteAuthType.PRIVATE_KEY && !profile.privateKey.isNullOrBlank()) {
            methods += AuthPublickey(createKeyProvider(profile.privateKey))
        }
        // Password is also offered after a key, as many servers allow either.
        val passwordFinder = InteractivePasswordFinder(
            saved = profile.password,
            title = appContext.getString(R.string.om_remote_password_title, profile.endpoint),
            prompt = appContext.getString(R.string.om_remote_password_hint)
        )
        if (profile.authType == RemoteAuthType.PASSWORD || profile.hasSavedPassword) {
            // Keyboard-interactive first: a server that does not offer it refuses at once without
            // asking for anything, while trying "password" first on a server that only accepts
            // keyboard-interactive (stock Ubuntu cloud images) used up the saved password and
            // then asked the user for it again.
            methods += AuthKeyboardInteractive(PasswordResponseProvider(passwordFinder))
            methods += AuthPassword(passwordFinder)
        }
        authMethodUsed = appContext.getString(
            if (profile.authType == RemoteAuthType.PRIVATE_KEY) R.string.om_remote_auth_key else R.string.om_remote_auth_password
        )
        try {
            sshClient.auth(profile.username.trim(), methods)
        } catch (e: UserAuthException) {
            if (passwordFinder.cancelled) {
                throw IOException(appContext.getString(R.string.om_remote_error_cancelled), e)
            }
            throw IOException(appContext.getString(R.string.om_remote_error_auth, profile.username), e)
        }
        passwordFinder.rememberedPassword?.let { password ->
            RemoteProfileStore.get(appContext, profile.id)?.let {
                RemoteProfileStore.save(appContext, it.copy(password = password))
            }
            sink.print(status(appContext.getString(R.string.om_remote_status_password_saved)))
        }
    }

    private fun createKeyProvider(privateKey: String): FileKeyProvider {
        val format = KeyProviderUtil.detectKeyFileFormat(privateKey, false)
        val keyProvider = Factory.Named.Util.create(KEY_PROVIDER_FACTORIES, format.toString())
            ?: throw IOException(appContext.getString(R.string.om_remote_error_key_format))
        val passphraseFinder = InteractivePasswordFinder(
            saved = profile.keyPassphrase,
            title = appContext.getString(R.string.om_remote_passphrase_title),
            prompt = appContext.getString(R.string.om_remote_passphrase_hint),
            offerRemember = false
        )
        keyProvider.init(privateKey, null, passphraseFinder)
        return keyProvider
    }

    override fun getInputStream(): InputStream =
        shell?.inputStream ?: throw IOException("Shell not open")

    override fun getOutputStream(): OutputStream =
        shell?.outputStream ?: throw IOException("Shell not open")

    override fun getStartupInput(): ByteArray? = profile.startupInput()

    override fun resize(columns: Int, rows: Int, cellWidthPixels: Int, cellHeightPixels: Int) {
        runCatching {
            shell?.changeWindowDimensions(
                columns, rows, columns * cellWidthPixels, rows * cellHeightPixels
            )
        }
    }

    override fun getExitStatus(): Int {
        val currentShell = shell ?: return 0
        // The exit-status request can arrive just after EOF.
        runCatching { currentShell.join(500, java.util.concurrent.TimeUnit.MILLISECONDS) }
        val channel = currentShell as? SessionChannel
        val exit = channel?.exitStatus
        // Only the network going away reconnects by itself: an `exit`, or the server ending the
        // session, keeps the "Connection lost" choice.
        linkLost = connectedAtMs > 0 && exit == null &&
            (droppedForNetwork || writeFailed || isNetworkError(readError) || leftFromGoneNetwork())
        if (me.zhanghai.android.files.BuildConfig.DEBUG && connectedAtMs > 0 && exit == null) {
            android.util.Log.i(
                "OMReconnect", "Session of ${profile.endpoint} ended: linkLost=$linkLost " +
                    "read=${readError?.let { rootMessage(it) }} write=$writeFailed dropped=$droppedForNetwork"
            )
        }
        return exit ?: 0
    }

    @Volatile private var droppedForNetwork = false
    @Volatile private var writeFailed = false
    @Volatile private var readError: Exception? = null
    /** The address this connection left from (the socket forgets it once closed). */
    @Volatile private var localAddress: java.net.InetAddress? = null

    override fun onReadFailed(e: Exception) {
        readError = e
    }

    private fun rootMessage(t: Throwable): String {
        var c: Throwable = t
        while (c.cause != null && c.cause !== c) c = c.cause!!
        return "${c.javaClass.simpleName}: ${c.message}"
    }

    /**
     * The read failed the way a dropped network fails: Android aborts the sockets of a network that
     * went away (ECONNABORTED, "Software caused connection abort"), or the network is unreachable
     * or timed out. A server closing the connection ends the stream instead (EOF, reset).
     */
    private fun isNetworkError(error: Throwable?): Boolean {
        var c = error
        var depth = 0
        while (c != null && depth++ < 10) {
            if (c is java.net.SocketTimeoutException || c is java.net.NoRouteToHostException) return true
            val m = c.message?.lowercase().orEmpty()
            if (NETWORK_ERRORS.any { it in m }) return true
            c = c.cause?.takeIf { it !== c }
        }
        return false
    }

    /**
     * The link ended on its own (no exit status) and the address it left from belongs to no network
     * any more, or there is no network at all. The network callback may come a moment after the
     * socket was aborted: it is looked at for up to 1.5 s (this runs on the session's reader thread).
     */
    private fun leftFromGoneNetwork(): Boolean {
        if (client?.isConnected == true) return false
        val local = localAddress ?: return false
        if (local.isLoopbackAddress || local.isAnyLocalAddress) return false
        repeat(6) {
            val current = RemoteReconnector.currentAddresses(appContext)
            if (current.isEmpty() || local !in current || !RemoteReconnector.isOnline(appContext)) return true
            Thread.sleep(250)
        }
        return false
    }

    /** The session ended because the network went away (not by `exit` or the server): reconnect. */
    @Volatile var linkLost = false
        private set

    /** Set before [connect] when the tab reconnects by itself after its link died with the network. */
    @Volatile var reconnecting = false

    override fun onWriteFailed() {
        writeFailed = true
    }

    /**
     * After a network change: when the address this connection left from is gone from every
     * network, the TCP link is dead even if nothing noticed yet (keepalive would take minutes).
     * Closes the socket so the session ends now and its tab reconnects.
     */
    fun dropIfStale(current: Set<java.net.InetAddress>): Boolean {
        val sshClient = client ?: return false
        if (closed || shell == null || !sshClient.isConnected) return false
        val local = sshClient.socket?.localAddress ?: return false
        if (local.isLoopbackAddress || local.isAnyLocalAddress || local in current) return false
        droppedForNetwork = true
        android.util.Log.i("OMReconnect", "Link of ${profile.endpoint} left from a gone address: dropping it")
        runCatching { sshClient.socket?.close() }
        return true
    }

    /** When the session connected (0 until then). */
    val connectedAt: Long
        get() = connectedAtMs

    /**
     * The live, authenticated connection, for opening the VPS files over it (an SFTP channel next
     * to the shell): no second login, no second host-key prompt, same keepalive.
     */
    fun sharedClient(): SSHClient? =
        client?.takeIf { !closed && it.isConnected && it.isAuthenticated && it.transport.isRunning }

    override fun close() {
        closed = true
        for (socket in forwardSockets) runCatching { socket.close() }
        forwardSockets.clear()
        runCatching { shell?.close() }
        runCatching { session?.close() }
        runCatching { client?.disconnect() }
    }

    /** A fresh client for one connect attempt (a client whose connect failed is not reused). */
    private fun newClient(sink: RemoteTransport.StatusSink): SSHClient {
        val config = DefaultConfig().apply {
            // Detects dead links (Wi-Fi/mobile switch) instead of hanging forever.
            keepAliveProvider = KeepAliveProvider.KEEP_ALIVE
            me.zhanghai.android.files.provider.sftp.client.SshAlgorithmPreference.apply(this)
        }
        val sshClient = SSHClient(config)
        if (me.zhanghai.android.files.BuildConfig.DEBUG) {
            sshClient.setSocketFactory(DebugNetworkFault.socketFactory(appContext))
        }
        client = sshClient
        if (closed) throw IOException(appContext.getString(R.string.om_remote_error_cancelled))
        sshClient.connectTimeout = CONNECT_TIMEOUT_MS
        sshClient.addHostKeyVerifier(StrictHostKeyVerifier(sink))
        sshClient.transport.addAlgorithmsVerifier { algorithms ->
            negotiated = algorithms
            true
        }
        return sshClient
    }

    /** Errors of a network that is not ready yet, worth another try during a reconnect. */
    private fun isRetryableConnectError(e: IOException): Boolean =
        e is ConnectException || e is java.net.NoRouteToHostException || e is SocketTimeoutException ||
            e is UnknownHostException || e is java.net.SocketException || isNetworkError(e)

    private fun describeConnectError(e: IOException): String = when (e) {
        is UnknownHostException -> appContext.getString(R.string.om_remote_error_unknown_host, host)
        is SocketTimeoutException -> appContext.getString(R.string.om_remote_error_timeout, profile.endpoint)
        is ConnectException -> appContext.getString(R.string.om_remote_error_refused, profile.endpoint)
        else -> e.message ?: e.javaClass.simpleName
    }

    private inner class StrictHostKeyVerifier(
        private val sink: RemoteTransport.StatusSink
    ) : HostKeyVerifier {
        override fun verify(hostname: String, port: Int, key: PublicKey): Boolean {
            val keyType = KeyType.fromKey(key).toString()
            val blob = Buffer.PlainBuffer().putPublicKey(key).compactData
            val fingerprint = KnownHostsStore.sha256Fingerprint(blob)
            hostKeyType = keyType
            hostKeyFingerprint = fingerprint
            return when (val verdict = KnownHostsStore.check(appContext, host, port, keyType, fingerprint)) {
                KnownHostsStore.Verdict.Trusted -> {
                    hostKeyTrustedBefore = true
                    true
                }
                KnownHostsStore.Verdict.Unknown, is KnownHostsStore.Verdict.Changed -> {
                    val previous = (verdict as? KnownHostsStore.Verdict.Changed)?.previousFingerprint
                    if (previous != null) {
                        sink.print(
                            "\r\n\u001b[1;31m" +
                                appContext.getString(R.string.om_remote_status_hostkey_changed) +
                                "\u001b[0m\r\n"
                        )
                    }
                    when (RemotePrompter.confirmHostKey(profile.endpoint, keyType, fingerprint, previous)) {
                        RemotePrompter.HostKeyDecision.ACCEPT_AND_SAVE -> {
                            KnownHostsStore.trust(appContext, host, port, keyType, fingerprint)
                            true
                        }
                        RemotePrompter.HostKeyDecision.ACCEPT_ONCE -> true
                        RemotePrompter.HostKeyDecision.REJECT -> false
                    }
                }
            }
        }

        override fun findExistingAlgorithms(hostname: String, port: Int): List<String> =
            KnownHostsStore.knownKeyTypes(appContext, host, port)
    }

    /**
     * Uses the saved secret first, then asks the user (up to [MAX_ATTEMPTS] times). The answer is
     * kept for this connection so password and keyboard-interactive share one prompt.
     */
    private class InteractivePasswordFinder(
        private val saved: String?,
        private val title: String,
        private val prompt: String,
        private val offerRemember: Boolean = true
    ) : PasswordFinder {
        private var attempts = 0
        private var lastAnswer: String? = null
        private var usedSaved = false

        @Volatile
        var cancelled = false
            private set

        var rememberedPassword: String? = null
            private set

        @Synchronized
        override fun reqPassword(resource: Resource<*>?): CharArray {
            if (!saved.isNullOrEmpty() && !usedSaved) {
                usedSaved = true
                return saved.toCharArray()
            }
            lastAnswer?.let { return it.toCharArray() }
            // sshj cannot take a null secret; an empty one fails cleanly and shouldRetry() stops.
            if (cancelled) return CharArray(0)
            attempts++
            val answer = RemotePrompter.askPassword(title, prompt, offerRemember)
            if (answer == null) {
                cancelled = true
                return CharArray(0)
            }
            lastAnswer = answer.password
            rememberedPassword = if (answer.remember) answer.password else null
            return answer.password.toCharArray()
        }

        @Synchronized
        override fun shouldRetry(resource: Resource<*>?): Boolean {
            // The last answer was wrong: forget it and ask again.
            lastAnswer = null
            rememberedPassword = null
            return !cancelled && attempts < MAX_ATTEMPTS
        }
    }

    companion object {
        const val TERMINAL_TYPE = "xterm-256color"
        /** How a socket fails when its network goes away (errno names and their messages). */
        private val NETWORK_ERRORS = listOf(
            "connection abort", "econnaborted", "network is unreachable", "enetunreach", "network is down",
            "enetdown", "no route to host", "ehostunreach", "etimedout", "timed out"
        )
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val MAX_ATTEMPTS = 3
        private val KEY_PROVIDER_FACTORIES by lazy { DefaultConfig().fileKeyProviderFactories }

        fun status(text: String): String = "\u001b[2;36m» $text\u001b[0m\r\n"
    }
}
