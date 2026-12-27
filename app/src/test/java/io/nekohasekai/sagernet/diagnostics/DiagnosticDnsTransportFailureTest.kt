package io.nekohasekai.sagernet.diagnostics

import io.nekohasekai.sagernet.bg.DiagnosticDnsTransportProbe
import java.io.EOFException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.security.cert.CertificateException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLProtocolException
import org.junit.Assert.assertEquals
import org.junit.Test

class DiagnosticDnsTransportFailureTest {
    @Test fun differentiatesTypedTlsFailuresWithoutExportingMessages() {
        fun verdict(error: Exception) = DiagnosticDnsTransportProbe.classifyFailure("TLS_HANDSHAKE", error)
        fun handshake(cause: Exception) = SSLHandshakeException("private host").apply { initCause(cause) }
        assertEquals("CERTIFICATE_VALIDATION_FAILED" to DiagnosticStatus.INCONCLUSIVE, verdict(handshake(CertificateException("private certificate"))))
        assertEquals("PEER_VERIFICATION_FAILED" to DiagnosticStatus.INCONCLUSIVE, verdict(SSLPeerUnverifiedException("private hostname")))
        assertEquals("TLS_UNEXPECTED_EOF" to DiagnosticStatus.INCONCLUSIVE, verdict(handshake(EOFException("private host"))))
        assertEquals("TLS_SOCKET_ERROR" to DiagnosticStatus.INCONCLUSIVE, verdict(handshake(SocketException("private host"))))
        assertEquals("TLS_PROTOCOL_ERROR" to DiagnosticStatus.INCONCLUSIVE, verdict(SSLProtocolException("private TLS data")))
        assertEquals("TLS_HANDSHAKE_FAILED" to DiagnosticStatus.INCONCLUSIVE, verdict(SSLHandshakeException("private host")))
        assertEquals("REQUEST_TIMEOUT" to DiagnosticStatus.TIMEOUT, verdict(handshake(SocketTimeoutException("private host"))))
    }

    @Test fun validHttpExchangeWithWrongStatusOrMimeFails() {
        val problem = IllegalArgumentException("private data")
        assertEquals("HTTP_STATUS_UNEXPECTED" to DiagnosticStatus.FAIL, DiagnosticDnsTransportProbe.classifyFailure("HTTP_STATUS", problem))
        assertEquals("CONTENT_TYPE_INVALID" to DiagnosticStatus.FAIL, DiagnosticDnsTransportProbe.classifyFailure("CONTENT_TYPE", problem))
    }
}
