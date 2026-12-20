package ai.dashlink.sdk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections

class IntegrationValidatorTest {
    private val validKey = "dlk_sdk_testkey1234567890"
    private val testHost = "brand.dshl.in"
    private val testPkg = "ai.dashlink.testapp"
    private val testCert = "AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99"
    private val wrongCert = "11:11:11:11:11:11:11:11:11:11:11:11:11:11:11:11:11:11:11:11:11:11:11:11:11:11:11:11:11:11:11:11"

    private fun validAssetLinksJson(pkg: String = testPkg, cert: String = testCert): String = """
        [
          {
            "relation": ["delegate_permission/common.handle_all_urls"],
            "target": {
              "namespace": "android_app",
              "package_name": "$pkg",
              "sha256_cert_fingerprints": ["$cert"]
            }
          }
        ]
    """.trimIndent()

    private fun validValidateJson(
        ok: Boolean = true,
        orgMatched: Boolean = true,
        keyStatus: String = "active",
        domainIsDynamic: Boolean = true,
        createEnabled: Boolean = false,
        probEnabled: Boolean = false,
    ): String = """
        {
          "ok": $ok,
          "organization_matched": $orgMatched,
          "key_status": "$keyStatus",
          "domain_is_dynamic_link": $domainIsDynamic,
          "create_enabled": $createEnabled,
          "probabilistic": {"enabled": $probEnabled, "window_s": 3600},
          "test_seams_enabled": false
        }
    """.trimIndent()

    private class FakeEnvironment(
        override val packageName: String = "ai.dashlink.testapp",
        override val sdkInt: Int = 33,
        var intentHosts: Set<String> = setOf("brand.dshl.in"),
        var verifiedHosts: Set<String> = setOf("brand.dshl.in"),
        var certs: Set<String> = setOf("AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99"),
    ) : IntegrationValidator.Environment {
        override fun hasHttpsViewIntentFilter(host: String): Boolean = host in intentHosts
        override fun isDomainVerifiedApi31(host: String): Boolean = host in verifiedHosts
        override fun signingCertSha256Fingerprints(): Set<String> = certs
    }

    private class FakeHttpClient(
        private val onGet: (url: String, headers: Map<String, String>) -> IntegrationValidator.HttpResult,
        private val onHeadOrGet: (url: String) -> IntegrationValidator.HttpResult = {
            IntegrationValidator.HttpResult.Response(200, "application/json", "")
        },
    ) : IntegrationValidator.HttpClient {
        val requestedUrls: MutableList<String> = Collections.synchronizedList(mutableListOf())

        override fun get(url: String, headers: Map<String, String>, timeoutMs: Int): IntegrationValidator.HttpResult {
            requestedUrls.add("GET $url")
            return onGet(url, headers)
        }

        override fun headOrGet(url: String, timeoutMs: Int): IntegrationValidator.HttpResult {
            requestedUrls.add("HEAD $url")
            return onHeadOrGet(url)
        }
    }

    private fun assertFixInvariants(report: ValidationReport) {
        for (check in report.checks) {
            if (check.status == CheckStatus.PASS) {
                assertNull("PASS check ${check.id} should have null fix", check.fix)
            } else {
                assertNotNull("Non-PASS check ${check.id} (${check.status}) must have fix", check.fix)
                assertTrue("Non-PASS check ${check.id} fix must be non-blank", check.fix!!.isNotBlank())
            }
        }
    }

    private fun checkById(report: ValidationReport, id: String): ValidationCheck {
        return report.checks.first { it.id == id }
    }

