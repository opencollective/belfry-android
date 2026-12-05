package sh.belfry.core.net

import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import sh.belfry.core.outbox.SendState
import java.util.concurrent.TimeUnit

/**
 * Every HTTP call has a bounded time (UI-76, "Local first": fails fast with a plain reason). The
 * app's one client ([Relay.defaultClient]) is shared with the relays' sockets, which must stay
 * open (no read timeout, no call timeout): the bound is set on each call instead ([bounded]). A
 * call past its time throws an IOException (OkHttp's "timeout"), which every caller already
 * turns into its fixed "No connection" words (`network`).
 */
object HttpTimeouts {
    /** Reaching the server (DNS, TCP, TLS). */
    const val CONNECT_MS = 10_000L
    /** A whole API call: connect, send, the answer read to its end. */
    const val CALL_MS = 20_000L

    /** An upload or a download of BYTES (0 = not known): the outbox's own limit for an upload try (2 minutes at least, 10 s per MB). */
    fun transferMs(bytes: Long): Long = SendState.uploadMs(bytes)

    /** The time a call on CLIENT gets: the client's own call timeout when it has one (a shorter one asked on purpose), else MS. */
    fun callMs(client: OkHttpClient, ms: Long = CALL_MS): Long = if (client.callTimeoutMillis > 0) client.callTimeoutMillis.toLong() else ms
}

/** A call that ends within [HttpTimeouts.callMs] (MS: [HttpTimeouts.CALL_MS] for an API call, [HttpTimeouts.transferMs] for a file). */
internal fun OkHttpClient.bounded(request: Request, ms: Long = HttpTimeouts.CALL_MS): Call =
    newCall(request).also { it.timeout().timeout(HttpTimeouts.callMs(this, ms), TimeUnit.MILLISECONDS) }

/** A call that ends within exactly MS, whatever the client's own call timeout (an upload is longer than an API call). */
internal fun OkHttpClient.boundedTo(request: Request, ms: Long): Call =
    newCall(request).also { it.timeout().timeout(ms, TimeUnit.MILLISECONDS) }
