package ai.dashlink.sdk

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.content.pm.SigningInfo
import android.os.Build
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
class DashlinkDiagnosticsRobolectricTest {
    private lateinit var context: Context
    private val fullSecretKey = "dlk_sdk_roboSecretKey987654321"

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        Dashlink.resetForTests()
        ShadowLog.clear()
    }

    @After
    fun tearDown() {
        Dashlink.resetForTests()
        ShadowLog.clear()
    }

    @Test
    @Config(sdk = [33])
    fun loggingOffProducesZeroLogcatLinesAndLoggingOnMasksKey() {
        // Logging off by default (AC-G3-1)
        Dashlink.configure(context, fullSecretKey)
        Dashlink.getInstance(context).setDynamicLinkHosts(listOf("brand.dshl.in"))
        assertTrue(ShadowLog.getLogsForTag("Dashlink").isEmpty())

        // Turn logging on + attach handler (AC-G3-1, AC-G3-7)
        val captured = mutableListOf<Pair<LogLevel, String>>()
        Dashlink.enableLogging(LogLevel.DEBUG)
        Dashlink.setLogHandler { level, msg -> captured.add(level to msg) }

        Dashlink.configure(context, fullSecretKey)
        Dashlink.getInstance(context).setDynamicLinkHosts(listOf("brand.dshl.in"))

        assertTrue(DashlinkLogger.flushHandlerForTests())
        val logcat = ShadowLog.getLogsForTag("Dashlink")
        assertEquals(2, logcat.size)
        assertEquals(2, captured.size)
        assertTrue(captured[0].second.contains("configure: key=dlk_sdk_robo***"))
        assertTrue(captured[1].second.contains("hosts set: count=1 hosts=brand.dshl.in"))
        assertFalse(logcat.any { it.msg.contains(fullSecretKey) })
        assertFalse(captured.any { it.second.contains(fullSecretKey) })
    }

    @Test
    @Config(sdk = [33])
    fun throwingLogHandlerDoesNotCrashConfigureOrValidateIntegration() {
        Dashlink.enableLogging(LogLevel.DEBUG)
        Dashlink.setLogHandler { _, _ -> throw IllegalStateException("handler failure") }

        Dashlink.configure(context, fullSecretKey)
        val dl = Dashlink.getInstance(context).setDynamicLinkHosts(listOf("brand.dshl.in"))

        Dashlink.validatorFactory = { ctx ->
            IntegrationValidator(
                environment = IntegrationValidator.AndroidEnvironment(ctx),
                httpClient = object : IntegrationValidator.HttpClient {
                    override fun get(url: String, headers: Map<String, String>, timeoutMs: Int) =
                        IntegrationValidator.HttpResult.Response(404, "text/html", "<html>404</html>")
                    override fun headOrGet(url: String, timeoutMs: Int) =
                        IntegrationValidator.HttpResult.Response(200, "application/json", "")
                },
            )
        }

        val report = awaitReport(dl.validateIntegration())
        assertNotNull(report)
        assertEquals(8, report.checks.size)
    }

    @Test
    @Config(sdk = [33])
    fun androidEnvironmentReadsIntentFilterAndSigningCertOnApi33() {
        val host = "app.dshl.in"
        val pm = shadowOf(context.packageManager)
        val env = IntegrationValidator.AndroidEnvironment(context)

        // Before registering intent-filter -> false
        assertFalse(env.hasHttpsViewIntentFilter(host))

        // Register an activity with https ACTION_VIEW intent-filter for host
        val component = ComponentName(context.packageName, Activity::class.java.name)
        pm.addActivityIfNotPresent(component)
        val filter = IntentFilter(Intent.ACTION_VIEW).apply {
            addCategory(Intent.CATEGORY_DEFAULT)
            addCategory(Intent.CATEGORY_BROWSABLE)
            addDataScheme("https")
            addDataAuthority(host, null)
        }
        pm.addIntentFilterForActivity(component, filter)
        assertTrue(env.hasHttpsViewIntentFilter(host))

        // Configure a real Signature on PackageInfo and verify SHA-256 fingerprint extraction
        val rawCertBytes = java.util.Base64.getDecoder().decode("MIICEjCCAXugAwIBAgIUC8KwVCThvxxOlMIy25teuPvA/5MwDQYJKoZIhvcNAQELBQAwGzEZMBcGA1UEAwwQRGFzaGxpbmtVbml0VGVzdDAeFw0yNjEyMjAwODUwMjFaFw0yNjEyMjEwODUwMjFaMBsxGTAXBgNVBAMMEERhc2hsaW5rVW5pdFRlc3QwgZ8wDQYJKoZIhvcNAQEBBQADgY0AMIGJAoGBALHiFA2UeXqoOEUn8bStjE2d2/LKkXnRumscTLwjr5CdauKJElCnaVx/Zh93bGp7WRGPgiZJ/MTPbhsABmssTjBjq/pXpQe9S9ChudRd5QMeJjuu2qPhnZZ9nZ8DH5ef0sZF49FOnx1wTULhBRweTHSNFrbcbZ3r+jrFMd/SNXQ5AgMBAAGjUzBRMB0GA1UdDgQWBBSW+pL6o2F0lXnIS2Ya6ATmATeiKjAfBgNVHSMEGDAWgBSW+pL6o2F0lXnIS2Ya6ATmATeiKjAPBgNVHRMBAf8EBTADAQH/MA0GCSqGSIb3DQEBCwUAA4GBAE8IBMol4vTM9ycwccLtTGxUArkVJFhAi+954QAnn0Gzs2P2KThpDHXzkV96PgI8ZT4QyD+oNiOhW8Ly9Wn2p5J683UvyqZ/12EdP8UCs8Wcfq7O0p0JN3Z/QGRc3db569RBl8VsuwUdewtsDkI0u5nAOAVthUKgQnpz4tk5w6vt")
        val expectedFp = IntegrationValidator.sha256ColonHex(rawCertBytes)!!
        val pkgInfo = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.PackageInfoFlags.of(0L),
        )
        val signingInfo = createSigningInfo(Signature(rawCertBytes))
        pkgInfo.signingInfo = signingInfo
        @Suppress("DEPRECATION")
        pkgInfo.signatures = arrayOf(Signature(rawCertBytes))
        pm.installPackage(pkgInfo)

        val fingerprints = env.signingCertSha256Fingerprints()
        assertTrue("Expected $expectedFp in $fingerprints", expectedFp in fingerprints)
        assertFalse(env.isDomainVerifiedApi31(host))
    }

    @Test
    @Config(sdk = [30])
    fun validateIntegrationBelowApi31ReportsDomainVerifiedAsInfo() {
        assertTrue(Build.VERSION.SDK_INT < Build.VERSION_CODES.S)
        Dashlink.configure(context, fullSecretKey)
        val dl = Dashlink.getInstance(context).setDynamicLinkHosts(listOf("brand.dshl.in"))
        Dashlink.validatorFactory = { ctx ->
            IntegrationValidator(
                environment = IntegrationValidator.AndroidEnvironment(ctx),
                httpClient = object : IntegrationValidator.HttpClient {
                    override fun get(url: String, headers: Map<String, String>, timeoutMs: Int) =
                        IntegrationValidator.HttpResult.Response(404, "text/html", "<html>404</html>")
                    override fun headOrGet(url: String, timeoutMs: Int) =
                        IntegrationValidator.HttpResult.Response(200, "application/json", "")
                },
            )
        }

        val report = awaitReport(dl.validateIntegration())
        val domainCheck = report.checks.first { it.id == "domain.verified" }
        assertEquals(CheckStatus.INFO, domainCheck.status)
        assertTrue(domainCheck.message.contains("below API 31"))
    }

    private fun awaitReport(task: DashlinkTask<ValidationReport>): ValidationReport {
        val latch = CountDownLatch(1)
        val ref = AtomicReference<ValidationReport>()
        val err = AtomicReference<Exception>()
        task.addOnSuccessListener {
            ref.set(it)
            latch.countDown()
        }.addOnFailureListener {
            err.set(it)
            latch.countDown()
        }
        assertTrue("validateIntegration timed out", latch.await(10, TimeUnit.SECONDS))
        err.get()?.let { throw it }
        return ref.get()!!
    }

    private fun createSigningInfo(sig: Signature): SigningInfo {
        val info = SigningInfo()
        shadowOf(info).setSignatures(arrayOf(sig))
        return info
    }
}