    @Test
    fun validConfigPassesAllChecksAndPublishesZeroAnalytics() {
        val http = FakeHttpClient(onGet = { url, headers ->
            when {
                url.endsWith("/.well-known/assetlinks.json") ->
                    IntegrationValidator.HttpResult.Response(200, "application/json", validAssetLinksJson())
                url.endsWith("/_dl/validate") -> {
                    assertEquals(validKey, headers["X-API-Key"])
                    IntegrationValidator.HttpResult.Response(200, "application/json", validValidateJson())
                }
                else -> error("Unexpected URL: $url")
            }
        })
        val report = IntegrationValidator(FakeEnvironment(), http).validate(validKey, setOf(testHost))

        assertTrue(report.passed)
        assertEquals(
            listOf(
                "key.present",
                "hosts.set",
                "manifest.intentFilter",
                "domain.verified",
                "association.file",
                "server.key",
                "server.features",
                "network",
            ),
            report.checks.map { it.id },
        )
        assertEquals(CheckStatus.PASS, checkById(report, "key.present").status)
        assertEquals(CheckStatus.PASS, checkById(report, "hosts.set").status)
        assertEquals(CheckStatus.PASS, checkById(report, "manifest.intentFilter").status)
        assertEquals(CheckStatus.PASS, checkById(report, "domain.verified").status)
        assertEquals(CheckStatus.PASS, checkById(report, "association.file").status)
        assertEquals(CheckStatus.PASS, checkById(report, "server.key").status)
        assertEquals(CheckStatus.INFO, checkById(report, "server.features").status)
        assertEquals(CheckStatus.PASS, checkById(report, "network").status)
        assertFixInvariants(report)

        // AC-G3-4: never hits analytics / resolve / deferred-miss endpoints
        assertTrue(http.requestedUrls.all {
            it.endsWith("/.well-known/assetlinks.json") || it.endsWith("/_dl/validate")
        })
    }

    @Test
    fun wrongPrefixAndMissingKeyFailKeyPresentOnlyAndSkipServerValidate() {
        for (badKey in listOf<String?>(null, "", "dlk_live_wrongprefix")) {
            val http = FakeHttpClient(onGet = { url, _ ->
                if (url.endsWith("/.well-known/assetlinks.json")) {
                    IntegrationValidator.HttpResult.Response(200, "application/json", validAssetLinksJson())
                } else {
                    error("/_dl/validate must not be called when key.present fails: $url")
                }
            })
            val report = IntegrationValidator(FakeEnvironment(), http).validate(badKey, setOf(testHost))

            assertFalse(report.passed)
            assertEquals(CheckStatus.FAIL, checkById(report, "key.present").status)
            assertEquals(CheckStatus.INFO, checkById(report, "server.key").status)
            assertTrue(checkById(report, "server.key").status != CheckStatus.FAIL)
            assertEquals(CheckStatus.INFO, checkById(report, "server.features").status)
            assertEquals(listOf("key.present"), report.checks.filter { it.status == CheckStatus.FAIL }.map { it.id })
            assertTrue(http.requestedUrls.none { it.contains("/_dl/validate") })
            assertFixInvariants(report)
        }
    }

    @Test
    fun emptyHostsWarnsWhenServerFeaturesOffAndFailsWhenServerCreateOrProbEnabled() {
        val httpOff = FakeHttpClient(onGet = { _, _ ->
            IntegrationValidator.HttpResult.Response(200, "application/json", validValidateJson(createEnabled = false, probEnabled = false))
        })
        val reportWarn = IntegrationValidator(FakeEnvironment(), httpOff).validate(validKey, emptySet())
        assertEquals(CheckStatus.WARN, checkById(reportWarn, "hosts.set").status)
        assertTrue(reportWarn.passed)
        assertFixInvariants(reportWarn)

        val httpCreateOn = FakeHttpClient(onGet = { _, _ ->
            IntegrationValidator.HttpResult.Response(200, "application/json", validValidateJson(createEnabled = true, probEnabled = false))
        })
        val reportFailCreate = IntegrationValidator(FakeEnvironment(), httpCreateOn).validate(validKey, emptySet())
        assertEquals(CheckStatus.FAIL, checkById(reportFailCreate, "hosts.set").status)
        assertFalse(reportFailCreate.passed)
        assertFixInvariants(reportFailCreate)

        val httpProbOn = FakeHttpClient(onGet = { _, _ ->
            IntegrationValidator.HttpResult.Response(200, "application/json", validValidateJson(createEnabled = false, probEnabled = true))
        })
        val reportFailProb = IntegrationValidator(FakeEnvironment(), httpProbOn).validate(validKey, emptySet())
        assertEquals(CheckStatus.FAIL, checkById(reportFailProb, "hosts.set").status)
        assertFalse(reportFailProb.passed)
        assertFixInvariants(reportFailProb)
    }

    @Test
    fun missingIntentFilterFailsManifestCheckOnly() {
        val env = FakeEnvironment(intentHosts = emptySet())
        val http = FakeHttpClient(onGet = { url, _ ->
            if (url.endsWith("/.well-known/assetlinks.json")) {
                IntegrationValidator.HttpResult.Response(200, "application/json", validAssetLinksJson())
            } else {
                IntegrationValidator.HttpResult.Response(200, "application/json", validValidateJson())
            }
        })
        val report = IntegrationValidator(env, http).validate(validKey, setOf(testHost))

        assertFalse(report.passed)
        assertEquals(CheckStatus.FAIL, checkById(report, "manifest.intentFilter").status)
        assertEquals(CheckStatus.PASS, checkById(report, "domain.verified").status)
        assertEquals(CheckStatus.PASS, checkById(report, "association.file").status)
        assertFixInvariants(report)
    }

    @Test
    fun unverifiedDomainFailsOnApi31PlusAndReturnsInfoBelowApi31() {
        val http = FakeHttpClient(onGet = { url, _ ->
            if (url.endsWith("/.well-known/assetlinks.json")) {
                IntegrationValidator.HttpResult.Response(200, "application/json", validAssetLinksJson())
            } else {
                IntegrationValidator.HttpResult.Response(200, "application/json", validValidateJson())
            }
        })

        val reportApi33 = IntegrationValidator(FakeEnvironment(sdkInt = 33, verifiedHosts = emptySet()), http)
            .validate(validKey, setOf(testHost))
        assertFalse(reportApi33.passed)
        assertEquals(CheckStatus.FAIL, checkById(reportApi33, "domain.verified").status)
        assertFixInvariants(reportApi33)

        val reportApi30 = IntegrationValidator(FakeEnvironment(sdkInt = 30, verifiedHosts = emptySet()), http)
            .validate(validKey, setOf(testHost))
        assertTrue(reportApi30.passed)
        val domainCheck = checkById(reportApi30, "domain.verified")
        assertEquals(CheckStatus.INFO, domainCheck.status)
        assertTrue(domainCheck.message.contains("below API 31"))
        assertFixInvariants(reportApi30)
    }

    @Test
    fun assetLinksPackageMissingAndCertMismatchFailIndependently() {
        val httpMissingPkg = FakeHttpClient(onGet = { url, _ ->
            if (url.endsWith("/.well-known/assetlinks.json")) {
                IntegrationValidator.HttpResult.Response(200, "application/json", validAssetLinksJson(pkg = "com.other.app"))
            } else {
                IntegrationValidator.HttpResult.Response(200, "application/json", validValidateJson())
            }
        })
        val reportMissing = IntegrationValidator(FakeEnvironment(), httpMissingPkg).validate(validKey, setOf(testHost))
        assertFalse(reportMissing.passed)
        assertEquals(CheckStatus.FAIL, checkById(reportMissing, "association.file").status)
        assertTrue(checkById(reportMissing, "association.file").message.contains("not found"))
        assertFixInvariants(reportMissing)

        val httpWrongCert = FakeHttpClient(onGet = { url, _ ->
            if (url.endsWith("/.well-known/assetlinks.json")) {
                IntegrationValidator.HttpResult.Response(200, "application/json", validAssetLinksJson(cert = wrongCert))
            } else {
                IntegrationValidator.HttpResult.Response(200, "application/json", validValidateJson())
            }
        })
        val reportWrongCert = IntegrationValidator(FakeEnvironment(), httpWrongCert).validate(validKey, setOf(testHost))
        assertFalse(reportWrongCert.passed)
        assertEquals(CheckStatus.FAIL, checkById(reportWrongCert, "association.file").status)
        assertTrue(checkById(reportWrongCert, "association.file").message.contains("SHA-256 mismatch"))
        assertFixInvariants(reportWrongCert)
    }

    @Test
    fun wrongOrgKeyAnd401FailServerKey() {
        val httpOrgMismatch = FakeHttpClient(onGet = { url, _ ->
            if (url.endsWith("/.well-known/assetlinks.json")) {
                IntegrationValidator.HttpResult.Response(200, "application/json", validAssetLinksJson())
            } else {
                IntegrationValidator.HttpResult.Response(200, "application/json", validValidateJson(orgMatched = false))
            }
        })
        val reportMismatch = IntegrationValidator(FakeEnvironment(), httpOrgMismatch).validate(validKey, setOf(testHost))
        assertFalse(reportMismatch.passed)
        assertEquals(CheckStatus.FAIL, checkById(reportMismatch, "server.key").status)
        assertFixInvariants(reportMismatch)

        val http401 = FakeHttpClient(onGet = { url, _ ->
            if (url.endsWith("/.well-known/assetlinks.json")) {
                IntegrationValidator.HttpResult.Response(200, "application/json", validAssetLinksJson())
            } else {
                IntegrationValidator.HttpResult.Response(401, "application/json", """{"error":"unauthorized"}""")
            }
        })
        val report401 = IntegrationValidator(FakeEnvironment(), http401).validate(validKey, setOf(testHost))
        assertFalse(report401.passed)
        assertEquals(CheckStatus.FAIL, checkById(report401, "server.key").status)
        assertFixInvariants(report401)
    }

    @Test
    fun oldEdgeHtml404TreatedAsInfoWithoutCrashing() {
        val httpOldEdge = FakeHttpClient(onGet = { url, _ ->
            if (url.endsWith("/.well-known/assetlinks.json")) {
                IntegrationValidator.HttpResult.Response(200, "application/json", validAssetLinksJson())
            } else {
                IntegrationValidator.HttpResult.Response(404, "text/html; charset=utf-8", "<html><body>404 Not Found</body></html>")
            }
        })
        val report = IntegrationValidator(FakeEnvironment(), httpOldEdge).validate(validKey, setOf(testHost))

        assertTrue(report.passed)
        val serverKey = checkById(report, "server.key")
        assertEquals(CheckStatus.INFO, serverKey.status)
        assertTrue(serverKey.message.contains("unsupported by edge"))
        assertEquals(CheckStatus.INFO, checkById(report, "server.features").status)
        assertFixInvariants(report)
    }

    @Test
    fun unreachableHostWarnsWithoutFailingLocalChecks() {
        val httpUnreachable = FakeHttpClient(
            onGet = { _, _ -> IntegrationValidator.HttpResult.Failure("UnknownHostException") },
            onHeadOrGet = { IntegrationValidator.HttpResult.Failure("UnknownHostException") },
        )
        val report = IntegrationValidator(FakeEnvironment(), httpUnreachable).validate(validKey, setOf(testHost))

        assertTrue(report.passed)
        assertEquals(CheckStatus.PASS, checkById(report, "key.present").status)
        assertEquals(CheckStatus.PASS, checkById(report, "hosts.set").status)
        assertEquals(CheckStatus.PASS, checkById(report, "manifest.intentFilter").status)
        assertEquals(CheckStatus.PASS, checkById(report, "domain.verified").status)
        assertEquals(CheckStatus.WARN, checkById(report, "association.file").status)
        assertEquals(CheckStatus.WARN, checkById(report, "server.key").status)
        assertEquals(CheckStatus.WARN, checkById(report, "network").status)
        assertFixInvariants(report)
    }

    @Test
    fun slowCheckRespectsPerCheckTimeoutAndCompletes() {
        val httpSlow = FakeHttpClient(
            onGet = { url, _ ->
                if (url.endsWith("/_dl/validate")) {
                    Thread.sleep(500)
                }
                IntegrationValidator.HttpResult.Response(200, "application/json", validAssetLinksJson())
            },
        )
        val validator = IntegrationValidator(
            environment = FakeEnvironment(),
            httpClient = httpSlow,
            perCheckTimeoutMs = 100L,
            totalTimeoutMs = 1_000L,
        )
        val start = System.currentTimeMillis()
        val report = validator.validate(validKey, setOf(testHost))
        val elapsed = System.currentTimeMillis() - start

        assertTrue("Expected bounded timeout, elapsed=${elapsed}ms", elapsed < 900L)
        assertEquals(CheckStatus.WARN, checkById(report, "server.key").status)
        assertFixInvariants(report)
    }
}
